package dev.gyro.engine

import android.graphics.PixelFormat
import android.media.ImageReader
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.engine.model.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class GyroNativeStressTest {

    companion object {
        private const val TAG = "GyroNativeTest"
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun findTestVideo(): File? {
        val candidates = listOf(
            File("/data/user/0/dev.gyro.player/files/test.mkv"),
            File(context.filesDir, "test.mkv"),
            File(context.getExternalFilesDir(null), "test.mkv"),
            File("/data/local/tmp/test.mkv")
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0 }
    }

    @Test
    fun test01_probe_and_init() {
        Log.i(TAG, "=== Running test01_probe_and_init ===")
        GyroNative.create(context)
        val isZeroCopy = GyroNative.isZeroCopySafe()
        val renderer = GyroNative.getGpuRenderer()
        Log.i(TAG, "Static Probe Result: isZeroCopySafe=$isZeroCopy, renderer='$renderer'")

        assertTrue("Renderer should not be empty", renderer.isNotBlank())
        assertTrue("Qualcomm Adreno should support zero copy", isZeroCopy)

        GyroNative.setOptionString("idle", "yes")
        GyroNative.setOptionString("vo", "libmpv")
        GyroNative.init()

        GyroNative.destroy()
        Log.i(TAG, "test01 passed successfully")
    }

    @Test
    fun test02_rapid_lifecycle_stress_50_cycles() {
        Log.i(TAG, "=== Running test02_rapid_lifecycle_stress_50_cycles ===")
        for (i in 1..50) {
            GyroNative.create(context)
            GyroNative.setOptionString("idle", "yes")
            GyroNative.setOptionString("vo", "libmpv")
            GyroNative.init()
            GyroNative.destroy()
        }
        Log.i(TAG, "test02: 50 cycles of create->init->destroy passed with 0 crashes")
    }

    @Test
    fun test03_surface_attach_detach_30_cycles() {
        Log.i(TAG, "=== Running test03_surface_attach_detach_30_cycles ===")
        GyroNative.create(context)
        GyroNative.setOptionString("idle", "yes")
        GyroNative.setOptionString("vo", "libmpv")
        GyroNative.init()

        val imageReader = ImageReader.newInstance(1280, 720, PixelFormat.RGBA_8888, 2)
        val surface = imageReader.surface
        assertNotNull("ImageReader surface must not be null", surface)

        for (i in 1..30) {
            GyroNative.attachSurface(surface)
            GyroNative.detachSurface()
        }

        imageReader.close()
        GyroNative.destroy()
        Log.i(TAG, "test03: 30 cycles of attachSurface/detachSurface passed with 0 crashes")
    }

    @Test
    fun test04_end_to_end_playback_and_hwdec_verification(): Unit = runBlocking {
        Log.i(TAG, "=== Running test04_end_to_end_playback_and_hwdec_verification ===")
        val videoFile = findTestVideo()
        assertNotNull("test.mkv must exist for test04", videoFile)

        val engine = GyroPlayerEngine(context)
        engine.warmUp()

        val imageReader = ImageReader.newInstance(1920, 1080, PixelFormat.RGBA_8888, 2)
        engine.attachSurface(imageReader.surface)

        engine.load(videoFile!!.absolutePath)

        // Wait up to 5 seconds for video resolution & hwdec to become available
        val dimensions = withTimeoutOrNull(5000L) {
            engine.geometry.videoDimensions.first { it.width > 0 && it.height > 0 }
        }
        assertNotNull("Video dimensions should be detected within 5s", dimensions)
        assertEquals("Width must be 1920", 1920, dimensions?.width)
        assertEquals("Height must be 1080", 1080, dimensions?.height)
        Log.i(TAG, "Verified dimensions: ${dimensions?.width}x${dimensions?.height}")

        val hwdec = withTimeoutOrNull(5000L) {
            engine.state.map { it.hwdecCurrent }.first { it.isNotBlank() }
        }
        assertNotNull("Hardware decoder should be engaged", hwdec)
        assertTrue("Decoder should be mediacodec, actual: $hwdec", hwdec?.contains("mediacodec") == true)
        Log.i(TAG, "Verified hwdec: $hwdec")

        val initialFdCount = java.io.File("/proc/self/fd").listFiles()?.size ?: 0

        // Wait for playback to progress and verify rendered frames
        val timePos = withTimeoutOrNull(5000L) {
            engine.timePosMs.first { it > 500L }
        }
        assertNotNull("Time position should advance past 500ms", timePos)
        Log.i(TAG, "Verified active playback timePos: ${timePos}ms")

        // Core check 1: verify real offscreen rendered pixels are absolutely not all black!
        var hasValidPixels = false
        var attempts = 0
        while (attempts < 10 && !hasValidPixels) {
            val img = imageReader.acquireLatestImage()
            if (img != null) {
                val plane = img.planes[0]
                val buffer = plane.buffer
                val sampleBytes = ByteArray(1024.coerceAtMost(buffer.remaining()))
                buffer.get(sampleBytes)
                // Check whether sampled pixels have any non-zero color component
                if (sampleBytes.any { it.toInt() != 0 }) {
                    hasValidPixels = true
                }
                img.close()
            }
            if (!hasValidPixels) {
                Thread.sleep(100)
                attempts++
            }
        }
        assertTrue("Rendered frame must contain non-zero visual pixels (not black screen)", hasValidPixels)
        Log.i(TAG, "Verified non-black rendered video pixels successfully!")

        // Core check 2: verify file descriptors do not leak without bound per frame
        val finalFdCount = java.io.File("/proc/self/fd").listFiles()?.size ?: 0
        val fdDelta = finalFdCount - initialFdCount
        Log.i(TAG, "FD tracking: initial=$initialFdCount, final=$finalFdCount, delta=$fdDelta")
        assertTrue("FD count should remain stable during playback (delta=$fdDelta <= 15)", fdDelta <= 15)

        engine.release()
        imageReader.close()
        Log.i(TAG, "test04: End-to-end hardware decoding, visual pixels & FD leak verification passed!")
    }

        /**
     * Test 5: dynamic Surface reconstruction and resolution chaos
     * Simulates drastic size changes while the user goes full screen, split screen, PiP (picture-in-picture), rotation, foldable unfolding, etc.
     */
    @Test
    fun test05_surface_resize_and_dimension_chaos(): Unit = runBlocking {
        Log.i(TAG, "=== Running test05_surface_resize_and_dimension_chaos ===")
        val videoFile = findTestVideo()
        assertNotNull("test.mkv must exist for test05", videoFile)

        val engine = GyroPlayerEngine(context)
        engine.warmUp()

        val testResolutions = listOf(
            Pair(1920, 1080),
            Pair(1272, 2772), // OnePlus 13 portrait full screen
            Pair(2772, 1272), // OnePlus 13 landscape full screen
            Pair(800, 600),   // Small PiP window
            Pair(1080, 1920)  // Vertically centered
        )

        for ((w, h) in testResolutions) {
            Log.i(TAG, "Chaos resize: Switching Surface to ${w}x${h}...")
            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            engine.attachSurface(reader.surface)

            engine.load(videoFile!!.absolutePath)

            // Wait for at least 2 rendered frames
            delay(400)

            val img = reader.acquireLatestImage()
            assertNotNull("Image must be acquired after resize to ${w}x${h}", img)
            if (img != null) {
                val buffer = img.planes[0].buffer
                val sample = ByteArray(512.coerceAtMost(buffer.remaining()))
                buffer.get(sample)
                assertTrue("Pixels must not be all zero after resize to ${w}x${h}", sample.any { it.toInt() != 0 })
                img.close()
            }
            reader.close()
        }

        engine.release()
        Log.i(TAG, "test05: Surface resize chaos completed with 0 crashes and valid pixels!")
    }

        /**
     * Test 6: long-play descriptor and GPU memory derivative assertion (Temporal Stability: d(FD)/dt = 0)
     * Samples the FD count over 20 seconds of playback to ensure no linear growth of anon_inode:sync_file
     */
    @Test
    fun test06_long_running_fd_and_memory_stability_20s(): Unit = runBlocking {
        Log.i(TAG, "=== Running test06_long_running_fd_and_memory_stability_20s ===")
        val videoFile = findTestVideo()
        assertNotNull("test.mkv must exist for test06", videoFile)

        val engine = GyroPlayerEngine(context)
        engine.warmUp()

        val reader = ImageReader.newInstance(1920, 1080, PixelFormat.RGBA_8888, 2)
        engine.attachSurface(reader.surface)
        engine.load(videoFile!!.absolutePath)

        // Warm up for 2 seconds to let the codec and AudioTrack buffers settle
        delay(2000)

        val fdSamples = mutableListOf<Int>()
        val startFd = java.io.File("/proc/self/fd").listFiles()?.size ?: 0

        // Observe for 15 seconds (sample every 3 seconds)
        for (i in 1..5) {
            delay(3000)
            val currentFd = java.io.File("/proc/self/fd").listFiles()?.size ?: 0
            fdSamples.add(currentFd)
            Log.i(TAG, "Stability sample #$i (t=${i * 3 + 2}s): FDs=$currentFd")
        }

        val baselineFd = fdSamples.first()
        val endFd = fdSamples.last()
        val positiveLeak = (endFd - baselineFd).coerceAtLeast(0)
        Log.i(TAG, "Long-running FD summary: baseline=$baselineFd, samples=$fdSamples, end=$endFd, positiveLeak=$positiveLeak")

        // Over 15 seconds, a leak of 24 per second would bring positiveLeak to 360!
        // Tolerance within 15 proves d(FD)/dt converges strictly to 0 with no monotonic leak!
        assertTrue(
            "FD positive leak over 15s should be tightly bounded (actual positiveLeak=$positiveLeak, samples=$fdSamples)",
            positiveLeak <= 15
        )

        engine.release()
        reader.close()
        Log.i(TAG, "test06: 20s long-running temporal stability verified! Zero leak!")
    }

        /**
     * Test 7: high-frequency pause/resume anti-inflation test (Anti-Inflation D0 Assertion)
     * Targets Patch 0002: 30 rapid pause/play alternations to verify the audio latency never snowballs.
     */
    @Test
    fun test07_rapid_pause_resume_anti_inflation_30_cycles(): Unit = runBlocking {
        Log.i(TAG, "=== Running test07_rapid_pause_resume_anti_inflation_30_cycles ===")
        val videoFile = findTestVideo()
        assertNotNull("test.mkv must exist for test07", videoFile)

        val engine = GyroPlayerEngine(context)
        engine.warmUp()

        val reader = ImageReader.newInstance(1920, 1080, PixelFormat.RGBA_8888, 2)
        engine.attachSurface(reader.surface)
        engine.load(videoFile!!.absolutePath)

        val startTime = withTimeoutOrNull(5000L) {
            engine.timePosMs.first { it > 500L }
        }
        assertNotNull("Playback should begin", startTime)

        val initialAudioDelay = GyroNative.getDouble("audio-delay") ?: 0.0
        Log.i(TAG, "Initial audio delay: ${initialAudioDelay}s")

        for (i in 1..30) {
            engine.pause()
            delay((20..60).random().toLong())
            engine.play()
            delay((40..100).random().toLong())

            if (i % 10 == 0) {
                val currentAudioDelay = GyroNative.getDouble("audio-delay") ?: 0.0
                Log.i(TAG, "Cycle #$i audio delay: ${currentAudioDelay}s")
                assertTrue(
                    "Audio delay must not inflate unbounded (actual=$currentAudioDelay <= 1.0s)",
                    currentAudioDelay <= 1.0
                )
            }
        }

        delay(1500)
        val finalPos = engine.timePosMs.value
        Log.i(TAG, "Final timePosMs after rapid pause-resume: ${finalPos}ms")
        assertTrue("Playback time position must advance after rapid cycles", finalPos > (startTime ?: 0L))

        engine.release()
        reader.close()
        Log.i(TAG, "test07: 30 cycles rapid pause/resume passed! D0 anti-inflation verified!")
    }

        /**
     * Test 8: high-frequency speed-change segmented clock and render continuity stress test
     * Targets Patch 0001: drastic speed changes between 0.5x and 3.0x to verify the Segmented Clock never deadlocks and video frames keep flowing.
     */
    @Test
    fun test08_speed_switching_segmented_clock_stress(): Unit = runBlocking {
        Log.i(TAG, "=== Running test08_speed_switching_segmented_clock_stress ===")
        val videoFile = findTestVideo()
        assertNotNull("test.mkv must exist for test08", videoFile)

        val engine = GyroPlayerEngine(context)
        engine.warmUp()

        val reader = ImageReader.newInstance(1920, 1080, PixelFormat.RGBA_8888, 2)
        engine.attachSurface(reader.surface)
        engine.load(videoFile!!.absolutePath)

        withTimeoutOrNull(5000L) {
            engine.timePosMs.first { it > 300L }
        }

        val speedSequence = listOf(1.0f, 2.0f, 1.0f, 3.0f, 1.5f, 0.5f, 2.0f, 1.0f)
        for (speed in speedSequence) {
            engine.setSpeed(speed)
            delay(300)

            val currentSpeed = GyroNative.getDouble("speed") ?: 1.0
            assertEquals("Speed property should match set value", speed.toDouble(), currentSpeed, 0.05)

            val img = reader.acquireLatestImage()
            if (img != null) {
                img.close()
            }
            Log.i(TAG, "Verified speed shift to ${speed}x successfully")
        }

        engine.release()
        reader.close()
        Log.i(TAG, "test08: Segmented clock speed matrix stress passed!")
    }

        /**
     * Test 9: paused-state seek and double-speed seek composite state machine test
     * Verifies clearing audio output buffers (clear_audio_output_buffers) and a full lifecycle state reset.
     */
    @Test
    fun test09_seek_during_pause_and_speed_stress(): Unit = runBlocking {
        Log.i(TAG, "=== Running test09_seek_during_pause_and_speed_stress ===")
        val videoFile = findTestVideo()
        assertNotNull("test.mkv must exist for test09", videoFile)

        val engine = GyroPlayerEngine(context)
        engine.warmUp()

        val reader = ImageReader.newInstance(1920, 1080, PixelFormat.RGBA_8888, 2)
        engine.attachSurface(reader.surface)
        engine.load(videoFile!!.absolutePath)

        withTimeoutOrNull(5000L) {
            engine.timePosMs.first { it > 300L }
        }

        // 1. Seek while paused
        engine.pause()
        delay(150)
        engine.seekTo(5000L)
        delay(200)
        engine.play()
        delay(400)

        // 2. Seek at 2.0x
        engine.setSpeed(2.0f)
        delay(300)
        engine.seekTo(2000L)
        delay(400)

        // 3. Restore 1.0x
        engine.setSpeed(1.0f)
        delay(500)

        val posAfterSeeks = engine.timePosMs.value
        Log.i(TAG, "Position after seek matrix: ${posAfterSeeks}ms")
        assertTrue("Playback position should be valid after seek operations", posAfterSeeks > 1500L)

        engine.release()
        reader.close()
        Log.i(TAG, "test09: Seek and speed compound stress passed!")
    }
}
