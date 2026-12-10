package dev.gyro.core.a2ui.v1

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural contract of the translator. Parsing the result with the real renderer needs
 * `android.util.JsonReader`, so that half lives in the instrumented test
 * (`A2uiV1TranslatorInstrumentedTest`) where a real Android runtime is available.
 */
class A2uiV1TranslatorTest {

    private val defaultCatalog = "https://a2ui.org/specification/v0_9_1/catalogs/basic/catalog.json"
    private val translator = A2uiV1Translator(defaultCatalogId = defaultCatalog)

    private fun JsonObject.message(type: String): JsonObject =
        getValue(type).jsonObject

    @Test
    fun `an inline v1_0 surface is split into createSurface plus updates`() {
        val raw = """
            {"version":"1.0","createSurface":{
              "surfaceId":"s1",
              "components":[
                {"id":"root","component":"Column","children":["t1"]},
                {"id":"t1","component":"Text","text":{"@path":"/greeting"}}
              ],
              "dataModel":{"greeting":"Namaste"}
            }}
        """.trimIndent()

        val translated = translator.translate(raw)

        assertEquals(emptyList<String>(), translated.unsupported)
        assertEquals(3, translated.messages.size)

        val create = Json.parseToJsonElement(translated.messages[0]).jsonObject
        assertEquals("v0.9.1", create.getValue("version").jsonPrimitive.content)
        assertEquals("s1", create.message("createSurface").getValue("surfaceId").jsonPrimitive.content)
        // v1.0 may inline the tree; v0.9.1's createSurface is additionalProperties:false.
        assertFalse(create.message("createSurface").containsKey("components"))

        val components = Json.parseToJsonElement(translated.messages[1]).jsonObject
            .message("updateComponents").getValue("components").jsonArray
        assertEquals(2, components.size)
        assertEquals("Column", components[0].jsonObject.getValue("component").jsonPrimitive.content)

        val model = Json.parseToJsonElement(translated.messages[2]).jsonObject.message("updateDataModel")
        assertEquals("Namaste", model.getValue("value").jsonObject.getValue("greeting").jsonPrimitive.content)
    }

    @Test
    fun `data bindings lose the at prefix`() {
        val raw = """
            {"version":"1.0","updateComponents":{"surfaceId":"s1","components":[
              {"id":"t1","component":"Text","text":{"@path":"/greeting"}}
            ]}}
        """.trimIndent()

        val translated = translator.translate(raw).messages.single()

        assertFalse(translated.contains("@path"))
        assertTrue(translated.contains("\"path\":\"/greeting\""))
    }

    @Test
    fun `a childList template keeps its componentId and loses the at prefix`() {
        // The template object mixes an ordinary key with a mixin. A rename that only handles
        // an object consisting solely of `@path` leaves `@path` in place here, and the whole
        // message then matches no v0.9.1 schema.
        val raw = """
            {"version":"1.0","updateComponents":{"surfaceId":"s1","components":[
              {"id":"root","component":"Column","children":{"componentId":"t","@path":"/items"}}
            ]}}
        """.trimIndent()

        val translated = translator.translate(raw).messages.single()

        assertFalse(translated.contains("@path"))
        assertTrue(translated.contains("\"componentId\":\"t\""))
        assertTrue(translated.contains("\"path\":\"/items\""))
    }

    @Test
    fun `an escaped literal at sign survives as a single at sign`() {
        val raw = """
            {"version":"1.0","updateComponents":{"surfaceId":"s1","components":[
              {"id":"t1","component":"Text","@@weird":"kept"}
            ]}}
        """.trimIndent()

        val translated = translator.translate(raw).messages.single()

        assertTrue(translated.contains("\"@weird\":\"kept\""))
    }

    @Test
    fun `function calls lose the at prefix but keep their args`() {
        val raw = """
            {"version":"1.0","updateComponents":{"surfaceId":"s1","components":[
              {"id":"t1","component":"Text","text":{"@call":"format","args":{"v":{"@path":"/n"}}}}
            ]}}
        """.trimIndent()

        val translated = translator.translate(raw).messages.single()

        assertFalse(translated.contains("@call"))
        assertTrue(translated.contains("\"call\":\"format\""))
        assertTrue(translated.contains("\"path\":\"/n\""))
    }

    @Test
    fun `a null value becomes an omitted value so v0_9_1 deletes the key`() {
        val raw =
            """{"version":"1.0","updateDataModel":{"surfaceId":"s1","path":"/greeting","value":null}}"""

        val translated = translator.translate(raw).messages.single()

        assertTrue(translated.contains("\"path\":\"/greeting\""))
        assertFalse(translated.contains("value"))
    }

    @Test
    fun `a missing catalogId falls back to the registered catalog`() {
        val raw = """{"version":"1.0","createSurface":{"surfaceId":"s1"}}"""

        val translated = translator.translate(raw).messages.single()

        assertTrue(translated.contains(defaultCatalog))
    }

    @Test
    fun `envelope mixins move from the at prefix to bare keys`() {
        val raw = """
            {"version":"1.0","updateComponents":{"surfaceId":"s1","components":[
              {"id":"b1","component":"Button","@accessibility":{"label":"Play"},
               "@metadata":{"x":1},"@catalogId":"c1","child":"t1"}
            ]}}
        """.trimIndent()

        val translated = translator.translate(raw).messages.single()

        assertTrue(translated.contains("\"accessibility\""))
        assertFalse(translated.contains("@accessibility"))
        // No v0.9.1 slot exists for either of these.
        assertFalse(translated.contains("@metadata"))
        assertFalse(translated.contains("@catalogId"))
    }

    @Test
    fun `checks gain the message v0_9_1 requires`() {
        val raw = """
            {"version":"1.0","updateComponents":{"surfaceId":"s1","components":[
              {"id":"f1","component":"TextField","value":{"@path":"/name"},
               "@checks":[{"condition":{"@call":"required"}}]}
            ]}}
        """.trimIndent()

        val translated = translator.translate(raw).messages.single()

        assertTrue(translated.contains("\"checks\""))
        assertTrue(translated.contains("\"message\":\"\""))
    }

    @Test
    fun `messages without a v0_9_1 equivalent are reported, not dropped silently`() {
        val raw = """
            {"version":"1.0","callRendererFunction":{
              "functionCallId":"f1",
              "callFunction":{"@call":"now","catalogId":"c1"}
            }}
        """.trimIndent()

        val translated = translator.translate(raw)

        assertTrue(translated.messages.isEmpty())
        assertEquals(1, translated.unsupported.size)
    }

    @Test
    fun `legacy payloads pass through untouched`() {
        val raw = """{"version":"v0.9.1","deleteSurface":{"surfaceId":"s1"}}"""

        assertEquals(listOf(raw), translator.translate(raw).messages)
    }
}
