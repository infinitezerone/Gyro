package dev.gyro.core.network.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiSubtitleClientsTest {

    @Test
    fun resolveOpenAiEndpoint_handlesBareHostV1AndSubpaths() {
        assertEquals(
            "https://api.openai.com/v1/audio/transcriptions",
            resolveOpenAiEndpoint("https://api.openai.com", "audio/transcriptions").toString(),
        )
        assertEquals(
            "https://api.openai.com/v1/audio/transcriptions",
            resolveOpenAiEndpoint("https://api.openai.com/v1/", "audio/transcriptions").toString(),
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            resolveOpenAiEndpoint("  https://api.groq.com/openai/v1  ", "chat/completions").toString(),
        )
    }

    @Test
    fun transcriptionClient_postsMultipartWavAndOffsetsVerboseJsonTimestamps() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "text": "Hello world. Second line.",
                      "segments": [
                        {"start": 0.25, "end": 1.80, "text": " Hello world. "},
                        {"start": 2.00, "end": 3.50, "text": "Second line."}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            server.start()

            val client = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
            val segment = AudioPcmSegment(
                startMs = 10_000L,
                endMs = 15_000L,
                pcm16 = byteArrayOf(0x10, 0x20, 0x30, 0x40),
            )

            val cues = client.transcribe(
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-test-key",
                model = "whisper-1",
                segment = segment,
                sourceLanguage = "ja",
            )

            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("/v1/audio/transcriptions", recorded.path)
            assertEquals("Bearer sk-test-key", recorded.getHeader("Authorization"))
            val body = recorded.body.readUtf8()
            assertTrue(body.contains("name=\"model\""))
            assertTrue(body.contains("whisper-1"))
            assertTrue(body.contains("name=\"response_format\""))
            assertTrue(body.contains("verbose_json"))
            assertTrue(body.contains("name=\"language\""))
            assertTrue(body.contains("ja"))
            assertTrue(body.contains("filename=\"audio.wav\""))
            assertTrue(body.contains("RIFF"))

            assertEquals(2, cues.size)
            assertEquals(LiveSubtitleCue(10_250L, 11_800L, "Hello world."), cues[0])
            assertEquals(LiveSubtitleCue(12_000L, 13_500L, "Second line."), cues[1])
        }
    }

    @Test
    fun transcriptionClient_omitsLanguageForAutoAndFallsBackToTopLevelText() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"Fallback cue"}"""))
            server.start()

            val client = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
            val segment = AudioPcmSegment(5_000L, 7_000L, pcm16 = byteArrayOf(1, 2))
            val cues = client.transcribe(
                baseUrl = server.url("/").toString(),
                apiKey = "sk-key",
                model = "whisper-1",
                segment = segment,
                sourceLanguage = "auto",
            )

            val recorded = server.takeRequest()
            assertEquals("/v1/audio/transcriptions", recorded.path)
            val body = recorded.body.readUtf8()
            assertFalse(body.contains("name=\"language\""))
            assertEquals(listOf(LiveSubtitleCue(5_000L, 7_000L, "Fallback cue")), cues)
        }
    }

    @Test(expected = IOException::class)
    fun transcriptionClient_throwsIoExceptionOnHttpFailure() {
        runBlocking {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(429).setBody("rate limit"))
                server.start()

                val client = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
                client.transcribe(
                    baseUrl = server.url("/v1").toString(),
                    apiKey = "sk-key",
                    model = "whisper-1",
                    segment = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2)),
                    sourceLanguage = "auto",
                )
            }
        }
    }

    @Test
    fun translationClient_sendsContextHistoryAndParsesMarkdownFencedJson() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "content": "```json\n{\"translations\":[\"你好，世界\",\"再见\"]}\n```"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            server.start()

            val client = OpenAiTranslationClient(OkHttpClient(), Dispatchers.IO)
            val context = listOf(
                LiveSubtitleCue(1_000L, 2_000L, "Previous line", "上一句"),
            )
            val cues = listOf(
                LiveSubtitleCue(3_000L, 4_000L, "Hello world"),
                LiveSubtitleCue(4_000L, 5_000L, "Goodbye"),
            )

            val translated = client.translate(
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-tr",
                model = "gpt-4o-mini",
                cues = cues,
                contextHistory = context,
                targetLanguage = "zh-CN",
            )

            val recorded = server.takeRequest()
            assertEquals("/v1/chat/completions", recorded.path)
            assertEquals("Bearer sk-tr", recorded.getHeader("Authorization"))
            val body = recorded.body.readUtf8()
            assertTrue(body.contains("Previous line"))
            assertTrue(body.contains("上一句"))
            assertTrue(body.contains("Hello world"))
            assertTrue(body.contains("zh-CN"))

            assertEquals("你好，世界", translated[0].translatedText)
            assertEquals("再见", translated[1].translatedText)
        }
    }

    @Test
    fun translationClient_mapsIdKeyedObjectOutOfOrderAndDegradesMissingLine() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "content": "{\"translations\":{\"3\":\"第三句\",\"1\":\"第一句\"}}"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            server.start()

            val client = OpenAiTranslationClient(OkHttpClient(), Dispatchers.IO)
            val cues = listOf(
                LiveSubtitleCue(1_000L, 2_000L, "Line one"),
                LiveSubtitleCue(2_000L, 3_000L, "Line two"),
                LiveSubtitleCue(3_000L, 4_000L, "Line three"),
            )

            val translated = client.translate(
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-tr",
                model = "gpt-4o-mini",
                cues = cues,
                contextHistory = emptyList(),
                targetLanguage = "zh-CN",
            )

            val requestBody = server.takeRequest().body.readUtf8()
            assertTrue(requestBody.contains("\\\"id\\\":1"))
            assertTrue(requestBody.contains("\\\"id\\\":2"))
            assertTrue(requestBody.contains("\\\"id\\\":3"))
            assertEquals("第一句", translated[0].translatedText)
            assertEquals(null, translated[1].translatedText)
            assertEquals("第三句", translated[2].translatedText)
        }
    }

    @Test
    fun translationClient_discardsMismatchedLegacyArrayAndRetriesWithoutResponseFormatOn400() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"{\"translations\":[\"Only one\"]}"}}]}""",
                ),
            )
            server.start()

            val client = OpenAiTranslationClient(OkHttpClient(), Dispatchers.IO)
            val cues = listOf(
                LiveSubtitleCue(1_000L, 2_000L, "First"),
                LiveSubtitleCue(2_000L, 3_000L, "Second"),
            )
            val mismatched = client.translate(
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-tr",
                model = "gpt-4o-mini",
                cues = cues,
                contextHistory = emptyList(),
                targetLanguage = "zh-CN",
            )
            assertEquals(null, mismatched[0].translatedText)
            assertEquals(null, mismatched[1].translatedText)
        }

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("response_format json_object unsupported"))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"1. 你好\n2. 再见"}}]}""",
                ),
            )
            server.start()

            val client = OpenAiTranslationClient(OkHttpClient(), Dispatchers.IO)
            val cues = listOf(
                LiveSubtitleCue(1_000L, 2_000L, "Hello"),
                LiveSubtitleCue(2_000L, 3_000L, "Bye"),
            )
            val translated = client.translate(
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-tr",
                model = "local-llm",
                cues = cues,
                contextHistory = emptyList(),
                targetLanguage = "zh-CN",
            )
            assertEquals(2, server.requestCount)
            assertTrue(server.takeRequest().body.readUtf8().contains("response_format"))
            assertFalse(server.takeRequest().body.readUtf8().contains("response_format"))
            assertEquals("你好", translated[0].translatedText)
            assertEquals("再见", translated[1].translatedText)
        }
    }

    @Test
    fun transcriptionClient_testConnection_returnsModelCountOrFailure() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"whisper-1"},{"id":"gpt-4o-mini"}]}"""),
            )
            server.enqueue(MockResponse().setResponseCode(401).setBody("invalid api key"))
            server.start()

            val client = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
            val okResult = client.testConnection(server.url("/v1").toString(), "sk-valid")
            assertTrue(okResult.isSuccess)
            assertEquals(2, okResult.getOrNull())

            val recorded = server.takeRequest()
            assertEquals("GET", recorded.method)
            assertEquals("/v1/models", recorded.path)
            assertEquals("Bearer sk-valid", recorded.getHeader("Authorization"))

            val failResult = client.testConnection(server.url("/v1").toString(), "sk-bad")
            assertTrue(failResult.isFailure)
        }
    }

    @Test
    fun translationClient_testConnection_sendsMinimalChatRequestAndReportsParseFailures() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"{\"translations\":{\"1\":\"你好\"}}"}}]}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"not-a-translation"}}]}""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(401).setBody("invalid api key"))
            server.start()

            val client = OpenAiTranslationClient(OkHttpClient(), Dispatchers.IO)
            val ok = client.testConnection(server.url("/v1").toString(), "sk-ok", "gpt-4o-mini")
            assertTrue(ok.isSuccess)
            assertEquals(1, ok.getOrNull())
            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("/v1/chat/completions", recorded.path)
            val body = recorded.body.readUtf8()
            assertTrue(body.contains("\"model\":\"gpt-4o-mini\""))
            assertTrue(body.contains("lines"))
            assertTrue(body.contains("target_language"))

            val unparseable = client.testConnection(server.url("/v1").toString(), "sk-ok", "gpt-4o-mini")
            assertTrue(unparseable.isFailure)

            val bad = client.testConnection(server.url("/v1").toString(), "sk-bad", "gpt-4o-mini")
            assertTrue(bad.isFailure)
        }
    }

    @Test
    fun retryPolicy_retries429And503AndFailsImmediatelyOn401() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(429)
                    .setHeader("Retry-After", "0")
                    .setBody("rate limit"),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(503)
                    .setBody("temporarily unavailable"),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"text":"Recovered line"}"""),
            )
            server.start()

            val client = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
            val cues = client.transcribe(
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-key",
                model = "whisper-1",
                segment = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2)),
                sourceLanguage = "auto",
            )
            assertEquals(3, server.requestCount)
            assertEquals("Recovered line", cues.single().originalText)
        }

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
            server.start()

            val client = OpenAiTranscriptionClient(OkHttpClient(), Dispatchers.IO)
            val failed = runCatching {
                client.transcribe(
                    baseUrl = server.url("/v1").toString(),
                    apiKey = "sk-bad",
                    model = "whisper-1",
                    segment = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2)),
                    sourceLanguage = "auto",
                )
            }
            assertTrue(failed.isFailure)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun sanitizeAsrText_stripsSenseVoiceEmojisTagsAndMusicOnlyLines() {
        assertEquals(
            "あの リーマンショック を て よく わから ない です けど。",
            sanitizeAsrText("🎼、あの リーマンショック を て よく わから ない です けど。"),
        )
        assertEquals(
            "こんにちは",
            sanitizeAsrText("<|ja|><|BGM|><|NEUTRAL|> こんにちは"),
        )
        assertEquals("", sanitizeAsrText("🎼🎵 [Music] (BGM) 、。"))
    }
}
