package dev.gyro.engine.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemuxerCacheEvaluatorTest {

    private val MB = 1024L * 1024L

    @Test
    fun testTargetTypeResolution() {
        assertEquals(MediaTargetType.LOCAL, DemuxerCacheEvaluator.resolveTargetType("/storage/emulated/0/Movies/test.mp4"))
        assertEquals(MediaTargetType.LOCAL, DemuxerCacheEvaluator.resolveTargetType("file:///storage/emulated/0/Movies/test.mkv"))
        assertEquals(MediaTargetType.LOCAL, DemuxerCacheEvaluator.resolveTargetType("content://media/external/video/media/123"))

        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("gyrosmb://192.168.1.100/share/video.mp4"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("gyrodav://nas.local/dav/movie.mkv"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("smb://10.0.0.2/media/film.mp4"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("http://192.168.31.50:8080/video.mp4"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("http://10.1.2.3/movie.mp4"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("http://172.20.0.1:5000/stream.mkv"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("http://localhost:8080/test.mp4"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("http://127.0.0.1:8080/test.mp4"))
        assertEquals(MediaTargetType.LOCAL_NAS, DemuxerCacheEvaluator.resolveTargetType("http://mynas.local/stream.mkv"))

        assertEquals(MediaTargetType.PUBLIC_NETWORK, DemuxerCacheEvaluator.resolveTargetType("https://example.com/video.mp4"))
        assertEquals(MediaTargetType.PUBLIC_NETWORK, DemuxerCacheEvaluator.resolveTargetType("http://8.8.8.8/stream.m3u8"))
        assertEquals(MediaTargetType.PUBLIC_NETWORK, DemuxerCacheEvaluator.resolveTargetType("rtsp://wowzaec2demo.streamlock.net/vod/mp4:BigBuckBunny_115k.mp4"))
    }

    @Test
    fun testPrivateLanHostDetector() {
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("192.168.1.1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("192.168.0.254"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("10.0.0.1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("10.255.255.255"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("172.16.0.1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("172.31.255.255"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("127.0.0.1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("localhost"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("synology.local"))

        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("172.15.0.1"))
        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("172.32.0.1"))
        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("8.8.8.8"))
        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("1.1.1.1"))
        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("bilibili.com"))
    }

    @Test
    fun testLocalFiles_scalesByRamTier() {
        val lowRam = DemuxerCacheEvaluator.evaluate(
            target = "/storage/test.mp4",
            context = null,
            explicitRamTier = DeviceRamTier.LOW,
            explicitMetered = false,
        )
        assertEquals(24L * MB, lowRam.forwardBytes)
        assertEquals(12L * MB, lowRam.backBytes)
        assertEquals(10, lowRam.readaheadSecs)

        val medRam = DemuxerCacheEvaluator.evaluate(
            target = "file:///storage/test.mp4",
            context = null,
            explicitRamTier = DeviceRamTier.MEDIUM,
            explicitMetered = false,
        )
        assertEquals(32L * MB, medRam.forwardBytes)
        assertEquals(16L * MB, medRam.backBytes)
        assertEquals(15, medRam.readaheadSecs)

        val highRam = DemuxerCacheEvaluator.evaluate(
            target = "content://media/1",
            context = null,
            explicitRamTier = DeviceRamTier.HIGH,
            explicitMetered = false,
        )
        assertEquals(48L * MB, highRam.forwardBytes)
        assertEquals(24L * MB, highRam.backBytes)
        assertEquals(20, highRam.readaheadSecs)
    }

    @Test
    fun testLocalNas_grantsGenerousBufferForHighBitrate() {
        val lowRam = DemuxerCacheEvaluator.evaluate(
            target = "gyrosmb://192.168.1.10/share/4k.mkv",
            context = null,
            explicitRamTier = DeviceRamTier.LOW,
            explicitMetered = false,
        )
        assertEquals(64L * MB, lowRam.forwardBytes)
        assertEquals(32L * MB, lowRam.backBytes)
        assertEquals(20, lowRam.readaheadSecs)

        val medRam = DemuxerCacheEvaluator.evaluate(
            target = "gyrodav://nas.local/4k.mkv",
            context = null,
            explicitRamTier = DeviceRamTier.MEDIUM,
            explicitMetered = false,
        )
        assertEquals(96L * MB, medRam.forwardBytes)
        assertEquals(48L * MB, medRam.backBytes)
        assertEquals(30, medRam.readaheadSecs)

        val highRam = DemuxerCacheEvaluator.evaluate(
            target = "http://192.168.2.1/4k.mkv",
            context = null,
            explicitRamTier = DeviceRamTier.HIGH,
            explicitMetered = false,
        )
        assertEquals(128L * MB, highRam.forwardBytes)
        assertEquals(64L * MB, highRam.backBytes)
        assertEquals(45, highRam.readaheadSecs)
    }

    @Test
    fun testPublicNetwork_meteredThrottlesDataQuota() {
        val meteredHighRam = DemuxerCacheEvaluator.evaluate(
            target = "https://cdn.example.com/video.mp4",
            context = null,
            explicitRamTier = DeviceRamTier.HIGH,
            explicitMetered = true,
        )
        // Metered cellular: throttle down to 32MB and 10s to prevent mobile quota loss
        assertEquals(32L * MB, meteredHighRam.forwardBytes)
        assertEquals(16L * MB, meteredHighRam.backBytes)
        assertEquals(10, meteredHighRam.readaheadSecs)
        assertTrue(meteredHighRam.isMetered)

        val meteredLowRam = DemuxerCacheEvaluator.evaluate(
            target = "https://cdn.example.com/video.mp4",
            context = null,
            explicitRamTier = DeviceRamTier.LOW,
            explicitMetered = true,
        )
        assertEquals(32L * MB, meteredLowRam.forwardBytes)
        assertEquals(16L * MB, meteredLowRam.backBytes)
        assertEquals(10, meteredLowRam.readaheadSecs)
    }

    @Test
    fun testPublicNetwork_unmeteredWifiExpandsByRam() {
        val unmeteredMedRam = DemuxerCacheEvaluator.evaluate(
            target = "https://cdn.example.com/video.mp4",
            context = null,
            explicitRamTier = DeviceRamTier.MEDIUM,
            explicitMetered = false,
        )
        assertEquals(96L * MB, unmeteredMedRam.forwardBytes)
        assertEquals(48L * MB, unmeteredMedRam.backBytes)
        assertEquals(25, unmeteredMedRam.readaheadSecs)

        val unmeteredHighRam = DemuxerCacheEvaluator.evaluate(
            target = "https://cdn.example.com/video.mp4",
            context = null,
            explicitRamTier = DeviceRamTier.HIGH,
            explicitMetered = false,
        )
        assertEquals(128L * MB, unmeteredHighRam.forwardBytes)
        assertEquals(64L * MB, unmeteredHighRam.backBytes)
        assertEquals(35, unmeteredHighRam.readaheadSecs)
    }

    @Test
    fun testSanitizeTargetForLog_stripsCredentialsAndQuerySecrets() {
        assertEquals(
            "https://cdn.example.com/media/video.mp4",
            DemuxerCacheEvaluator.sanitizeTargetForLog(
                "https://alice:s3cr3t@cdn.example.com/media/video.mp4?token=abc123#t=10"
            )
        )
        assertEquals(
            "gyrosmb://192.168.1.10/share/movie.mkv",
            DemuxerCacheEvaluator.sanitizeTargetForLog(
                "gyrosmb://admin:password@192.168.1.10/share/movie.mkv"
            )
        )
        assertEquals(
            "/storage/emulated/0/Movies/test.mp4",
            DemuxerCacheEvaluator.sanitizeTargetForLog("/storage/emulated/0/Movies/test.mp4")
        )
    }

    @Test
    fun testPrivateLanHost_detectsTailscaleCgnatAndIpv6LocalPrefixes() {
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("100.64.0.1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("100.127.255.254"))
        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("100.63.255.255"))
        assertFalse(DemuxerCacheEvaluator.isPrivateLanHost("100.128.0.1"))

        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("fd7a:115c:a1e0::1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("fc00::1"))
        assertTrue(DemuxerCacheEvaluator.isPrivateLanHost("fe80::1"))
    }

    @Test
    fun testLocalNas_meteredThrottlesDataQuota() {
        val meteredNas = DemuxerCacheEvaluator.evaluate(
            target = "gyrodav://nas.local/4k.mkv",
            context = null,
            explicitRamTier = DeviceRamTier.HIGH,
            explicitMetered = true,
        )
        assertEquals(32L * MB, meteredNas.forwardBytes)
        assertEquals(16L * MB, meteredNas.backBytes)
        assertEquals(10, meteredNas.readaheadSecs)
        assertTrue(meteredNas.isMetered)
    }
}
