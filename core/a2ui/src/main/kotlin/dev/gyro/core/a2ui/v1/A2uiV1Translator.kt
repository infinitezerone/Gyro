package dev.gyro.core.a2ui.v1

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Rewrites A2UI protocol v1.0 agent messages into the v0.9.1 wire format that
 * `androidx.a2ui:1.0.0-alpha03` accepts.
 *
 * The renderer hard-codes `SUPPORTED_VERSIONS = ["v0.9", "v0.9.1"]`, so a v1.0 payload is
 * rejected before it ever reaches a surface model (issuetracker b/547900174). Translating
 * on the way in keeps one renderer while letting an agent speak v1.0.
 *
 * What this cannot paper over, reported through [Translation.unsupported]:
 * - `callRendererFunction` / `agentFunctionResponse` have no v0.9.1 counterpart.
 * - `@index` has no v0.9.1 template binding.
 * - v1.0 checks return a `validationResult`; v0.9.1 checks expect a boolean.
 */
class A2uiV1Translator(private val defaultCatalogId: String) {

    fun translate(message: String): Translation {
        val root = runCatching { Json.parseToJsonElement(message) }.getOrNull() as? JsonObject
            ?: return Translation(emptyList(), listOf("payload is not a JSON object"))

        if (root.string("version") != V1) {
            // Already legacy (or unversioned): the renderer can take it as-is.
            return Translation(listOf(message), emptyList())
        }

        val types = root.keys - "version"
        val type = types.singleOrNull()
            ?: return Translation(
                emptyList(),
                listOf("v1.0 envelope must carry exactly one message, found ${types.size}"),
            )
        val payload = root[type] as? JsonObject
            ?: return Translation(emptyList(), listOf("'$type' is not a JSON object"))

        val warnings = mutableListOf<String>()
        return when (type) {
            "createSurface" -> createSurface(payload, warnings)
            "updateComponents" -> updateComponents(payload, warnings)
            "updateDataModel" -> Translation(listOf(updateDataModel(payload).toString()), warnings)
            "deleteSurface" -> Translation(listOf(envelope(type, payload).toString()), warnings)
            else -> Translation(
                emptyList(),
                listOf("v1.0 message '$type' has no v0.9.1 equivalent"),
            )
        }
    }

    /**
     * v1.0 may inline the whole surface in one message. v0.9.1 forbids that
     * (`createSurface` is `additionalProperties: false`), so the tree is split into a
     * `createSurface` followed by `updateComponents` / `updateDataModel`.
     */
    private fun createSurface(payload: JsonObject, warnings: MutableList<String>): Translation {
        val surfaceId = payload.string("surfaceId")
            ?: return Translation(emptyList(), listOf("createSurface is missing surfaceId"))

        // v1.0 made catalogId optional; v0.9.1 requires it.
        val catalogId = payload.string("catalogId") ?: defaultCatalogId

        val head = buildJsonObject {
            put("version", LEGACY)
            putJsonObject("createSurface") {
                put("surfaceId", surfaceId)
                put("catalogId", catalogId)
                payload["sendDataModel"]?.let { put("sendDataModel", it) }
            }
        }

        val messages = mutableListOf(head.toString())
        (payload["components"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { components ->
            messages += componentsEnvelope(surfaceId, components, warnings).toString()
        }
        (payload["dataModel"] as? JsonObject)?.let { model ->
            messages += envelope(
                "updateDataModel",
                buildJsonObject {
                    put("surfaceId", surfaceId)
                    put("value", model)
                },
            ).toString()
        }
        return Translation(messages, warnings)
    }

    private fun updateComponents(payload: JsonObject, warnings: MutableList<String>): Translation {
        val surfaceId = payload.string("surfaceId")
            ?: return Translation(emptyList(), listOf("updateComponents is missing surfaceId"))
        val components = payload["components"] as? JsonArray
            ?: return Translation(emptyList(), listOf("updateComponents is missing components"))
        return Translation(listOf(componentsEnvelope(surfaceId, components, warnings).toString()), warnings)
    }

    private fun componentsEnvelope(
        surfaceId: String,
        components: JsonArray,
        warnings: MutableList<String>,
    ): JsonObject = envelope(
        "updateComponents",
        buildJsonObject {
            put("surfaceId", surfaceId)
            put("components", JsonArray(components.map { component(it, warnings) }))
        },
    )

    private fun updateDataModel(payload: JsonObject): JsonObject = envelope(
        "updateDataModel",
        buildJsonObject {
            payload.string("surfaceId")?.let { put("surfaceId", it) }
            payload.string("path")?.let { put("path", it) }
            // v1.0 expresses deletion as `"value": null`; v0.9.1 as an omitted value.
            val value = payload["value"]
            if (value != null && value !is JsonNull) put("value", value)
        },
    )

    private fun envelope(type: String, payload: JsonObject): JsonObject = buildJsonObject {
        put("version", LEGACY)
        put(type, payload)
    }

    private fun component(raw: JsonElement, warnings: MutableList<String>): JsonElement {
        val source = raw as? JsonObject ?: return raw
        return buildJsonObject {
            source.forEach { (key, value) ->
                when (key) {
                    // v1.0 checks may omit `message`; v0.9.1 requires it.
                    "@checks" -> put("checks", checks(value, warnings))
                    else -> legacyKey(key, warnings)?.let { put(it, value.rewrite(warnings)) }
                }
            }
        }
    }

    /** v1.0 checks may omit `message`; v0.9.1 requires it. */
    private fun checks(raw: JsonElement, warnings: MutableList<String>): JsonElement {
        val rules = raw as? JsonArray ?: return raw.rewrite(warnings)
        return JsonArray(
            rules.map { rule ->
                val source = rule as? JsonObject ?: return@map rule.rewrite(warnings)
                buildJsonObject {
                    source.forEach { (key, value) ->
                        legacyKey(key, warnings)?.let { put(it, value.rewrite(warnings)) }
                    }
                    if (!source.containsKey("message")) put("message", "")
                }
            },
        )
    }

    private fun JsonElement.rewrite(warnings: MutableList<String>): JsonElement = when (this) {
        is JsonObject -> binding(warnings) ?: rewrittenObject(warnings)
        is JsonArray -> JsonArray(map { it.rewrite(warnings) })
        else -> this
    }

    private fun JsonObject.rewrittenObject(warnings: MutableList<String>): JsonObject {
        val result = LinkedHashMap<String, JsonElement>(size)
        for ((key, value) in this) {
            legacyKey(key, warnings)?.let { result[it] = value.rewrite(warnings) }
        }
        return JsonObject(result)
    }

    /** `{"@path": "/x"}` -> `{"path": "/x"}`, `{"@call": ...}` -> `{"call": ...}`. */
    private fun JsonObject.binding(warnings: MutableList<String>): JsonElement? = when {
        keys == setOf(PATH_V1) -> buildJsonObject { put("path", getValue(PATH_V1)) }
        CALL_V1 in keys -> buildJsonObject {
            forEach { (key, value) ->
                if (key == CALL_V1) put("call", value) else legacyKey(key, warnings)?.let { put(it, value.rewrite(warnings)) }
            }
        }
        else -> null
    }

    /**
     * v0.9.1 spelling of a v1.0 object key, or null when v0.9.1 has no slot for it.
     *
     * A single leading `@` marks a v1.0 mixin, so it must be renamed (or dropped) even when it
     * shares an object with ordinary keys: a ChildList template is `{"componentId": ...,
     * "@path": ...}`, and leaving `@path` in place makes the whole message match no schema.
     * A literal `@` is escaped by doubling it, so `@@x` becomes `@x`.
     */
    private fun legacyKey(key: String, warnings: MutableList<String>): String? = when {
        key.startsWith(ESCAPE) -> key.substring(1)
        key == PATH_V1 -> "path"
        key == CALL_V1 -> "call"
        key == ACCESSIBILITY_V1 -> "accessibility"
        key == CHECKS_V1 -> "checks"
        key == "@catalogId" || key == "@metadata" -> null
        key == INDEX_V1 -> {
            warnings += "@index has no v0.9.1 template binding and was dropped"
            null
        }
        else -> key
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    data class Translation(
        /** v0.9.1 messages, in the order they must be fed to the renderer. */
        val messages: List<String>,
        /** Protocol features with no v0.9.1 equivalent; never silently swallowed. */
        val unsupported: List<String>,
    )

    private companion object {
        const val V1 = "1.0"
        const val LEGACY = "v0.9.1"
        const val PATH_V1 = "@path"
        const val CALL_V1 = "@call"
        const val ACCESSIBILITY_V1 = "@accessibility"
        const val CHECKS_V1 = "@checks"
        const val INDEX_V1 = "@index"
        const val ESCAPE = "@@"
    }
}
