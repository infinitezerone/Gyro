package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import android.view.Surface
import dev.gyro.core.data.repository.DefaultMpvConfigRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.model.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Adversarial stress and priority collision test suite for Milestone 2:
 * 1. Concurrency stress on FakeMpvNativeBridge and GyroPlayerEngine
 * 2. Collision scenarios where mpv.conf contains protected keys
 * 3. GUI settings vs mpv.conf priority ordering
 * 4. Rapid lifecycle transitions and surface attachment/detachment
 */
class GyroPlayerEngineM2StressTest {

    /**
     * Settings over an in-memory DataStore. [SettingsRepository.updateSettings] applies to the
     * in-memory flow synchronously, which is what the assertions read immediately afterwards.
     */
    private fun testSettingsRepo(settings: UserSettings = UserSettings()): SettingsRepository {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = UserSettingsDataStoreFactory.createInMemory(settings, scope)
        val repo = DefaultSettingsRepository(store)
        // stateIn propagates asynchronously; block until the repository reports the seeded value,
        // otherwise warmUp() would read the initial defaults.
        runBlocking {
            repo.updateSettings { settings }
            repo.settings.first { it == settings }
        }
        return repo
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("engine_m2_stress")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = this@GyroPlayerEngineM2StressTest.filesDir
        }
        fakeBridge = FakeMpvNativeBridge()
    }

    // =========================================================================
    // 1. Concurrency Stress on FakeMpvNativeBridge & GyroPlayerEngine
    // =========================================================================

    @Test
    fun testConcurrency_fakeMpvNativeBridge_concurrentCommands() {
        val threadCount = 16
        val iterationsPerThread = 100
        val totalExpected = threadCount * iterationsPerThread
        val executor = Executors.newFixedThreadPool(threadCount)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val firstError = AtomicReference<Throwable?>(null)

        for (t in 0 until threadCount) {
            val threadId = t
            executor.execute {
                try {
                    startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until iterationsPerThread) {
                        fakeBridge.command(arrayOf("seek", "$i", "relative", "t=$threadId"))
                    }
                } catch (e: Throwable) {
                    firstError.compareAndSet(null, e)
                } finally {
                    doneGate.countDown()
                }
            }
        }

        startGate.countDown()
        assertTrue("Timeout awaiting command threads", doneGate.await(10, TimeUnit.SECONDS))
        executor.shutdown()

        assertNull("Exceptions occurred during concurrent commands: ${firstError.get()}", firstError.get())
        val recordedCount = fakeBridge.commands.size
        assertEquals(
            "FakeMpvNativeBridge MUST be thread-safe as claimed in KDoc, but lost ${totalExpected - recordedCount} commands",
            totalExpected,
            recordedCount
        )
    }

    @Test
    fun testConcurrency_fakeMpvNativeBridge_concurrentSurfaceAttachmentAndCounters() {
        val threadCount = 16
        val iterationsPerThread = 50
        val totalExpected = threadCount * iterationsPerThread
        val executor = Executors.newFixedThreadPool(threadCount)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val surface = createTestSurface()

        for (t in 0 until threadCount) {
            executor.execute {
                try {
                    startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until iterationsPerThread) {
                        fakeBridge.attachSurface(surface)
                        fakeBridge.detachSurface()
                    }
                } finally {
                    doneGate.countDown()
                }
            }
        }

        startGate.countDown()
        assertTrue("Timeout awaiting surface threads", doneGate.await(10, TimeUnit.SECONDS))
        executor.shutdown()

        val recordedAttach = fakeBridge.attachSurfaceCount
        val recordedDetach = fakeBridge.detachSurfaceCount
        val recordedAttachedSurfaces = fakeBridge.attachedSurfaces.size

        assertEquals(
            "FakeMpvNativeBridge attachSurfaceCount must equal totalExpected, but lost ${totalExpected - recordedAttach} increments",
            totalExpected,
            recordedAttach
        )
        assertEquals(
            "FakeMpvNativeBridge detachSurfaceCount must equal totalExpected, but lost ${totalExpected - recordedDetach} increments",
            totalExpected,
            recordedDetach
        )
        assertEquals(
            "FakeMpvNativeBridge attachedSurfaces.size must equal totalExpected, but lost ${totalExpected - recordedAttachedSurfaces} items",
            totalExpected,
            recordedAttachedSurfaces
        )
    }

    @Test
    fun testConcurrency_fakeMpvNativeBridge_concurrentPropertyAccess() {
        val threadCount = 16
        val iterationsPerThread = 100
        val executor = Executors.newFixedThreadPool(threadCount)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val firstError = AtomicReference<Throwable?>(null)

        for (t in 0 until threadCount) {
            val threadId = t
            executor.execute {
                try {
                    startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until iterationsPerThread) {
                        val propKey = "prop_$threadId"
                        fakeBridge.setPropertyString(propKey, "val_$i")
                        fakeBridge.setPropertyDouble("double_$threadId", i.toDouble())
                        fakeBridge.setPropertyLong("long_$threadId", i.toLong())
                        fakeBridge.setPropertyBoolean("flag_$threadId", i % 2 == 0)

                        fakeBridge.getPropertyString(propKey)
                        fakeBridge.getPropertyDouble("double_$threadId")
                        fakeBridge.getPropertyLong("long_$threadId")
                        fakeBridge.getPropertyBoolean("flag_$threadId")
                    }
                } catch (e: Throwable) {
                    firstError.compareAndSet(null, e)
                } finally {
                    doneGate.countDown()
                }
            }
        }

        startGate.countDown()
        assertTrue("Timeout awaiting property threads", doneGate.await(10, TimeUnit.SECONDS))
        executor.shutdown()

        assertNull("Exceptions occurred during concurrent property access: ${firstError.get()}", firstError.get())
    }

    @Test
    fun testConcurrency_gyroPlayerEngine_concurrentEnsureInitialized() {
        val threadCount = 16
        val executor = Executors.newFixedThreadPool(threadCount)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val firstError = AtomicReference<Throwable?>(null)

        val engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)

        for (t in 0 until threadCount) {
            executor.execute {
                try {
                    startGate.await(5, TimeUnit.SECONDS)
                    engine.warmUp()
                } catch (e: Throwable) {
                    firstError.compareAndSet(null, e)
                } finally {
                    doneGate.countDown()
                }
            }
        }

        startGate.countDown()
        assertTrue("Timeout awaiting warmUp", doneGate.await(10, TimeUnit.SECONDS))
        executor.shutdown()

        assertNull("Exceptions during concurrent warmUp: ${firstError.get()}", firstError.get())
        // create and init must be executed exactly once despite 16 concurrent callers
        assertEquals("Bridge create must be called exactly once", 1, fakeBridge.createCount)
        assertEquals("Bridge init must be called exactly once", 1, fakeBridge.initCount)
    }

    @Test
    fun testConcurrency_gyroPlayerEngine_concurrentAudioFilterUpdates() {
        val engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)
        engine.warmUp()

        val threadCount = 12
        val iterationsPerThread = 50
        val executor = Executors.newFixedThreadPool(threadCount)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val firstError = AtomicReference<Throwable?>(null)

        for (t in 0 until threadCount) {
            val threadId = t
            executor.execute {
                try {
                    startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until iterationsPerThread) {
                        when (threadId % 4) {
                            0 -> engine.audio.setSoftwareVolume(100.0 + (i % 100))
                            1 -> engine.audio.resetSoftwareGain()
                            2 -> engine.audio.setNightMode(i % 2 == 0)
                            3 -> engine.audio.setStereoDownmix(i % 2 == 1)
                        }
                    }
                } catch (e: Throwable) {
                    firstError.compareAndSet(null, e)
                } finally {
                    doneGate.countDown()
                }
            }
        }

        startGate.countDown()
        assertTrue("Timeout awaiting filter threads", doneGate.await(10, TimeUnit.SECONDS))
        executor.shutdown()

        assertNull("Exceptions during concurrent audio filter updates: ${firstError.get()}", firstError.get())
    }

    // =========================================================================
    // 2. Protected Keys Collision Scenarios
    // =========================================================================

    @Test
    fun testCollision_protectedKeys_uppercaseAndLeadingDashes() {
        val confFile = File(filesDir, "mpv.conf").apply {
            writeText(
                """
                # Adversarial variations of protected keys
                VO=gpu
                --vo=vdpau
                Vo=opengl
                IDLE=no
                --idle=no
                no-idle
                WID=99999
                --wid=12345
                KEEP-OPEN=no
                --keep-open=no
                no-keep-open
                GPU-CONTEXT=wayland
                --gpu-context=x11
                # Legitimate options that should survive
                demuxer-max-bytes=134217728
                network-timeout=30
                ytdl=yes
                """.trimIndent()
            )
        }
        val mpvRepo = DefaultMpvConfigRepository(context = testContext, ioDispatcher = Dispatchers.IO)

        val engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge
        )
        engine.configure(userOptions = runBlocking { mpvRepo.getParsedOptions() })
        engine.warmUp()

        // 1. Invariant keys must remain locked to engine contracts
        assertEquals("vo must be libmpv", "libmpv", fakeBridge.options["vo"])
        assertEquals("idle must be yes", "yes", fakeBridge.options["idle"])
        assertEquals("keep-open must be yes", "yes", fakeBridge.options["keep-open"])
        assertEquals("ytdl must stay no", "no", fakeBridge.options["ytdl"])

        // 2. wid and gpu-context must not be injected into options
        assertFalse("wid must not be present in options", fakeBridge.options.containsKey("wid"))
        assertFalse("WID must not be present in options", fakeBridge.options.containsKey("WID"))
        assertFalse("gpu-context must not be present in options", fakeBridge.options.containsKey("gpu-context"))
        assertFalse("GPU-CONTEXT must not be present in options", fakeBridge.options.containsKey("GPU-CONTEXT"))

        // 3. Legitimate options must be injected
        assertEquals("134217728", fakeBridge.options["demuxer-max-bytes"])
        assertEquals("30", fakeBridge.options["network-timeout"])
    }

    @Test
    fun testCollision_protectedKeys_withInlineCommentsAndWhitespace() {
        val confFile = File(filesDir, "mpv.conf").apply {
            writeText(
                """
                  vo  =  gpu  # override video output
                  idle  =  no # do not stay idle
                  wid  =  777 # native window handle
                  keep-open  =  no # close immediately
                  gpu-context  =  drm # drm context
                  sub-font  =  'Noto Sans' # custom font
                """.trimIndent()
            )
        }
        val mpvRepo = DefaultMpvConfigRepository(context = testContext, ioDispatcher = Dispatchers.IO)

        val engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge
        )
        engine.configure(userOptions = runBlocking { mpvRepo.getParsedOptions() })
        engine.warmUp()

        assertEquals("libmpv", fakeBridge.options["vo"])
        assertEquals("yes", fakeBridge.options["idle"])
        assertEquals("yes", fakeBridge.options["keep-open"])
        assertFalse(fakeBridge.options.containsKey("wid"))
        assertFalse(fakeBridge.options.containsKey("gpu-context"))
        assertEquals("Noto Sans", fakeBridge.options["sub-font"])
    }

    // =========================================================================
    // 3. GUI Settings vs mpv.conf Priority Ordering
    // =========================================================================

    @Test
    fun testPriority_hwdecMpvConf_overridesGuiWhenExplicit() {
        File(filesDir, "mpv.conf").apply {
            writeText("hwdec=no\n")
        }
        val mpvRepo = DefaultMpvConfigRepository(context = testContext, ioDispatcher = Dispatchers.IO)
        val settings = UserSettings(defaultHwdec = "mediacodec-copy")

        val engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge
        )
        engine.configure(userOptions = runBlocking { mpvRepo.getParsedOptions() }, settings = settings)
        engine.warmUp()

        // Explicit mpv.conf 'hwdec=no' wins over GUI setting 'mediacodec-copy'
        assertEquals("no", fakeBridge.options["hwdec"])
    }

    @Test
    fun testPriority_hwdecDefaultsToHardwareWithCopyFallbackWhenUnset() {
        File(filesDir, "mpv.conf").apply {
            writeText("# no hwdec override\n")
        }
        val mpvRepo = DefaultMpvConfigRepository(context = testContext, ioDispatcher = Dispatchers.IO)
        val settings = UserSettings()

        val engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge
        )
        engine.configure(userOptions = runBlocking { mpvRepo.getParsedOptions() }, settings = settings)
        engine.warmUp()

        // When mpv.conf omits hwdec, GUI default applies with the copy-back fallback and
        // mpv's own software fallback armed for decode errors.
        assertEquals("mediacodec,mediacodec-copy", fakeBridge.options["hwdec"])
        assertEquals("5", fakeBridge.options["hwdec-software-fallback"])
    }

    @Test
    fun testPriority_subAutoMpvConf_overridesGuiAndFallsBackWhenUnset() {
        // Test case A: mpv.conf says all, GUI says false -> explicit mpv.conf wins ("all")
        val dirA = tempFolder.newFolder("dirA")
        File(dirA, "mpv.conf").writeText("sub-auto=all\n")
        val ctxA = object : ContextWrapper(null) { override fun getFilesDir() = dirA }
        val mpvRepoA = DefaultMpvConfigRepository(context = ctxA, ioDispatcher = Dispatchers.IO)
        val settingsA = UserSettings(subAutoLoad = false)
        val bridgeA = FakeMpvNativeBridge()

        GyroPlayerEngine(
            context = testContext,
            bridge = bridgeA,
        ).apply {
            configure(userOptions = runBlocking { mpvRepoA.getParsedOptions() }, settings = settingsA)
            warmUp()
        }

        assertEquals("all", bridgeA.options["sub-auto"])

        // Test case B: mpv.conf does not specify sub-auto -> stays "no" because Gyro owns companion loading
        val dirB = tempFolder.newFolder("dirB")
        File(dirB, "mpv.conf").writeText("# default sub-auto\n")
        val ctxB = object : ContextWrapper(null) { override fun getFilesDir() = dirB }
        val mpvRepoB = DefaultMpvConfigRepository(context = ctxB, ioDispatcher = Dispatchers.IO)
        val settingsB = UserSettings(subAutoLoad = true)
        val bridgeB = FakeMpvNativeBridge()

        GyroPlayerEngine(
            context = testContext,
            bridge = bridgeB,
        ).apply {
            configure(userOptions = runBlocking { mpvRepoB.getParsedOptions() }, settings = settingsB)
            warmUp()
        }

        assertEquals("no", bridgeB.options["sub-auto"])
    }

    @Test
    fun testPriority_volumeMaxAndAo_alwaysEnforcedOverMpvConf() {
        val confFile = File(filesDir, "mpv.conf").apply {
            writeText(
                """
                volume-max=100.0
                ao=pulse
                """.trimIndent()
            )
        }
        val mpvRepo = DefaultMpvConfigRepository(context = testContext, ioDispatcher = Dispatchers.IO)

        val engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge
        )
        engine.configure(userOptions = runBlocking { mpvRepo.getParsedOptions() })
        engine.warmUp()

        // Engine requires 200.0 headroom for overdrive and aaudio,audiotrack,opensles for Android
        assertEquals("200.0", fakeBridge.options["volume-max"])
        assertEquals("aaudio,audiotrack,opensles", fakeBridge.options["ao"])
    }

    @Test
    fun testPriority_runtimeControls_overridePreInitOptions() {
        val confFile = File(filesDir, "mpv.conf").apply {
            writeText(
                """
                deband=no
                brightness=50
                contrast=50
                saturation=50
                speed=0.5
                """.trimIndent()
            )
        }
        val mpvRepo = DefaultMpvConfigRepository(context = testContext, ioDispatcher = Dispatchers.IO)

        val engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge
        )
        engine.configure(userOptions = runBlocking { mpvRepo.getParsedOptions() })
        engine.warmUp()

        // Check pre-init options registered
        assertEquals("no", fakeBridge.options["deband"])
        assertEquals("50", fakeBridge.options["brightness"])
        assertEquals("0.5", fakeBridge.options["speed"])

        // Runtime mutations via GUI controls
        engine.video.setDeband(true)
        assertEquals(true, fakeBridge.properties["deband"])

        engine.video.setBrightness(20)
        engine.video.setContrast(10)
        engine.video.setSaturation(-10)
        assertEquals(20L, fakeBridge.properties["brightness"])
        assertEquals(10L, fakeBridge.properties["contrast"])
        assertEquals(-10L, fakeBridge.properties["saturation"])

        // Reset restores mpv.conf baseline (50) instead of clobbering it with 0.
        engine.video.resetColors()
        assertEquals(50L, fakeBridge.properties["brightness"])
        assertEquals(50L, fakeBridge.properties["contrast"])
        assertEquals(50L, fakeBridge.properties["saturation"])

        assertEquals(0.5f, engine.state.value.speedBaseline, 0.001f)
        assertEquals(0.5f, engine.speed.value, 0.001f)

        engine.setSpeed(1.25f)
        assertEquals(1.25, fakeBridge.properties["speed"] as Double, 0.001)
        // Simulate mpv's observed speed property echo before stop() checks the current speed.
        fakeBridge.emitPropertyDouble("speed", 1.25)

        // stop() restores mpv.conf speed baseline (0.5f) instead of hardcoded 1.0f.
        engine.stop()
        assertEquals(0.5, fakeBridge.properties["speed"] as Double, 0.001)
        assertEquals(0.5f, engine.speed.value, 0.001f)

        engine.audio.setSoftwareVolume(150.0)
        assertEquals(150.0, fakeBridge.properties["volume"] as Double, 0.001)
        assertTrue((fakeBridge.properties["af"] as String).contains("alimiter"))
    }

    // =========================================================================
    // 4. Rapid Lifecycle Transitions & Surface Attachment/Detachment
    // =========================================================================

    @Test
    fun testLifecycle_reinitializeAfterRelease() {
        val engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)

        // 1st cycle
        engine.warmUp()
        assertEquals(1, fakeBridge.createCount)
        assertEquals(1, fakeBridge.initCount)

        engine.release()
        assertEquals(1, fakeBridge.destroyCount)
        assertEquals(0, fakeBridge.eventSubscriberCount)
        assertEquals(PlaybackState.IDLE, engine.playbackState.value)

        // 2nd cycle (re-initialization after release)
        engine.warmUp()
        assertEquals(2, fakeBridge.createCount)
        assertEquals(2, fakeBridge.initCount)
        assertTrue(fakeBridge.eventSubscriberCount > 0)
    }

    private fun createTestSurface(): Surface {
        val texture = android.graphics.SurfaceTexture(0)
        return Surface(texture)
    }

    @Test
    fun testLifecycle_multipleSurfaceAttachmentsAndDetachments() {
        val engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)
        engine.warmUp()

        // Rapid attach / detach sequence
        for (i in 1..20) {
            val surface = createTestSurface()
            engine.attachSurface(surface)
            assertEquals(i, fakeBridge.attachSurfaceCount)

            engine.detachSurface()
            assertEquals(i, fakeBridge.detachSurfaceCount)
        }
    }

    @Test
    fun testLifecycle_loadQueuedUntilSurfaceAttached() {
        val engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)

        // 1. Load video while surface is NOT attached
        engine.load("video1.mp4", 1000L)
        assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)
        // Command should not have been dispatched to bridge yet
        assertFalse(fakeBridge.hasCommand("loadfile", "video1.mp4"))

        // 2. Load another video while surface still not attached (replaces pending load)
        engine.load("video2.mp4", 2000L)
        assertFalse(fakeBridge.hasCommand("loadfile", "video2.mp4"))

        // 3. Attach surface -> triggers pending load for video2 only
        val surface = createTestSurface()
        engine.attachSurface(surface)

        assertTrue(fakeBridge.hasCommand("loadfile", "video2.mp4", "replace"))
        assertFalse(fakeBridge.hasCommand("loadfile", "video1.mp4", "replace"))
    }

    @Test
    fun testLifecycle_softwareVolumeAutoResetOnTrackChangeAndEndFile() {
        val engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)
        engine.warmUp()

        // Set overdrive volume
        engine.audio.setSoftwareVolume(180.0)
        assertEquals(180.0, engine.audio.softwareVolume.value, 0.001)
        assertTrue((fakeBridge.properties["af"] as String).contains("alimiter"))

        // Simulate video load -> auto reset
        engine.load("next_video.mp4")
        assertEquals(100.0, engine.audio.softwareVolume.value, 0.001)
        assertEquals(100.0, fakeBridge.properties["volume"] as Double, 0.001)
        assertFalse((fakeBridge.properties["af"] as String).contains("alimiter"))

        // Set overdrive volume again
        engine.audio.setSoftwareVolume(160.0)
        assertEquals(160.0, engine.audio.softwareVolume.value, 0.001)

        // Simulate END_FILE event -> auto reset
        fakeBridge.emitEndFile()
        assertEquals(100.0, engine.audio.softwareVolume.value, 0.001)
        assertEquals(100.0, fakeBridge.properties["volume"] as Double, 0.001)
        assertFalse((fakeBridge.properties["af"] as String).contains("alimiter"))
    }
}
