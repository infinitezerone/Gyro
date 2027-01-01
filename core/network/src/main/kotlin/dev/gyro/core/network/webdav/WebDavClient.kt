package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import java.io.ByteArrayOutputStream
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
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element

/**
 * Lightweight WebDAV client: PROPFIND listing + DOM multistatus parsing, plus backup-oriented MKCOL / PUT / GET,
 * with Basic/Digest auth and self-signed TLS provided by [WebDavClientFactory].
 */
class WebDavClient @Inject constructor() {

    data class DavEntry(
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        /** ETag (only when the server supports it): usable for conditional GET / cache invalidation later. */
        val etag: String? = null,
    )

    /** Performs Depth:1 PROPFIND on [httpUrl], returning all entries in the directory (with a self-reference check filtered by full path). */
    fun list(client: OkHttpClient, httpUrl: HttpUrl): List<DavEntry> = propfind(httpUrl, depth = 1, client = client)

    /** Depth:0 probe, validating reachability and authentication only. */
    fun probe(client: OkHttpClient, httpUrl: HttpUrl): List<DavEntry> = propfind(httpUrl, depth = 0, client = client)

    /** Creates a WebDAV collection at [httpUrl]; treats existing-collection 405 as idempotent success. */
    fun mkcol(client: OkHttpClient, httpUrl: HttpUrl) {
        val request = Request.Builder()
            .url(httpUrl)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        client.newCall(request).execute().use { response ->
            val code = response.code
            if (response.isSuccessful || code == HTTP_METHOD_NOT_ALLOWED) return
            throw RemoteOperationException(
                error = mapHttpStatus(code),
                message = "WebDAV MKCOL failed: HTTP $code (${describe(code)})",
            )
        }
    }

    /** Ensures every segment of [subPath] exists under [basePath], creating missing folders progressively. */
    fun ensureDirectory(
        client: OkHttpClient,
        host: String,
        port: Int,
        useTls: Boolean,
        basePath: String,
        subPath: String,
    ) {
        val segments = subPath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return
        val prefix = StringBuilder()
        for (segment in segments) {
            prefix.append('/').append(segment)
            val url = buildUrl(host = host, port = port, useTls = useTls, basePath = basePath, subPath = prefix.toString())
            val exists = try {
                probe(client, url)
                true
            } catch (e: RemoteOperationException) {
                if (e.error == RemoteError.NotFound) false else throw e
            }
            if (!exists) {
                mkcol(client, url)
            }
        }
    }

    /** Uploads [bytes] via HTTP PUT to [httpUrl]. */
    fun put(
        client: OkHttpClient,
        httpUrl: HttpUrl,
        bytes: ByteArray,
        contentType: MediaType = DEFAULT_BINARY_MEDIA_TYPE,
    ) {
        val request = Request.Builder()
            .url(httpUrl)
            .put(bytes.toRequestBody(contentType))
            .build()
        client.newCall(request).execute().use { response ->
            val code = response.code
            if (!response.isSuccessful) {
                throw RemoteOperationException(
                    error = mapHttpStatus(code),
                    message = "WebDAV PUT failed: HTTP $code (${describe(code)})",
                )
            }
        }
    }

    /** Downloads a WebDAV file via HTTP GET, guarding against unbounded responses above [maxBytes]. */
    fun get(
        client: OkHttpClient,
        httpUrl: HttpUrl,
        maxBytes: Long = DEFAULT_MAX_GET_BYTES,
    ): ByteArray {
        val request = Request.Builder()
            .url(httpUrl)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val code = response.code
            val body = response.body
            if (!response.isSuccessful || body == null) {
                throw RemoteOperationException(
                    error = mapHttpStatus(code),
                    message = "WebDAV GET failed: HTTP $code (${describe(code)})",
                )
            }
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw RemoteOperationException(
                    error = RemoteError.Unknown("Backup archive exceeds $maxBytes bytes"),
                    message = "WebDAV GET exceeded max size ($contentLength > $maxBytes)",
                )
            }
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw RemoteOperationException(
                            error = RemoteError.Unknown("Backup archive exceeds $maxBytes bytes"),
                            message = "WebDAV GET exceeded max size (> $maxBytes)",
                        )
                    }
                    out.write(buffer, 0, read)
                }
            }
            return out.toByteArray()
        }
    }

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
     * Parses multistatus. [requestEncodedPath] is the encoded path of the request URL, used to precisely exclude the collection's
     * own self-referencing entry by full path (supporting both full-URL and relative `<D:href>` forms).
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

    /** Request body for Depth:1 PROPFIND (only the properties Gyro needs). */
    fun propfindBody(): RequestBody =
        PROPFIND_BODY.toRequestBody("application/xml".toMediaType())

    companion object {
        private const val HTTP_METHOD_NOT_ALLOWED = 405
        const val DEFAULT_MAX_GET_BYTES: Long = 64L * 1024L * 1024L
        private val DEFAULT_BINARY_MEDIA_TYPE: MediaType = "application/zip".toMediaType()

        /** Builds the directory URL with parameterized HttpUrl.Builder (segments is the list of decoded path segments). */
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
