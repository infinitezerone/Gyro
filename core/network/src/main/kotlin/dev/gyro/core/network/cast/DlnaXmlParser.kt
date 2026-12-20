package dev.gyro.core.network.cast

import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastPositionInfo
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import java.io.StringReader
import java.net.URI
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

/**
 * Pure XML & SSDP helpers for UPnP/DLNA MediaRenderer discovery and AVTransport/RenderingControl SOAP.
 */
internal object DlnaXmlParser {

    const val AV_TRANSPORT_SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"
    const val RENDERING_CONTROL_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
    const val CONNECTION_MANAGER_SERVICE = "urn:schemas-upnp-org:service:ConnectionManager:1"

    private const val DLNA_PROTOCOL_FLAGS = "DLNA.ORG_OP=01;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    /**
     * Extracts the `LOCATION` HTTP URL from a raw SSDP M-SEARCH response or NOTIFY packet.
     */
    fun parseSsdpLocation(packetText: String): String? {
        var location: String? = null
        var isRelevant = false
        for (rawLine in packetText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase(Locale.US)
            val value = line.substring(colon + 1).trim()
            when (name) {
                "location" -> if (value.startsWith("http://", ignoreCase = true) ||
                    value.startsWith("https://", ignoreCase = true)
                ) {
                    location = value
                }
                "st", "nt" -> if (value.contains("MediaRenderer", ignoreCase = true) ||
                    value.contains("AVTransport", ignoreCase = true) ||
                    value.contains("rootdevice", ignoreCase = true)
                ) {
                    isRelevant = true
                }
            }
        }
        return if (isRelevant) location else null
    }

    /**
     * Parses a UPnP device description XML document into a [CastDevice] if an AVTransport
     * control endpoint is present; returns `null` for non-renderer devices (routers, NAS servers).
     */
    fun parseDeviceDescription(xml: String, locationUrl: String): CastDevice? {
        val doc = parseXmlDocument(xml) ?: return null
        val root = doc.documentElement ?: return null
        val urlBase = firstDirectOrDescendantText(root, "URLBase")?.takeIf { it.isNotBlank() } ?: locationUrl
        val deviceEl = findFirstElement(root, "device") ?: return null
        val services = collectServices(deviceEl)
        val avTransport = services.firstOrNull {
            it.serviceType.contains("AVTransport", ignoreCase = true) && it.controlUrl.isNotBlank()
        } ?: return null
        val renderingControl = services.firstOrNull {
            it.serviceType.contains("RenderingControl", ignoreCase = true) && it.controlUrl.isNotBlank()
        }
        val connectionManager = services.firstOrNull {
            it.serviceType.contains("ConnectionManager", ignoreCase = true) && it.controlUrl.isNotBlank()
        }

        val resolvedAvUrl = resolveUrl(urlBase, avTransport.controlUrl) ?: return null
        val resolvedRcUrl = renderingControl?.let { resolveUrl(urlBase, it.controlUrl) }
        val resolvedCmUrl = connectionManager?.let { resolveUrl(urlBase, it.controlUrl) }
        val host = runCatching { URI(locationUrl).host.orEmpty() }.getOrDefault("")
        val friendlyName = firstDirectText(deviceEl, "friendlyName").orEmpty().ifBlank { host.ifBlank { "DLNA TV" } }
        val udn = firstDirectText(deviceEl, "UDN").orEmpty().ifBlank { locationUrl }

        return CastDevice(
            id = udn,
            name = friendlyName,
            host = host,
            locationUrl = locationUrl,
            avTransportControlUrl = resolvedAvUrl,
            renderingControlUrl = resolvedRcUrl,
            connectionManagerControlUrl = resolvedCmUrl,
            modelName = firstDirectText(deviceEl, "modelName").orEmpty(),
            manufacturer = firstDirectText(deviceEl, "manufacturer").orEmpty(),
        )
    }

    fun buildSetAvTransportUriSoap(
        mediaUrl: String,
        title: String,
        mimeType: String,
        includeMetadata: Boolean = true,
        subtitleUrl: String? = null,
        subtitleMimeType: String? = null,
    ): String {
        val metadata = if (includeMetadata) {
            val escapedTitle = escapeXml(title)
            val escapedUrl = escapeXml(mediaUrl)
            val escapedMime = escapeXml(mimeType.ifBlank { "video/mp4" })
            val subtitleSnippet = if (!subtitleUrl.isNullOrBlank()) {
                val escapedSubUrl = escapeXml(subtitleUrl)
                val subMime = escapeXml(subtitleMimeType?.takeIf { it.isNotBlank() } ?: "application/x-subrip")
                val subType = subtitleTypeFor(subtitleUrl, subtitleMimeType)
                """<res protocolInfo="http-get:*:$subMime:*">$escapedSubUrl</res>""" +
                    """<sec:CaptionInfoEx xmlns:sec="http://www.sec.co.kr/" sec:type="$subType">$escapedSubUrl</sec:CaptionInfoEx>"""
            } else {
                ""
            }
            val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """ +
                """xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
                """xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
                """<item id="0" parentID="-1" restricted="1">""" +
                """<dc:title>$escapedTitle</dc:title>""" +
                """<upnp:class>object.item.videoItem</upnp:class>""" +
                """<res protocolInfo="http-get:*:$escapedMime:$DLNA_PROTOCOL_FLAGS">$escapedUrl</res>""" +
                subtitleSnippet +
                """</item></DIDL-Lite>"""
            escapeXml(didl)
        } else {
            ""
        }
        return wrapSoapEnvelope(
            """<u:SetAVTransportURI xmlns:u="$AV_TRANSPORT_SERVICE">""" +
                """<InstanceID>0</InstanceID>""" +
                """<CurrentURI>${escapeXml(mediaUrl)}</CurrentURI>""" +
                """<CurrentURIMetaData>$metadata</CurrentURIMetaData>""" +
                """</u:SetAVTransportURI>"""
        )
    }

    private fun subtitleTypeFor(subtitleUrl: String, mimeType: String?): String {
        val ext = subtitleUrl.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            ext == "vtt" || mimeType?.contains("vtt", ignoreCase = true) == true -> "vtt"
            ext == "ass" || ext == "ssa" -> "ass"
            ext == "smi" -> "smi"
            else -> "srt"
        }
    }

    fun buildPlaySoap(): String = wrapSoapEnvelope(
        """<u:Play xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID><Speed>1</Speed></u:Play>"""
    )

    fun buildSimpleAvTransportSoap(action: String): String = wrapSoapEnvelope(
        """<u:$action xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID></u:$action>"""
    )

    fun buildGetProtocolInfoSoap(): String = wrapSoapEnvelope(
        """<u:GetProtocolInfo xmlns:u="$CONNECTION_MANAGER_SERVICE"></u:GetProtocolInfo>"""
    )

    /**
     * Parses the comma-separated `SinkProtocolInfo` returned by `ConnectionManager:GetProtocolInfo`.
     * Blank, malformed, and duplicate entries are ignored; devices with missing or partial optional
     * fields are kept as long as protocol, network, and content format are present.
     */
    fun parseSinkProtocolInfo(xml: String): List<DlnaProtocolInfo> {
        val doc = parseXmlDocument(xml) ?: return emptyList()
        val root = doc.documentElement ?: return emptyList()
        // ConnectionManager:1 GetProtocolInfo names its out arguments `Source` and `Sink`.
        // Some older renderers use the related state-variable names instead, so accept both.
        val sinkProtocolInfo = sequenceOf("Sink", "SinkProtocolInfo")
            .mapNotNull { firstDirectOrDescendantText(root, it) }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        return sinkProtocolInfo.split(',').mapNotNull { rawEntry ->
            val entry = rawEntry.trim().removeSurrounding("\"").trim()
            if (entry.isEmpty()) return@mapNotNull null
            val parts = entry.split(':', limit = 4)
            if (parts.size < 3) return@mapNotNull null
            val protocol = parts[0].trim()
            val network = parts[1].trim()
            val contentFormat = parts[2].trim()
            if (protocol.isEmpty() || network.isEmpty() || contentFormat.isEmpty()) return@mapNotNull null
            DlnaProtocolInfo(
                protocol = protocol,
                network = network,
                contentFormat = contentFormat,
                additionalInfo = parts.getOrElse(3) { "" }.trim(),
            )
        }.distinct()
    }

    fun buildSeekSoap(positionMs: Long): String = wrapSoapEnvelope(
        """<u:Seek xmlns:u="$AV_TRANSPORT_SERVICE">""" +
            """<InstanceID>0</InstanceID>""" +
            """<Unit>REL_TIME</Unit>""" +
            """<Target>${formatDlnaTime(positionMs)}</Target>""" +
            """</u:Seek>"""
    )

    fun buildGetVolumeSoap(): String = wrapSoapEnvelope(
        """<u:GetVolume xmlns:u="$RENDERING_CONTROL_SERVICE">""" +
            """<InstanceID>0</InstanceID><Channel>Master</Channel>""" +
            """</u:GetVolume>"""
    )

    fun buildSetVolumeSoap(volumePercent: Int): String = wrapSoapEnvelope(
        """<u:SetVolume xmlns:u="$RENDERING_CONTROL_SERVICE">""" +
            """<InstanceID>0</InstanceID><Channel>Master</Channel>""" +
            """<DesiredVolume>${volumePercent.coerceIn(0, 100)}</DesiredVolume>""" +
            """</u:SetVolume>"""
    )

    fun buildGetMuteSoap(): String = wrapSoapEnvelope(
        """<u:GetMute xmlns:u="$RENDERING_CONTROL_SERVICE">""" +
            """<InstanceID>0</InstanceID><Channel>Master</Channel>""" +
            """</u:GetMute>"""
    )

    fun buildSetMuteSoap(muted: Boolean): String = wrapSoapEnvelope(
        """<u:SetMute xmlns:u="$RENDERING_CONTROL_SERVICE">""" +
            """<InstanceID>0</InstanceID><Channel>Master</Channel>""" +
            """<DesiredMute>${if (muted) 1 else 0}</DesiredMute>""" +
            """</u:SetMute>"""
    )

    fun parsePositionInfo(xml: String): CastPositionInfo {
        val doc = parseXmlDocument(xml) ?: return CastPositionInfo(0L, 0L)
        val root = doc.documentElement ?: return CastPositionInfo(0L, 0L)
        val relTime = firstDirectOrDescendantText(root, "RelTime").orEmpty()
        val duration = firstDirectOrDescendantText(root, "TrackDuration").orEmpty()
        return CastPositionInfo(
            positionMs = parseDlnaTimeMs(relTime),
            durationMs = parseDlnaTimeMs(duration),
        )
    }

    fun parseTransportState(xml: String): CastTransportState {
        val doc = parseXmlDocument(xml) ?: return CastTransportState.IDLE
        val root = doc.documentElement ?: return CastTransportState.IDLE
        val state = firstDirectOrDescendantText(root, "CurrentTransportState").orEmpty().trim().uppercase(Locale.US)
        return when (state) {
            "PLAYING" -> CastTransportState.PLAYING
            "PAUSED_PLAYBACK", "PAUSED_RECORDING" -> CastTransportState.PAUSED
            "TRANSITIONING" -> CastTransportState.TRANSITIONING
            "STOPPED" -> CastTransportState.STOPPED
            "NO_MEDIA_PRESENT" -> CastTransportState.NO_MEDIA
            else -> CastTransportState.IDLE
        }
    }

    fun parseVolume(xml: String): Int? {
        val doc = parseXmlDocument(xml) ?: return null
        val root = doc.documentElement ?: return null
        return firstDirectOrDescendantText(root, "CurrentVolume")?.trim()?.toIntOrNull()?.coerceIn(0, 100)
    }

    fun parseMute(xml: String): Boolean? {
        val doc = parseXmlDocument(xml) ?: return null
        val root = doc.documentElement ?: return null
        val raw = firstDirectOrDescendantText(root, "CurrentMute")?.trim() ?: return null
        return raw == "1" || raw.equals("true", ignoreCase = true)
    }

    fun formatDlnaTime(positionMs: Long): String {
        val totalSeconds = (positionMs.coerceAtLeast(0L)) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    fun parseDlnaTimeMs(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("NOT_IMPLEMENTED", ignoreCase = true)) return 0L
        val parts = trimmed.split(':')
        if (parts.size != 3) return 0L
        val hours = parts[0].toLongOrNull() ?: return 0L
        val minutes = parts[1].toLongOrNull() ?: return 0L
        val secPart = parts[2].substringBefore('.')
        val fracPart = parts[2].substringAfter('.', "")
        val seconds = secPart.toLongOrNull() ?: return 0L
        val millis = if (fracPart.isEmpty()) {
            0L
        } else {
            fracPart.take(3).padEnd(3, '0').toLongOrNull() ?: 0L
        }
        return ((hours * 3600L + minutes * 60L + seconds) * 1000L + millis).coerceAtLeast(0L)
    }

    private fun wrapSoapEnvelope(body: String): String =
        """<?xml version="1.0" encoding="utf-8"?>""" +
            """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
            """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
            """<s:Body>$body</s:Body></s:Envelope>"""

    private fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    private data class ServiceEntry(val serviceType: String, val controlUrl: String)

    private fun collectServices(deviceEl: Element): List<ServiceEntry> {
        val out = mutableListOf<ServiceEntry>()
        val children = deviceEl.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            val name = localTag(child)
            if (name == "serviceList") {
                val svcNodes = child.childNodes
                for (j in 0 until svcNodes.length) {
                    val svc = svcNodes.item(j) as? Element ?: continue
                    if (localTag(svc) == "service") {
                        val type = firstDirectText(svc, "serviceType").orEmpty().trim()
                        val ctrl = firstDirectText(svc, "controlURL").orEmpty().trim()
                        if (type.isNotEmpty() && ctrl.isNotEmpty()) {
                            out += ServiceEntry(type, ctrl)
                        }
                    }
                }
            } else if (name == "deviceList") {
                val nested = child.childNodes
                for (j in 0 until nested.length) {
                    val sub = nested.item(j) as? Element ?: continue
                    if (localTag(sub) == "device") {
                        out += collectServices(sub)
                    }
                }
            }
        }
        return out
    }

    private fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String? = runCatching {
        val normalized = relativeOrAbsolute.trim()
        URI(baseUrl).resolve(normalized).toString()
    }.getOrNull()

    private fun parseXmlDocument(xml: String): Document? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }.getOrNull()

    private fun localTag(element: Element): String =
        element.localName ?: element.nodeName.substringAfter(':')

    private fun firstDirectText(parent: Element, tagName: String): String? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.ELEMENT_NODE && localTag(child as Element) == tagName) {
                return child.textContent?.trim()
            }
        }
        return null
    }

    private fun findFirstElement(parent: Element, tagName: String): Element? {
        if (localTag(parent) == tagName) return parent
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.ELEMENT_NODE) {
                findFirstElement(child as Element, tagName)?.let { return it }
            }
        }
        return null
    }

    private fun firstDirectOrDescendantText(parent: Element, tagName: String): String? =
        findFirstElement(parent, tagName)?.textContent?.trim()
}
