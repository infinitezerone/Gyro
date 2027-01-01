package dev.gyro.feature.remote.protocol

import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.feature.remote.RemoteSourceForm
import dev.gyro.feature.remote.RemoteTestError

/**
 * Editor-level policy contract for remote storage protocols: converges default port, TLS switching, URL/bare-address path mapping,
 * parameter normalization and protocol-specific field validation; a new protocol implements this interface and registers in [all].
 */
internal sealed interface RemoteProtocolSpec {
    val type: RemoteSourceType
    val supportedSchemes: Set<String>

    fun isTlsScheme(scheme: String): Boolean = false

    fun defaultPort(useTls: Boolean = false): Int

    fun toggleTls(form: RemoteSourceForm, useTls: Boolean): RemoteSourceForm? = null

    fun applyParsedUrl(
        currentParams: RemoteSourceParams,
        parsedPath: String?,
        useTls: Boolean,
    ): RemoteSourceParams

    fun applyBarePath(
        currentParams: RemoteSourceParams,
        pathPart: String,
    ): RemoteSourceParams

    fun applyDiscoveredHost(
        currentParams: RemoteSourceParams,
        useTls: Boolean,
    ): RemoteSourceParams

    fun normalizeParams(params: RemoteSourceParams): RemoteSourceParams

    fun validateProtocolFields(form: RemoteSourceForm): RemoteTestError? = null

    companion object {
        val all: List<RemoteProtocolSpec> = listOf(
            SmbProtocolSpec,
            WebDavProtocolSpec,
            OpenListProtocolSpec,
        )

        val supportedSchemes: Set<String> = all.flatMapTo(linkedSetOf()) { it.supportedSchemes }

        fun forType(type: RemoteSourceType): RemoteProtocolSpec = when (type) {
            RemoteSourceType.SMB -> SmbProtocolSpec
            RemoteSourceType.WEBDAV -> WebDavProtocolSpec
            RemoteSourceType.OPENLIST -> OpenListProtocolSpec
        }

                /**
         * OpenList and WebDAV both use http/https; parsing a URL keeps the currently selected OpenList protocol,
         * while other generic HTTP(S)/DAV(S) links without an explicit selection default to WebDAV.
         */
        fun forScheme(scheme: String, currentType: RemoteSourceType): RemoteProtocolSpec? = when {
            scheme in SmbProtocolSpec.supportedSchemes -> SmbProtocolSpec
            currentType == RemoteSourceType.OPENLIST &&
                scheme in OpenListProtocolSpec.supportedSchemes -> OpenListProtocolSpec
            scheme in WebDavProtocolSpec.supportedSchemes -> WebDavProtocolSpec
            else -> null
        }
    }
}

internal data object SmbProtocolSpec : RemoteProtocolSpec {
    override val type: RemoteSourceType = RemoteSourceType.SMB
    override val supportedSchemes: Set<String> = setOf("smb")

    override fun defaultPort(useTls: Boolean): Int = 445

    override fun applyParsedUrl(
        currentParams: RemoteSourceParams,
        parsedPath: String?,
        useTls: Boolean,
    ): RemoteSourceParams {
        val firstShare = parsedPath
            ?.split('/')
            ?.firstOrNull { it.isNotBlank() }
            .orEmpty()
        val existing = currentParams as? RemoteSourceParams.Smb ?: RemoteSourceParams.Smb()
        return existing.copy(share = firstShare.ifEmpty { existing.share })
    }

    override fun applyBarePath(
        currentParams: RemoteSourceParams,
        pathPart: String,
    ): RemoteSourceParams {
        val existing = currentParams as? RemoteSourceParams.Smb ?: return currentParams
        val share = pathPart.split('/').firstOrNull { it.isNotBlank() } ?: return existing
        return existing.copy(share = share)
    }

    override fun applyDiscoveredHost(
        currentParams: RemoteSourceParams,
        useTls: Boolean,
    ): RemoteSourceParams = currentParams as? RemoteSourceParams.Smb ?: RemoteSourceParams.Smb()

    override fun normalizeParams(params: RemoteSourceParams): RemoteSourceParams {
        val smb = params as? RemoteSourceParams.Smb ?: return params
        return smb.copy(share = smb.share.trim(), domain = smb.domain.trim())
    }
}

internal data object WebDavProtocolSpec : RemoteProtocolSpec {
    override val type: RemoteSourceType = RemoteSourceType.WEBDAV
    private val tlsSchemes = setOf("https", "davs", "webdavs")
    override val supportedSchemes: Set<String> = setOf("http", "https", "dav", "davs", "webdav", "webdavs")

    override fun isTlsScheme(scheme: String): Boolean = scheme in tlsSchemes

    override fun defaultPort(useTls: Boolean): Int = if (useTls) 443 else 80

    override fun toggleTls(form: RemoteSourceForm, useTls: Boolean): RemoteSourceForm? {
        val p = form.params as? RemoteSourceParams.WebDav ?: return null
        val currentPort = form.port.trim()
        val swap = currentPort.isEmpty() || currentPort == "80" || currentPort == "443"
        return form.copy(
            params = p.copy(useTls = useTls),
            port = if (swap) defaultPort(useTls).toString() else form.port,
        )
    }

    override fun applyParsedUrl(
        currentParams: RemoteSourceParams,
        parsedPath: String?,
        useTls: Boolean,
    ): RemoteSourceParams {
        val path = parsedPath?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
        val existing = currentParams as? RemoteSourceParams.WebDav ?: RemoteSourceParams.WebDav()
        return existing.copy(basePath = path.ifEmpty { existing.basePath }, useTls = useTls)
    }

    override fun applyBarePath(
        currentParams: RemoteSourceParams,
        pathPart: String,
    ): RemoteSourceParams {
        val existing = currentParams as? RemoteSourceParams.WebDav ?: return currentParams
        val basePath = pathPart.trimEnd('/')
        return if (basePath.isNotBlank()) existing.copy(basePath = basePath) else existing
    }

    override fun applyDiscoveredHost(
        currentParams: RemoteSourceParams,
        useTls: Boolean,
    ): RemoteSourceParams = (currentParams as? RemoteSourceParams.WebDav ?: RemoteSourceParams.WebDav())
        .copy(useTls = useTls)

    override fun normalizeParams(params: RemoteSourceParams): RemoteSourceParams {
        val dav = params as? RemoteSourceParams.WebDav ?: return params
        return dav.copy(basePath = dav.basePath.trim())
    }

    override fun validateProtocolFields(form: RemoteSourceForm): RemoteTestError? =
        RemoteSourceHeaders.validate(form.customHeaders)?.let(RemoteTestError::HeaderFormat)
}

internal data object OpenListProtocolSpec : RemoteProtocolSpec {
    override val type: RemoteSourceType = RemoteSourceType.OPENLIST
    override val supportedSchemes: Set<String> = setOf("http", "https")

    override fun isTlsScheme(scheme: String): Boolean = scheme == "https"

    override fun defaultPort(useTls: Boolean): Int = if (useTls) 443 else 5244

    override fun toggleTls(form: RemoteSourceForm, useTls: Boolean): RemoteSourceForm? {
        val p = form.params as? RemoteSourceParams.OpenList ?: return null
        val currentPort = form.port.trim()
        val swap = currentPort.isEmpty() || currentPort == "5244" || currentPort == "443"
        return form.copy(
            params = p.copy(useTls = useTls),
            port = if (swap) defaultPort(useTls).toString() else form.port,
        )
    }

    override fun applyParsedUrl(
        currentParams: RemoteSourceParams,
        parsedPath: String?,
        useTls: Boolean,
    ): RemoteSourceParams {
        val path = parsedPath?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
        val existing = currentParams as? RemoteSourceParams.OpenList ?: RemoteSourceParams.OpenList()
        return existing.copy(basePath = path.ifEmpty { existing.basePath }, useTls = useTls)
    }

    override fun applyBarePath(
        currentParams: RemoteSourceParams,
        pathPart: String,
    ): RemoteSourceParams {
        val existing = currentParams as? RemoteSourceParams.OpenList ?: return currentParams
        val basePath = pathPart.trimEnd('/')
        return if (basePath.isNotBlank()) existing.copy(basePath = basePath) else existing
    }

    override fun applyDiscoveredHost(
        currentParams: RemoteSourceParams,
        useTls: Boolean,
    ): RemoteSourceParams = (currentParams as? RemoteSourceParams.OpenList ?: RemoteSourceParams.OpenList())
        .copy(useTls = useTls)

    override fun normalizeParams(params: RemoteSourceParams): RemoteSourceParams {
        val openList = params as? RemoteSourceParams.OpenList ?: return params
        return openList.copy(basePath = openList.basePath.trim())
    }
}
