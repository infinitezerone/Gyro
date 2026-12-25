package dev.gyro.core.data.repository

import dev.gyro.core.testing.fakes.FakeContext
import dev.gyro.core.model.MpvConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class MpvConfigRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun testCreationCreatesDefaultTemplateWhenFileMissing() = runTest(testDispatcher) {
        val configFile = File(tempFolder.root, "mpv.conf")
        assertTrue("Precondition: file must not exist", !configFile.exists())

        val repository = DefaultMpvConfigRepository(FakeContext(tempFolder.root), testDispatcher)

        val loaded = repository.loadConfig()
        assertTrue("File should be created on disk", configFile.exists())
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, loaded)
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, configFile.readText(Charsets.UTF_8))

        val options = repository.getParsedOptions()
        assertTrue(options.isEmpty())
    }

    @Test
    fun testLoadsExistingCustomConfigWithoutOverwriting() = runTest(testDispatcher) {
        val configFile = File(tempFolder.root, "mpv.conf")
        val customText = "hwdec=mediacodec\ndeband\nspeed=1.5\n"
        configFile.writeText(customText, Charsets.UTF_8)

        val repository = DefaultMpvConfigRepository(FakeContext(tempFolder.root), testDispatcher)

        assertEquals(customText, repository.loadConfig())
        val options = repository.getParsedOptions()
        assertEquals("mediacodec", options["hwdec"])
        assertEquals("yes", options["deband"])
        assertEquals("1.5", options["speed"])
    }

    @Test
    fun testUpgradesUntouchedLegacyDefaultTemplateToIncludeBlankLine() = runTest(testDispatcher) {
        val configFile = File(tempFolder.root, "mpv.conf")
        val repository = DefaultMpvConfigRepository(FakeContext(tempFolder.root), testDispatcher)

        val elevenLineTemplate = MpvConfig.DEFAULT_TEMPLATE.trimEnd()
        configFile.writeText(elevenLineTemplate, Charsets.UTF_8)
        val loadedFromEleven = repository.loadConfig()
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, loadedFromEleven)
        assertTrue(loadedFromEleven.endsWith("\n") && !loadedFromEleven.endsWith("\n\n"))
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, configFile.readText(Charsets.UTF_8))

        val thirteenLineTemplate = MpvConfig.DEFAULT_TEMPLATE + "\n"
        configFile.writeText(thirteenLineTemplate, Charsets.UTF_8)
        val loadedFromThirteen = repository.loadConfig()
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, loadedFromThirteen)
        assertTrue(loadedFromThirteen.endsWith("\n") && !loadedFromThirteen.endsWith("\n\n"))
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, configFile.readText(Charsets.UTF_8))
    }

    @Test
    fun testSaveConfigUpdatesDisk() = runTest(testDispatcher) {
        val configFile = File(tempFolder.root, "mpv.conf")
        val tmpFile = File(tempFolder.root, "mpv.conf.tmp")
        val repository = DefaultMpvConfigRepository(FakeContext(tempFolder.root), testDispatcher)

        val newContent = "scale=ewa_lanczos\nblend-subtitles=yes\n"
        repository.saveConfig(newContent)

        assertEquals(newContent, repository.loadConfig())
        assertEquals(newContent, configFile.readText(Charsets.UTF_8))
        assertFalse("Atomic move must not leave sibling temp file behind", tmpFile.exists())

        val options = repository.getParsedOptions()
        assertEquals("ewa_lanczos", options["scale"])
        assertEquals("yes", options["blend-subtitles"])
    }

    @Test
    fun testResetToDefaultOverwritesDiskWithTemplate() = runTest(testDispatcher) {
        val configFile = File(tempFolder.root, "mpv.conf")
        val repository = DefaultMpvConfigRepository(FakeContext(tempFolder.root), testDispatcher)

        repository.saveConfig("arbitrary-option=123")
        assertEquals("arbitrary-option=123", repository.loadConfig())

        val resetResult = repository.resetToDefault()

        assertEquals(MpvConfig.DEFAULT_TEMPLATE, resetResult)
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, repository.loadConfig())
        assertEquals(MpvConfig.DEFAULT_TEMPLATE, configFile.readText(Charsets.UTF_8))
        assertTrue(repository.getParsedOptions().isEmpty())
    }

    @Test
    fun testParsedOptionsEmitsInitiallyAndOnSaveAndReset() = runTest(testDispatcher) {
        val repository = DefaultMpvConfigRepository(FakeContext(tempFolder.root), testDispatcher)
        val emissions = mutableListOf<Map<String, String>>()

        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.parsedOptions.collect { emissions.add(it) }
        }
        try {
            advanceUntilIdle()

            assertEquals(1, emissions.size)
            assertEquals(MpvConfig.parse(MpvConfig.DEFAULT_TEMPLATE), emissions[0])

            repository.saveConfig("speed=1.75\ndeband=yes\n")
            advanceUntilIdle()

            assertEquals(2, emissions.size)
            assertEquals(mapOf("speed" to "1.75", "deband" to "yes"), emissions[1])

            // Comment-only change with identical parsed options is deduplicated via distinctUntilChanged
            repository.saveConfig("# comment\nspeed=1.75\ndeband=yes\n")
            advanceUntilIdle()

            assertEquals(2, emissions.size)

            repository.resetToDefault()
            advanceUntilIdle()

            assertEquals(3, emissions.size)
            assertEquals(MpvConfig.parse(MpvConfig.DEFAULT_TEMPLATE), emissions[2])
        } finally {
            job.cancel()
        }
    }
}
