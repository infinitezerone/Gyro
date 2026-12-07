package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element

/**
 * 轻量 WebDAV 客户端：PROPFIND 列目录 + DOM 解析 multistatus，Basic 认证，可选信任自签 TLS。
 * 只实现 Gyro 需要的子集（列表 / 探测），不涉及上传、锁定等完整语义。
 */
class WebDavClient @Inject constructor() {

    data class DavEntry(
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        /** ETag（服务器支持时才有值）：将来做条件 GET / 缓存失效的凭据。 */
        val etag: String? = null,
    )

    /** 对 [httpUrl] 执行 Depth:1 PROPFIND，返回目录下全部条目（含已按完整路径过滤的自引用校验）。 */
    fun list(client: OkHttpClient, httpUrl: HttpUrl): List<DavEntry> = propfind(httpUrl, depth = 1, client = client)

    /** Depth:0 探测，仅校验可达与认证。 */
    fun probe(client: OkHttpClient, httpUrl: HttpUrl): List<DavEntry> = propfind(httpUrl, depth = 0, client = client)

    private fun propfind(httpUrl: HttpUrl, depth: Int, client: OkHttpClient): List<DavEntry> {
        val request = Request.Builder()
            .url(httpUrl)
            .method("PROPFIND", propfindBody())
            .header("Depth", depth.toString())
            .build()
        client.newCall(request).execute().use { response ->
            val code = response.code
            val text = response.body?.string()
            if (!response.isSuccessful || text == null) {
                throw RemoteOperationException(
                    error = mapHttpStatus(code),
                    message = "WebDAV PROPFIND failed: HTTP $code (${describe(code)})",
                )
            }
            return parseMultistatus(text, response.request.url.encodedPath)
        }
    }

    /**
     * 解析 multistatus。[requestEncodedPath] 为请求 URL 的编码路径，用于按完整路径精确
     * 剔除集合自身的自引用条目（兼容完整 URL 形式与相对路径形式的 `<D:href>`）。
     */
    internal fun parseMultistatus(xml: String, requestEncodedPath: String): List<DavEntry> {
        val factory = newSecureXmlFactory()
        val document = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val selfPath = decodeUrlPath(requestEncodedPath.trimEnd('/'))
        val responses = document.getElementsByTagNameNS("*", "response")
        return buildList {
            for (index in 0 until responses.length) {
                val response = responses.item(index) as? Element ?: continue
                val href = response.textContentOf("href")?.trim() ?: continue
                val okProps = collectOkProps(response) ?: continue
                val memberPath = decodeUrlPath(extractEncodedPath(href).trimEnd('/'))
                if (memberPath == selfPath) continue
                val name = memberPath.substringAfterLast('/')
                if (name.isEmpty()) continue
                val isDirectory = okProps.any { prop ->
                    prop.firstElementByLocalName("resourcetype")
                        ?.firstElementByLocalName("collection") != null
                }
                val size = okProps.firstNotNullOfOrNull { prop ->
                    prop.textContentOf("getcontentlength")?.toLongOrNull()
                } ?: 0L
                val lastModified = okProps.firstNotNullOfOrNull { prop ->
                    prop.textContentOf("getlastmodified")?.let(::parseHttpDate)
                } ?: 0L
                val etag = okProps.firstNotNullOfOrNull { prop ->
                    prop.textContentOf("getetag")?.trim()?.takeIf { it.isNotEmpty() }
                }
                add(DavEntry(name, isDirectory, size, lastModified, etag))
            }
        }
    }

    private fun decodeUrlPath(encoded: String): String =
        URLDecoder.decode(encoded.replace("+", "%2B"), Charsets.UTF_8.name())

    private fun extractEncodedPath(href: String): String {
        val withoutQuery = href.substringBefore('?').substringBefore('#')
        if ("://" !in withoutQuery) return withoutQuery
        return runCatching { URI(withoutQuery).rawPath }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: withoutQuery
    }

    private fun newSecureXmlFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }

    /**
     * Collects `<prop>` blocks whose `<status>` is absent or 200.
     * Returns `null` when the entry itself failed (no 200 propstat / non-200 status).
     */
    private fun collectOkProps(response: Element): List<Element>? {
        val propstats = response.getElementsByTagNameNS("*", "propstat")
        if (propstats.length > 0) {
            val props = buildList {
                for (i in 0 until propstats.length) {
                    val propstat = propstats.item(i) as? Element ?: continue
                    val status = propstat.textContentOf("status")
                    if (status == null || status.contains("200")) {
                        propstat.firstElementByLocalName("prop")?.let(::add)
                    }
                }
            }
            return props.takeIf { it.isNotEmpty() }
        }
        val status = response.textContentOf("status")
        if (status != null && !status.contains("200")) return null
        return listOfNotNull(response.firstElementByLocalName("prop"))
    }

    private fun Element.textContentOf(localName: String): String? =
        getElementsByTagNameNS("*", localName).item(0)?.textContent

    private fun Element.firstElementByLocalName(localName: String): Element? =
        getElementsByTagNameNS("*", localName).item(0) as? Element

    private fun parseHttpDate(value: String): Long {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return 0L
        return runCatching {
            ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.recoverCatching {
            Instant.parse(trimmed).toEpochMilli()
        }.recoverCatching {
            OffsetDateTime.parse(trimmed, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }

    private fun mapHttpStatus(code: Int): RemoteError = when (code) {
        401, 403 -> RemoteError.AuthFailed
        404 -> RemoteError.NotFound
        408, 504 -> RemoteError.Timeout
        else -> RemoteError.Unknown("HTTP $code")
    }

    private fun describe(code: Int): String = when (code) {
        401 -> "authentication failed"
        403 -> "forbidden"
        404 -> "path not found"
        else -> "unreachable or not a WebDAV endpoint"
    }

    /** Depth:1 PROPFIND 的请求体（只取 Gyro 需要的属性）。 */
    fun propfindBody(): RequestBody =
        PROPFIND_BODY.toRequestBody("application/xml".toMediaType())

    companion object {

        /** 用 HttpUrl.Builder 参数化拼出目录 URL（segments 为解码后的路径段列表）。 */
        fun buildUrl(
            host: String,
            port: Int,
            useTls: Boolean,
            basePath: String,
            subPath: String,
        ): HttpUrl {
            val scheme = if (useTls) "https" else "http"
            val builder = HttpUrl.Builder()
                .scheme(scheme)
                .host(host)
                .port(port)
            (basePath.trim('/') + "/" + subPath.trim('/'))
                .split('/')
                .filter { it.isNotEmpty() }
                .forEach { builder.addPathSegment(it) }
            return builder.build()
        }

        const val PROPFIND_BODY = """
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:resourcetype/>
    <D:getcontentlength/>
    <D:getlastmodified/>
    <D:getetag/>
  </D:prop>
</D:propfind>
"""
    }
}
