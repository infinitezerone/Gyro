package dev.gyro.core.domain.cast

import android.net.Uri
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.session.SessionExternalSubtitleHolder
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastMediaResolver
import dev.gyro.core.model.CastMediaTarget
import dev.gyro.core.model.CastPositionInfo
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import dev.gyro.core.model.PersistedExternalSubtitle
import dev.gyro.core.network.cast.CastMediaServer
import dev.gyro.core.network.cast.DlnaControlClient
import dev.gyro.core.network.cast.DlnaDiscovery
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultCastControllerTest {

    private val tv1 = CastDevice(
        id = "uuid:tv-1",
        name = "Living Room TV",
        host = "192.168.1.50",
        locationUrl = "http://192.168.1.50:49152/descr.xml",
        avTransportControlUrl = "http://192.168.1.50:49152/av",
        renderingControlUrl = "http://192.168.1.50:49152/rc",
        connectionManagerControlUrl = "http://192.168.1.50:49152/cm",
    )

    private val tvNoRc = tv1.copy(
        id = "uuid:tv-2",
        name = "Bedroom TV",
        renderingControlUrl = null,
    )

    private fun mockUri(uriString: String): Uri = mockk<Uri> {
        every { this@mockk.toString() } returns uriString
        every { lastPathSegment } returns uriString.substringAfterLast('/')
    }

    private fun createSut(
        scope: TestScope,
        currentUri: Uri? = mockUri("gyrosmb://nas/movies/ep01.mkv"),
        timePosMs: Long = 120_000L,
        durationMs: Long = 1_500_000L,
        subtitleHolder: SessionExternalSubtitleHolder = SessionExternalSubtitleHolder(),
        subtitleStore: ExternalSubtitleStore = mockk(relaxed = true),
    ): Sut {
        val discovery = mockk<DlnaDiscovery>()
        val controlClient = mockk<DlnaControlClient>(relaxed = true)
        coEvery { controlClient.getSinkProtocolInfo(any()) } returns emptyList()
        val resolver = mockk<CastMediaResolver>()
        val mediaServer = mockk<CastMediaServer>(relaxed = true)
        val serviceLauncher = mockk<PlaybackServiceLauncher>(relaxed = true)
        val localHost = mockk<DefaultCastController.LocalPlaybackHost>(relaxed = true) {
            every { snapshot() } returns DefaultCastController.LocalMediaSnapshot(
                currentUri = currentUri,
                mediaTitle = "Episode 01",
                timePosMs = timePosMs,
                durationMs = durationMs,
                tracks = emptyList(),
                httpHeaders = mapOf("Authorization" to "Basic abc"),
            )
        }

        val fakeNow = longArrayOf(10_000L)
        val clock = object : GyroClock {
            override fun nowEpochMs(): Long = fakeNow[0]
            override fun uptimeMs(): Long = fakeNow[0]
        }
        val controller = DefaultCastController(
            dlnaDiscovery = discovery,
            dlnaControlClient = controlClient,
            castMediaResolver = resolver,
            castMediaServer = mediaServer,
            scope = scope.backgroundScope,
            serviceLauncher = serviceLauncher,
            externalSubtitleHolder = subtitleHolder,
            externalSubtitleStore = subtitleStore,
            clock = clock,
        )
        controller.attachLocalHost(localHost)
        return Sut(controller, discovery, controlClient, resolver, mediaServer, localHost, serviceLauncher, fakeNow)
    }

    private data class Sut(
        val controller: DefaultCastController,
        val discovery: DlnaDiscovery,
        val controlClient: DlnaControlClient,
        val resolver: CastMediaResolver,
        val mediaServer: CastMediaServer,
        val localHost: DefaultCastController.LocalPlaybackHost,
        val serviceLauncher: PlaybackServiceLauncher,
        val nowMs: LongArray,
    )

    @Test
    fun `discovery updates devices flow and clears scanning flag`() = runTest(StandardTestDispatcher()) {
        val sut = createSut(this)
        every { sut.discovery.discoverDevices(any()) } returns flowOf(listOf(tv1))

        sut.controller.startDiscovery()
        runCurrent()

        assertEquals(listOf(tv1), sut.controller.devices.value)
        assertFalse(sut.controller.isScanning.value)
        sut.controller.stopDiscovery()
    }

    @Test
    fun `castCurrentMedia pauses local playback, seeks to initial position, and polls remote state`() =
        runTest(StandardTestDispatcher()) {
            val sut = createSut(this, timePosMs = 95_000L, durationMs = 1_000_000L)
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), any()) } returns CastMediaTarget(
                url = "http://192.168.1.5:8080/tok/ep01.mkv",
                mimeType = "video/x-matroska",
                title = "Episode 01",
                isProxied = true,
            )
            coEvery { sut.controlClient.getVolume(tv1) } returns 40
            coEvery { sut.controlClient.getMute(tv1) } returns false
            coEvery { sut.controlClient.getTransportInfo(tv1) } returns CastTransportState.PLAYING
            coEvery { sut.controlClient.getPositionInfo(tv1) } returns CastPositionInfo(100_000L, 1_000_000L)

            sut.controller.castCurrentMedia(tv1)
            runCurrent()

            verify(exactly = 1) { sut.localHost.pauseLocal() }
            verify(exactly = 1) { sut.serviceLauncher.start() }
            coVerify(exactly = 1) { sut.controlClient.setMediaAndPlay(tv1, any()) }
            coVerify(exactly = 1) { sut.controlClient.seek(tv1, 95_000L) }

            val connected = sut.controller.sessionState.value as CastSessionState.Connected
            assertEquals("Episode 01", connected.mediaTitle)
            assertEquals(40, connected.volume)
            assertFalse(connected.isMuted)

            sut.nowMs[0] += 5_000L
            advanceTimeBy(1_100L)
            runCurrent()
            val polled = sut.controller.sessionState.value as CastSessionState.Connected
            assertEquals(100_000L, polled.positionMs)
            assertEquals(CastTransportState.PLAYING, polled.transportState)

            sut.controller.togglePlayPause()
            runCurrent()
            coVerify(exactly = 1) { sut.controlClient.pause(tv1) }
            assertEquals(CastTransportState.PAUSED, (sut.controller.sessionState.value as CastSessionState.Connected).transportState)

            sut.controller.togglePlayPause()
            runCurrent()
            coVerify(atLeast = 1) { sut.controlClient.play(tv1) }

            sut.controller.seekRelative(15_000L)
            runCurrent()
            coVerify(exactly = 1) { sut.controlClient.seek(tv1, 115_000L) }

            sut.controller.setVolume(30)
            sut.controller.setVolume(45)
            sut.controller.setVolume(65)
            advanceTimeBy(150L)
            sut.controller.toggleMute()
            runCurrent()
            coVerify(exactly = 0) { sut.controlClient.setVolume(tv1, 30) }
            coVerify(exactly = 0) { sut.controlClient.setVolume(tv1, 45) }
            coVerify(exactly = 1) { sut.controlClient.setVolume(tv1, 65) }
            coVerify(exactly = 1) { sut.controlClient.setMute(tv1, true) }

            sut.controller.disconnect(resumeLocal = true)
            runCurrent()
            assertEquals(CastSessionState.Disconnected, sut.controller.sessionState.value)
            coVerify(exactly = 1) { sut.controlClient.stop(tv1) }
            verify(exactly = 1) { sut.mediaServer.stop() }
            verify(exactly = 1) { sut.localHost.onCastDisconnected("gyrosmb://nas/movies/ep01.mkv", 115_000L, true) }
        }

    @Test
    fun `cast publishes renderer protocol info asynchronously after reaching Connected`() =
        runTest(StandardTestDispatcher()) {
            val sut = createSut(this)
            val reported = listOf(
                DlnaProtocolInfo("http-get", "*", "video/mp4", "*"),
                DlnaProtocolInfo("http-get", "*", "video/x-matroska", "DLNA.ORG_PN=MATROSKA"),
                DlnaProtocolInfo("http-get", "*", "audio/mpeg", "*"),
            )
            val gate = CompletableDeferred<List<DlnaProtocolInfo>>()
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), any()) } returns CastMediaTarget(
                url = "http://192.168.1.5:8080/tok/ep01.mkv",
                mimeType = "video/x-matroska",
                title = "Episode 01",
                isProxied = true,
            )
            coEvery { sut.controlClient.getVolume(tv1) } returns 35
            coEvery { sut.controlClient.getMute(tv1) } returns false
            coEvery { sut.controlClient.getTransportInfo(tv1) } returns CastTransportState.PLAYING
            coEvery { sut.controlClient.getSinkProtocolInfo(tv1) } coAnswers { gate.await() }

            sut.controller.castCurrentMedia(tv1)
            runCurrent()

            val connected = sut.controller.sessionState.value as CastSessionState.Connected
            assertTrue(connected.sinkProtocolInfo.isEmpty())
            coVerify(exactly = 1) { sut.controlClient.setMediaAndPlay(tv1, any()) }
            coVerify(exactly = 1) { sut.controlClient.getSinkProtocolInfo(tv1) }

            gate.complete(reported)
            runCurrent()

            val withFormats = sut.controller.sessionState.value as CastSessionState.Connected
            assertEquals(reported, withFormats.sinkProtocolInfo)
            assertEquals("Episode 01", withFormats.mediaTitle)
            assertEquals(35, withFormats.volume)
        }

    @Test
    fun `protocol info lookup failure leaves the cast connected without invented formats`() =
        runTest(StandardTestDispatcher()) {
            val sut = createSut(this)
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), any()) } returns CastMediaTarget(
                url = "http://192.168.1.5:8080/tok/ep01.mp4",
                mimeType = "video/mp4",
                title = "Episode 01",
                isProxied = true,
            )
            coEvery { sut.controlClient.getVolume(tv1) } returns 25
            coEvery { sut.controlClient.getMute(tv1) } returns false
            coEvery { sut.controlClient.getTransportInfo(tv1) } returns CastTransportState.PLAYING
            coEvery { sut.controlClient.getSinkProtocolInfo(tv1) } throws IllegalStateException("CM unsupported")

            sut.controller.castCurrentMedia(tv1)
            runCurrent()

            val connected = sut.controller.sessionState.value as CastSessionState.Connected
            assertTrue(connected.sinkProtocolInfo.isEmpty())
            coVerify(exactly = 1) { sut.controlClient.getSinkProtocolInfo(tv1) }
        }

    @Test
    fun `pending protocol info lookup does not repopulate a disconnected cast`() =
        runTest(StandardTestDispatcher()) {
            val sut = createSut(this)
            val gate = CompletableDeferred<List<DlnaProtocolInfo>>()
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), any()) } returns CastMediaTarget(
                url = "http://192.168.1.5:8080/tok/ep01.mp4",
                mimeType = "video/mp4",
                title = "Episode 01",
                isProxied = true,
            )
            coEvery { sut.controlClient.getVolume(tv1) } returns 35
            coEvery { sut.controlClient.getMute(tv1) } returns false
            coEvery { sut.controlClient.getTransportInfo(tv1) } returns CastTransportState.PLAYING
            coEvery { sut.controlClient.getSinkProtocolInfo(tv1) } coAnswers { gate.await() }

            sut.controller.castCurrentMedia(tv1)
            runCurrent()
            assertTrue(sut.controller.sessionState.value is CastSessionState.Connected)

            sut.controller.disconnect(resumeLocal = false)
            runCurrent()
            gate.complete(listOf(DlnaProtocolInfo("http-get", "*", "video/mp4", "*")))
            runCurrent()

            assertEquals(CastSessionState.Disconnected, sut.controller.sessionState.value)
        }

    @Test
    fun `disconnect during pending resolve prevents stale Connecting from becoming Connected`() =
        runTest(StandardTestDispatcher()) {
            val sut = createSut(this)
            val gate = CompletableDeferred<CastMediaTarget>()
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), any()) } coAnswers { gate.await() }

            sut.controller.castMedia(tvNoRc, "https://example.com/v.mp4", "V")
            runCurrent()
            assertTrue(sut.controller.sessionState.value is CastSessionState.Connecting)

            sut.controller.disconnect(resumeLocal = false)
            gate.complete(CastMediaTarget("https://example.com/v.mp4", "video/mp4", "V", isProxied = true))
            runCurrent()

            assertEquals(CastSessionState.Disconnected, sut.controller.sessionState.value)
            coVerify(exactly = 0) { sut.controlClient.setMediaAndPlay(any(), any()) }
            verify(atLeast = 1) { sut.mediaServer.stop() }
        }

    @Test
    fun `resolution or DLNA failure surfaces Error state and stops proxy server`() =
        runTest(StandardTestDispatcher()) {
            val sut = createSut(this)
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), any()) } throws IllegalStateException("LAN offline")

            sut.controller.castMedia(tv1, "gyrosmb://nas/a.mkv", "Movie")
            runCurrent()

            val err = sut.controller.sessionState.value as CastSessionState.Error
            assertEquals("LAN offline", err.message)
            assertEquals(tv1, err.device)
            verify(exactly = 1) { sut.mediaServer.stop() }
        }

    @Test
    fun `castCurrentMedia forwards persisted external subtitle path to resolver`() =
        runTest(StandardTestDispatcher()) {
            val uri = mockUri("gyrosmb://nas/movies/ep01.mkv")
            val subHolder = SessionExternalSubtitleHolder()
            val subItem = PersistedExternalSubtitle("ep01.srt", "ep01.srt")
            subHolder.setForUri(uri, listOf(subItem))
            val tempSub = File.createTempFile("cast_sub_", ".srt").apply {
                writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n")
                deleteOnExit()
            }
            val subStore = mockk<ExternalSubtitleStore> {
                every { resolveFile(subItem) } returns tempSub
            }
            val sut = createSut(
                this,
                currentUri = uri,
                timePosMs = 0L,
                subtitleHolder = subHolder,
                subtitleStore = subStore,
            )
            coEvery { sut.resolver.resolveForCast(any(), any(), any(), tempSub.absolutePath) } returns CastMediaTarget(
                url = "http://192.168.1.5:8080/tok/ep01.mkv",
                mimeType = "video/x-matroska",
                title = "Episode 01",
                isProxied = true,
                subtitleUrl = "http://192.168.1.5:8080/tok/sub/ep01.srt",
                subtitleMimeType = "application/x-subrip",
            )

            val uriString = uri.toString()
            sut.controller.castCurrentMedia(tv1)
            runCurrent()

            coVerify(exactly = 1) {
                sut.resolver.resolveForCast(uriString, "Episode 01", any(), tempSub.absolutePath)
            }
        }
}
