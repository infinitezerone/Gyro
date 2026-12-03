package dev.gyro.buildlogic

import java.io.File

/**
 * Verifies 1:1 parity across the Kotlin/Rust JNI boundary:
 * 1. Every `external fun` in `GyroNative.kt` matches a `jni::NativeMethod` entry in `jni.rs`
 *    (both method name and JNI descriptor).
 * 2. Every `env.get_static_method_id` callback lookup in `events.rs` matches a `@JvmStatic fun`
 *    on `GyroNative`.
 */
internal object JniContractCheck {

    private val kotlinTypeToJni = mapOf(
        "Unit" to "V",
        "Boolean" to "Z",
        "Byte" to "B",
        "Short" to "S",
        "Char" to "C",
        "Int" to "I",
        "Long" to "J",
        "Float" to "F",
        "Double" to "D",
        "String" to "Ljava/lang/String;",
        "FloatArray" to "[F",
        "IntArray" to "[I",
        "ByteArray" to "[B",
        "Array<out String>" to "[Ljava/lang/String;",
        "Array<String>" to "[Ljava/lang/String;",
        "Context" to "Landroid/content/Context;",
        "Surface" to "Landroid/view/Surface;",
        "Bitmap" to "Landroid/graphics/Bitmap;",
    )

    private val externalFunRegex = Regex(
        """external\s+fun\s+([A-Za-z0-9_]+)\s*\(([^)]*)\)(?:\s*:\s*([^\s={]+))?"""
    )
    private val jvmStaticFunRegex = Regex(
        """@JvmStatic[\s\S]{0,80}?fun\s+([A-Za-z0-9_]+)\s*\(([^)]*)\)(?:\s*:\s*([^\s={]+))?"""
    )
    private val rustNativeMethodRegex = Regex(
        """NativeMethod\s*\{\s*name:\s*"([^"]+)"\.into\(\),\s*sig:\s*"([^"]+)"\.into\(\)"""
    )
    private val rustCallbackRegex = Regex(
        """get_static_method_id\(\s*&class,\s*"([^"]+)",\s*"([^"]+)"\s*\)"""
    )

    fun verify(rootDir: File) {
        val gyroNativeFile = File(rootDir, "core/engine/src/main/kotlin/dev/gyro/engine/GyroNative.kt")
        val rustJniFile = File(rootDir, "crates/gyro-engine/src/jni.rs")
        val rustEventsFile = File(rootDir, "crates/gyro-engine/src/events.rs")

        require(gyroNativeFile.isFile) { "Missing ${gyroNativeFile.path}" }
        require(rustJniFile.isFile) { "Missing ${rustJniFile.path}" }
        require(rustEventsFile.isFile) { "Missing ${rustEventsFile.path}" }

        val kotlinSource = gyroNativeFile.readText()
        val rustJniSource = rustJniFile.readText()
        val rustEventsSource = rustEventsFile.readText()

        val violations = mutableListOf<String>()

        val kotlinExternals = parseKotlinMethods(kotlinSource, externalFunRegex, violations, "external fun")
        val rustNatives = rustNativeMethodRegex.findAll(rustJniSource)
            .associate { it.groupValues[1] to it.groupValues[2] }

        kotlinExternals.forEach { (name, sig) ->
            val rustSig = rustNatives[name]
            when {
                rustSig == null -> violations += "GyroNative.kt external fun '$name' ($sig) is missing from crates/gyro-engine/src/jni.rs"
                rustSig != sig -> violations += "JNI signature mismatch for '$name': Kotlin=$sig vs Rust=$rustSig"
            }
        }
        rustNatives.forEach { (name, sig) ->
            if (name !in kotlinExternals) {
                violations += "crates/gyro-engine/src/jni.rs registers '$name' ($sig) which does not exist in GyroNative.kt"
            }
        }

        val kotlinCallbacks = parseKotlinMethods(kotlinSource, jvmStaticFunRegex, violations, "@JvmStatic fun")
        rustCallbackRegex.findAll(rustEventsSource).forEach { match ->
            val name = match.groupValues[1]
            val sig = match.groupValues[2]
            val ktSig = kotlinCallbacks[name]
            when {
                ktSig == null -> violations += "events.rs looks up callback '$name' ($sig) missing @JvmStatic fun in GyroNative.kt"
                ktSig != sig -> violations += "JNI callback signature mismatch for '$name': Rust=$sig vs Kotlin=$ktSig"
            }
        }

        if (violations.isNotEmpty()) {
            throw IllegalStateException(
                buildString {
                    appendLine("JNI contract violated (${violations.size}):")
                    violations.forEach { appendLine("  $it") }
                }
            )
        }
    }

    private fun parseKotlinMethods(
        source: String,
        pattern: Regex,
        violations: MutableList<String>,
        kind: String,
    ): Map<String, String> {
        val out = linkedMapOf<String, String>()
        pattern.findAll(source).forEach { match ->
            val name = match.groupValues[1]
            val paramsRaw = match.groupValues[2].trim()
            val retRaw = match.groupValues[3].ifBlank { "Unit" }
            val sig = buildJniSignature(name, paramsRaw, retRaw, violations, kind) ?: return@forEach
            out[name] = sig
        }
        return out
    }

    private fun buildJniSignature(
        name: String,
        paramsRaw: String,
        retRaw: String,
        violations: MutableList<String>,
        kind: String,
    ): String? {
        val paramSigs = if (paramsRaw.isEmpty()) {
            emptyList()
        } else {
            paramsRaw.split(",").mapNotNull { param ->
                val typePart = param.substringAfter(":").substringBefore("=").trim()
                toJniType(typePart) ?: run {
                    violations += "Unsupported parameter type '$typePart' in $kind '$name'"
                    null
                }
            }
        }
        val retSig = toJniType(retRaw) ?: run {
            violations += "Unsupported return type '$retRaw' in $kind '$name'"
            return null
        }
        return "(${paramSigs.joinToString("")})$retSig"
    }

    private fun toJniType(kotlinType: String): String? {
        val nonNull = kotlinType.removeSuffix("?").trim()
        return kotlinTypeToJni[nonNull]
    }
}
