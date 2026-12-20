package dev.gyro.core.network.cast

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastMediaTarget
import dev.gyro.core.model.CastPositionInfo
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Executes UPnP AVTransport, RenderingControl & ConnectionManager SOAP requests against a [CastDevice].
 */
@Singleton
class DlnaControlClient @Inject constructor(
    @BaseHttpClient private val okHttpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val soapClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    suspend fun setMediaAndPlay(
        device: CastDevice,
        target: CastMediaTarget,
    ) {
        try {
            sendSoap(
                controlUrl = device.avTransportControlUrl,
                serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
                action = "SetAVTransportURI",
                body = DlnaXmlParser.buildSetAvTransportUriSoap(
                    mediaUrl = target.url,
                    title = target.title,
                    mimeType = target.mimeType,
                    includeMetadata = true,
                    subtitleUrl = target.subtitleUrl,
                    subtitleMimeType = target.subtitleMimeType,
                ),
            )
        } catch (expected: DlnaSoapException) {
            // Some renderers reject DIDL-Lite metadata with HTTP 500; retry with empty metadata.
            if (expected.statusCode == 500) {
                sendSoap(
                    controlUrl = device.avTransportControlUrl,
                    serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
                    action = "SetAVTransportURI",
                    body = DlnaXmlParser.buildSetAvTransportUriSoap(
                        mediaUrl = target.url,
                        title = target.title,
                        mimeType = target.mimeType,
                        includeMetadata = false,
                    ),
                )
            } else {
                throw expected
            }
        }
        play(device)
    }

    suspend fun play(device: CastDevice) {
        sendSoap(
            controlUrl = device.avTransportControlUrl,
            serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
            action = "Play",
            body = DlnaXmlParser.buildPlaySoap(),
        )
    }

    suspend fun pause(device: CastDevice) {
        sendSoap(
            controlUrl = device.avTransportControlUrl,
            serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
            action = "Pause",
            body = DlnaXmlParser.buildSimpleAvTransportSoap("Pause"),
        )
    }

    suspend fun stop(device: CastDevice) {
        sendSoap(
            controlUrl = device.avTransportControlUrl,
            serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
            action = "Stop",
            body = DlnaXmlParser.buildSimpleAvTransportSoap("Stop"),
        )
    }

    suspend fun seek(device: CastDevice, positionMs: Long) {
        sendSoap(
            controlUrl = device.avTransportControlUrl,
            serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
            action = "Seek",
            body = DlnaXmlParser.buildSeekSoap(positionMs),
        )
    }

    suspend fun getPositionInfo(device: CastDevice): CastPositionInfo {
        val xml = sendSoap(
            controlUrl = device.avTransportControlUrl,
            serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
            action = "GetPositionInfo",
            body = DlnaXmlParser.buildSimpleAvTransportSoap("GetPositionInfo"),
        )
        return DlnaXmlParser.parsePositionInfo(xml)
    }

    suspend fun getTransportInfo(device: CastDevice): CastTransportState {
        val xml = sendSoap(
            controlUrl = device.avTransportControlUrl,
            serviceType = DlnaXmlParser.AV_TRANSPORT_SERVICE,
            action = "GetTransportInfo",
            body = DlnaXmlParser.buildSimpleAvTransportSoap("GetTransportInfo"),
        )
        return DlnaXmlParser.parseTransportState(xml)
    }

    /** Queries the renderer's advertised sink formats without intercepting or delaying casting. */
    suspend fun getSinkProtocolInfo(device: CastDevice): List<DlnaProtocolInfo> {
        val url = device.connectionManagerControlUrl ?: return emptyList()
        val xml = sendSoap(
            controlUrl = url,
            serviceType = DlnaXmlParser.CONNECTION_MANAGER_SERVICE,
            action = "GetProtocolInfo",
            body = DlnaXmlParser.buildGetProtocolInfoSoap(),
        )
        return DlnaXmlParser.parseSinkProtocolInfo(xml)
    }

    suspend fun getVolume(device: CastDevice): Int? {
        val url = device.renderingControlUrl ?: return null
        val xml = sendSoap(
            controlUrl = url,
            serviceType = DlnaXmlParser.RENDERING_CONTROL_SERVICE,
            action = "GetVolume",
            body = DlnaXmlParser.buildGetVolumeSoap(),
        )
        return DlnaXmlParser.parseVolume(xml)
    }

    suspend fun setVolume(device: CastDevice, volumePercent: Int) {
        val url = device.renderingControlUrl ?: return
        sendSoap(
            controlUrl = url,
            serviceType = DlnaXmlParser.RENDERING_CONTROL_SERVICE,
            action = "SetVolume",
            body = DlnaXmlParser.buildSetVolumeSoap(volumePercent),
        )
    }

    suspend fun getMute(device: CastDevice): Boolean? {
        val url = device.renderingControlUrl ?: return null
        val xml = sendSoap(
            controlUrl = url,
            serviceType = DlnaXmlParser.RENDERING_CONTROL_SERVICE,
            action = "GetMute",
            body = DlnaXmlParser.buildGetMuteSoap(),
        )
        return DlnaXmlParser.parseMute(xml)
    }

    suspend fun setMute(device: CastDevice, muted: Boolean) {
        val url = device.renderingControlUrl ?: return
        sendSoap(
            controlUrl = url,
            serviceType = DlnaXmlParser.RENDERING_CONTROL_SERVICE,
            action = "SetMute",
            body = DlnaXmlParser.buildSetMuteSoap(muted),
        )
    }

    private suspend fun sendSoap(
        controlUrl: String,
        serviceType: String,
        action: String,
        body: String,
    ): String = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(controlUrl)
            .header("SOAPACTION", "\"$serviceType#$action\"")
            .post(body.toRequestBody(XML_MEDIA_TYPE))
            .build()
        soapClient.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw DlnaSoapException(
                    statusCode = response.code,
                    message = "DLNA $action failed: HTTP ${response.code}",
                )
            }
            responseBody
        }
    }

    class DlnaSoapException(
        val statusCode: Int,
        message: String,
    ) : IOException(message)

    private companion object {
        private val XML_MEDIA_TYPE = "text/xml; charset=\"utf-8\"".toMediaType()
    }
}
