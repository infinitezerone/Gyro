package dev.gyro.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.register

/**
 * Fails the build when a module imports or references (via FQN) a package owned by a forbidden layer.
 *
 * The module graph is declared in build files, but transitive `api` exports can expose lower-layer
 * packages. This check scans the stripped main Kotlin sources (ignoring comments and string literals)
 * of every module and enforces both import and inline FQN architectural boundaries at build time.
 *
 * Test sources are deliberately out of scope: tests wire real implementations on purpose.
 */
class ModuleBoundaryPlugin : Plugin<Project> {

    override fun apply(target: Project) = with(target) {
        val rootProjectDir = target.projectDir
        val verify = tasks.register("verifyModuleBoundaries") {
            group = "verification"
            description = "Checks that no module imports or references a symbol from a forbidden layer."

            val sourceRoots = target.subprojects
                .map { it.path to it.file("src/main/kotlin") }
                .filter { it.second.isDirectory }

            inputs.files(sourceRoots.map { (_, dir) -> fileTree(dir) { include("**/*.kt") } })

            doLast {
                val violations = mutableListOf<String>()
                sourceRoots.forEach { (modulePath, dir) ->
                    val boundary = boundaries[modulePath] ?: return@forEach
                    dir.walkTopDown()
                        .filter { it.isFile && it.extension == "kt" }
                        .sortedBy { it.absolutePath }
                        .forEach { file ->
                            val relative = file.relativeTo(rootProjectDir).path
                            val isDiSource = relative.replace('\\', '/').contains("/di/")
                            val stripped = stripCommentsAndStringsPreservingLines(file.readText())
                            stripped.lines().forEachIndexed { index, rawLine ->
                                val line = rawLine.trim()
                                if (line.isEmpty() || line.startsWith("package ")) return@forEachIndexed
                                if (line.startsWith("import ")) {
                                    val imported = line.removePrefix("import ")
                                        .substringBefore(" as ")
                                        .trim()
                                    val reason = boundary.violation(imported, isDiSource)
                                        ?: return@forEachIndexed
                                    violations += "$relative:${index + 1}: $modulePath imports $imported — $reason"
                                } else {
                                    inlineFqnRegex.findAll(rawLine).forEach { match ->
                                        val symbol = match.value
                                        val reason = boundary.violation(symbol, isDiSource)
                                            ?: return@forEach
                                        violations += "$relative:${index + 1}: $modulePath references $symbol — $reason"
                                    }
                                }
                            }
                        }
                }

                if (violations.isNotEmpty()) {
                    throw IllegalStateException(
                        buildString {
                            appendLine("Module boundaries violated (${violations.size}):")
                            violations.forEach { appendLine("  $it") }
                            appendLine()
                            appendLine("Fix the import/reference, or move the type into a layer both modules may see.")
                        }
                    )
                }
            }
        }

        // Feature modules must not define their own color constants: colors come only from :core:designsystem tokens (including the player profile
        // GyroPlayerTokens). Otherwise every player component grows its own HudPillFillDark and the theme splits when it changes.
        // Shares the same 'scan sources + register check' infrastructure with the boundary verification; split it into a separate plugin once rules multiply.
        val verifyUiTokens = tasks.register("verifyUiTokens") {
            group = "verification"
            description = "Checks that feature modules consume design tokens instead of declaring their own palette."

            val paletteDeclaration = Regex(
                """^(?:(?:private|internal|public)\s+)?val\s+[A-Za-z0-9_]+\s*(?::\s*Color)?\s*=\s*Color[.(]""",
                RegexOption.MULTILINE,
            )
            val sourceRoots = target.subprojects
                .filter { it.path.startsWith(":feature:") }
                .map { it.path to it.file("src/main/kotlin") }
                .filter { it.second.isDirectory }

            inputs.files(sourceRoots.map { (_, dir) -> fileTree(dir) { include("**/*.kt") } })

            doLast {
                val violations = mutableListOf<String>()
                sourceRoots.forEach { (modulePath, dir) ->
                    dir.walkTopDown()
                        .filter { it.isFile && it.extension == "kt" && !it.name.endsWith("Preview.kt") }
                        .sortedBy { it.absolutePath }
                        .forEach { file ->
                            val relative = file.relativeTo(rootProjectDir).path
                            // Matched against the whole stripped file so a declaration split across
                            // lines (`val Foo =` then `Color(...)`) is still caught, while comments
                            // and string literals cannot produce false positives.
                            val stripped = stripCommentsAndStringsPreservingLines(file.readText())
                            paletteDeclaration.findAll(stripped).forEach { match ->
                                val lineNumber = stripped.take(match.range.first).count { it == '\n' } + 1
                                violations += "$relative:$lineNumber: $modulePath declares its own color palette — " +
                                    "move it into :core:designsystem (GyroColors / GyroPlayerTokens)."
                            }
                        }
                }

                if (violations.isNotEmpty()) {
                    throw IllegalStateException(
                        buildString {
                            appendLine("UI tokens violated (${violations.size}):")
                            violations.forEach { appendLine("  $it") }
                        }
                    )
                }
            }
        }

        val verifyJniContract = tasks.register("verifyJniContract") {
            group = "verification"
            description = "Checks 1:1 JNI signature parity between GyroNative.kt and Rust jni.rs/events.rs."
            inputs.files(
                target.file("core/engine/src/main/kotlin/dev/gyro/engine/GyroNative.kt"),
                target.file("crates/gyro-engine/src/jni.rs"),
                target.file("crates/gyro-engine/src/events.rs"),
            )
            doLast {
                JniContractCheck.verify(rootProjectDir)
            }
        }

        // Pure-JVM modules (e.g. :core:model) bypass Android Lint NewApi checks, even though their
        // bytecode runs on minSdk = 29. Catch known API 30+/33+ JDK overloads at build time.
        val verifyPureJvmMinSdkApi = tasks.register("verifyPureJvmMinSdkApi") {
            group = "verification"
            description = "Checks that pure-JVM modules avoid JDK APIs unavailable on Android minSdk 29."
            val pureJvmModules = listOf(":core:model")
            val forbiddenPatterns = listOf(
                Regex("""URL(?:Encoder|Decoder)\.(?:encode|decode)\([^;\n]*Charsets\.[A-Za-z0-9_]+\s*\)""") to
                    "URLEncoder/URLDecoder(String, Charset) requires Android API 33 (minSdk is 29); use \"UTF-8\" string overload.",
                Regex("""Files\.(?:readString|writeString|mismatch)\(""") to
                    "Files.readString/writeString/mismatch requires Android API 34+ (minSdk is 29).",
            )
            val sourceRoots = target.subprojects
                .filter { it.path in pureJvmModules }
                .map { it.path to it.file("src/main/kotlin") }
                .filter { it.second.isDirectory }
            inputs.files(sourceRoots.map { (_, dir) -> fileTree(dir) { include("**/*.kt") } })

            doLast {
                val violations = mutableListOf<String>()
                sourceRoots.forEach { (modulePath, dir) ->
                    dir.walkTopDown()
                        .filter { it.isFile && it.extension == "kt" }
                        .sortedBy { it.absolutePath }
                        .forEach { file ->
                            val relative = file.relativeTo(rootProjectDir).path
                            val stripped = stripCommentsAndStringsPreservingLines(file.readText())
                            stripped.lines().forEachIndexed { index, line ->
                                forbiddenPatterns.forEach { (regex, message) ->
                                    if (regex.containsMatchIn(line)) {
                                        violations += "$relative:${index + 1}: $modulePath — $message"
                                    }
                                }
                            }
                        }
                }
                if (violations.isNotEmpty()) {
                    throw IllegalStateException(
                        buildString {
                            appendLine("Pure-JVM minSdk API violations (${violations.size}):")
                            violations.forEach { appendLine("  $it") }
                        }
                    )
                }
            }
        }

        val verifyRepoFlowOffload = tasks.register("verifyRepoFlowOffload") {
            group = "verification"
            description = "Checks that Default*Repository Flow transforms offload work with .flowOn(...)."
            val repoDir = target.file("core/data/src/main/kotlin/dev/gyro/core/data/repository")
            inputs.files(fileTree(repoDir) { include("Default*Repository.kt") })

            val memberStartRegex = Regex(
                """^\s{4}(?:(?:private|internal|public|protected)\s+)?(?:override\s+)?(?:suspend\s+)?(?:fun|val|var)\b|^\s{4}(?:companion\s+object|private\s+companion|init\b)""",
            )
            val overrideFlowHeaderRegex = Regex(
                """^\s{4}override\s+(?:fun\s+[A-Za-z0-9_]+\([^)]*\)|val\s+[A-Za-z0-9_]+)\s*:\s*Flow<""",
            )
            val transformRegex = Regex("""\.map\s*\{|\.mapNotNull\s*\{|toDecryptedModel\s*\(|cipher\.decrypt|credentialsCipher\.decrypt""")

            doLast {
                val violations = mutableListOf<String>()
                repoDir.listFiles()
                    ?.filter { it.isFile && it.name.startsWith("Default") && it.name.endsWith("Repository.kt") }
                    ?.sortedBy { it.name }
                    ?.forEach { file ->
                        val relative = file.relativeTo(rootProjectDir).path
                        val lines = stripCommentsAndStringsPreservingLines(file.readText()).lines()
                        var i = 0
                        while (i < lines.size) {
                            val line = lines[i]
                            if (!overrideFlowHeaderRegex.containsMatchIn(line)) {
                                i++
                                continue
                            }
                            val start = i
                            var end = i + 1
                            while (end < lines.size && !memberStartRegex.containsMatchIn(lines[end])) {
                                end++
                            }
                            val body = lines.subList(start, end).joinToString("\n")
                            if (transformRegex.containsMatchIn(body) && !body.contains(".flowOn(")) {
                                val sig = line.trim().substringBefore("=").trim()
                                violations += "$relative:${start + 1}: `$sig` transforms a Flow without `.flowOn(ioDispatcher)`."
                            }
                            i = end
                        }
                    }

                if (violations.isNotEmpty()) {
                    throw IllegalStateException(
                        buildString {
                            appendLine("Repository Flow offload violated (${violations.size}):")
                            violations.forEach { appendLine("  $it") }
                            appendLine()
                            appendLine("Add `.flowOn(ioDispatcher)` so Flow mappings/decryption never run on the main thread.")
                        }
                    )
                }
            }
        }

        val verifyNavEntryViewModels = tasks.register("verifyNavEntryViewModels") {
            group = "verification"
            description = "Checks that each Screen entry in GyroNavDisplay owns at most one hiltViewModel."
            val navFile = target.file("app/src/main/kotlin/dev/gyro/player/navigation/GyroNavDisplay.kt")
            inputs.file(navFile)

            val entryHeaderRegex = Regex("""\bentry<\s*(Screen\.[A-Za-z0-9_]+)\s*>""")
            val hiltVmRegex = Regex("""\bhiltViewModel\b""")

            doLast {
                if (!navFile.isFile) return@doLast
                val relative = navFile.relativeTo(rootProjectDir).path
                val stripped = stripCommentsAndStringsPreservingLines(navFile.readText())
                val violations = mutableListOf<String>()

                entryHeaderRegex.findAll(stripped).forEach { match ->
                    val screenName = match.groupValues[1]
                    val braceOpen = stripped.indexOf('{', match.range.last)
                    if (braceOpen < 0) return@forEach
                    var depth = 0
                    var braceClose = braceOpen
                    while (braceClose < stripped.length) {
                        when (stripped[braceClose]) {
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) break
                            }
                        }
                        braceClose++
                    }
                    if (depth != 0) return@forEach
                    val block = stripped.substring(braceOpen, braceClose + 1)
                    val vmCount = hiltVmRegex.findAll(block).count()
                    if (vmCount > 1) {
                        val lineNumber = stripped.take(match.range.first).count { it == '\n' } + 1
                        violations += "$relative:$lineNumber: `entry<$screenName>` calls `hiltViewModel` $vmCount times — " +
                            "do not borrow another screen's ViewModel; expose shared data via Repository/UseCase."
                    }
                }

                if (violations.isNotEmpty()) {
                    throw IllegalStateException(
                        buildString {
                            appendLine("Navigation ViewModel boundaries violated (${violations.size}):")
                            violations.forEach { appendLine("  $it") }
                        }
                    )
                }
            }
        }

        // Root `check` is the developer-facing entry point; :app:preBuild guarantees lightweight
        // architectural invariants also run on `assembleDebug`/`build`, which CI calls.
        pluginManager.apply("base")
        tasks.named("check") { dependsOn(verify) }
        tasks.named("check") { dependsOn(verifyUiTokens) }
        tasks.named("check") { dependsOn(verifyJniContract) }
        tasks.named("check") { dependsOn(verifyPureJvmMinSdkApi) }
        tasks.named("check") { dependsOn(verifyRepoFlowOffload) }
        tasks.named("check") { dependsOn(verifyNavEntryViewModels) }
        target.subprojects {
            tasks.matching { it.name == "detekt" }.configureEach {
                target.tasks.named("check").configure { dependsOn(this@configureEach) }
            }
            if (path == ":core:engine" || path == ":core:domain") {
                tasks.matching { it.name == "koverVerifyDebug" }.configureEach {
                    target.tasks.named("check").configure { dependsOn(this@configureEach) }
                }
            }
            if (path == ":app") {
                tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verify) }
                tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyUiTokens) }
                tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyJniContract) }
                tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyPureJvmMinSdkApi) }
                tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyRepoFlowOffload) }
                tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyNavEntryViewModels) }
            }
        }
    }

    private class Boundary(
        /** Import/FQN prefixes this module may never use. */
        val forbidden: List<String> = emptyList(),
        /** When non-null, any `dev.gyro.engine.*` symbol must match one of these prefixes/types. */
        val engineAllowlist: List<String>? = null,
        /** Additional `dev.gyro.engine.*` entries permitted exclusively in `/di/` sources. */
        val diEngineAllowlist: List<String> = emptyList(),
    ) {
        fun violation(symbol: String, isDiSource: Boolean = false): String? {
            forbidden.firstOrNull { symbol == it || symbol.startsWith("$it.") }?.let {
                return "forbidden layer $it"
            }
            if (engineAllowlist != null && symbol.startsWith("dev.gyro.engine.")) {
                val effectiveAllowlist = if (isDiSource) engineAllowlist + diEngineAllowlist else engineAllowlist
                val allowed = effectiveAllowlist.any { entry ->
                    if (entry.endsWith(".")) {
                        symbol.startsWith(entry)
                    } else {
                        symbol == entry || symbol.startsWith("$entry.")
                    }
                }
                if (!allowed) {
                    return "only ${effectiveAllowlist.joinToString()} may be used from the engine"
                }
            }
            return null
        }
    }

    private companion object {
        val inlineFqnRegex = Regex(
            """\b(?:dev\.gyro\.[A-Za-z0-9_.]+|kotlinx\.coroutines\.Dispatchers(?:\.[A-Za-z0-9_.]+)?)\b"""
        )

        fun stripCommentsAndStringsPreservingLines(source: String): String {
            val len = source.length
            val out = StringBuilder(len)
            var i = 0
            var blockDepth = 0
            var inLineComment = false
            var inString = false
            var inRawString = false
            var inChar = false

            while (i < len) {
                val ch = source[i]
                when {
                    inLineComment -> {
                        if (ch == '\n') {
                            inLineComment = false
                            out.append('\n')
                        } else {
                            out.append(' ')
                        }
                        i++
                    }
                    blockDepth > 0 -> {
                        if (ch == '\n') {
                            out.append('\n')
                            i++
                        } else if (ch == '/' && i + 1 < len && source[i + 1] == '*') {
                            blockDepth++
                            out.append("  ")
                            i += 2
                        } else if (ch == '*' && i + 1 < len && source[i + 1] == '/') {
                            blockDepth--
                            out.append("  ")
                            i += 2
                        } else {
                            out.append(' ')
                            i++
                        }
                    }
                    inRawString -> {
                        if (ch == '\n') {
                            out.append('\n')
                            i++
                        } else if (ch == '"' && i + 2 < len && source[i + 1] == '"' && source[i + 2] == '"') {
                            while (i + 3 < len && source[i + 3] == '"') {
                                out.append(' ')
                                i++
                            }
                            out.append("   ")
                            i += 3
                            inRawString = false
                        } else {
                            out.append(' ')
                            i++
                        }
                    }
                    inString -> {
                        if (ch == '\n') {
                            inString = false
                            out.append('\n')
                            i++
                        } else if (ch == '\\' && i + 1 < len) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '"') {
                            inString = false
                            out.append(' ')
                            i++
                        } else {
                            out.append(' ')
                            i++
                        }
                    }
                    inChar -> {
                        if (ch == '\n') {
                            inChar = false
                            out.append('\n')
                            i++
                        } else if (ch == '\\' && i + 1 < len) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '\'') {
                            inChar = false
                            out.append(' ')
                            i++
                        } else {
                            out.append(' ')
                            i++
                        }
                    }
                    else -> {
                        if (ch == '/' && i + 1 < len && source[i + 1] == '/') {
                            inLineComment = true
                            out.append("  ")
                            i += 2
                        } else if (ch == '/' && i + 1 < len && source[i + 1] == '*') {
                            blockDepth = 1
                            out.append("  ")
                            i += 2
                        } else if (ch == '"' && i + 2 < len && source[i + 1] == '"' && source[i + 2] == '"') {
                            inRawString = true
                            out.append("   ")
                            i += 3
                        } else if (ch == '"') {
                            inString = true
                            out.append(' ')
                            i++
                        } else if (ch == '\'') {
                            inChar = true
                            out.append(' ')
                            i++
                        } else {
                            out.append(ch)
                            i++
                        }
                    }
                }
            }
            return out.toString()
        }
    }

        /**
     * Public boundary of leaf Feature modules: no persistence, engine, player or coroutine dispatchers, and no dependency on any Feature in the same layer
     * (own package excepted, to avoid prefix-match false positives).
     */
    private fun leafFeatureBoundary(selfPackage: String): Boundary {
        val siblingFeatures = listOf(
            "dev.gyro.feature.library",
            "dev.gyro.feature.remote",
            "dev.gyro.feature.playlist",
            "dev.gyro.feature.history",
            "dev.gyro.feature.search",
            "dev.gyro.feature.player",
            "dev.gyro.feature.settings",
            "dev.gyro.feature.downloads",
            "dev.gyro.feature.browser",
        ).filterNot { it == selfPackage }
        return Boundary(
            forbidden = listOf(
                "dev.gyro.core.database", "dev.gyro.core.datastore", "dev.gyro.engine",
                "dev.gyro.player", "kotlinx.coroutines.Dispatchers",
            ) + siblingFeatures,
        )
    }

    private val boundaries: Map<String, Boundary> = mapOf(
        // Foundation layers depend on nothing above them.
        ":core:model" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.common", "dev.gyro.core.data", "dev.gyro.core.database",
                "dev.gyro.core.datastore", "dev.gyro.core.domain", "dev.gyro.engine",
                "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        ":core:common" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.designsystem", "dev.gyro.core.model", "dev.gyro.core.data",
                "dev.gyro.core.database", "dev.gyro.core.datastore", "dev.gyro.core.navigation",
                "dev.gyro.core.domain", "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        ":core:designsystem" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.model", "dev.gyro.core.data", "dev.gyro.core.database",
                "dev.gyro.core.datastore", "dev.gyro.core.domain", "dev.gyro.core.ui",
                "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        // Cross-feature business UI (shared media/folder cards, thumbnail container, action feedback).
        // Follows Now in Android: pure UI over :core:model, :core:common, and :core:designsystem only.
        ":core:ui" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.domain", "dev.gyro.core.aisubtitle",
                "dev.gyro.core.network", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            )
        ),
        ":core:navigation" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.domain", "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        ":core:network" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.domain", "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            )
        ),
        ":core:database" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.datastore", "dev.gyro.core.domain",
                "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        ":core:datastore" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.database", "dev.gyro.core.domain",
                "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            )
        ),
        ":core:data" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.domain", "dev.gyro.engine", "dev.gyro.feature", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            )
        ),
        ":core:engine-api" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.domain", "dev.gyro.feature", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            )
        ),
        ":core:engine" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.domain", "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        ":core:ai-runtime" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.data", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.domain", "dev.gyro.core.ui", "dev.gyro.core.designsystem",
                "dev.gyro.core.navigation", "dev.gyro.feature", "dev.gyro.player",
            )
        ),
        // Domain logic sits above the engine contract and data repositories, but below every screen:
        // it may see the api/model packages and nothing else from the concrete mpv implementation,
        // and must never switch coroutine dispatchers directly (main-safety belongs in :core:data/:core:engine).
        ":core:domain" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.network", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.playback", "dev.gyro.core.aisubtitle", "dev.gyro.engine",
                "dev.gyro.feature", "dev.gyro.player", "kotlinx.coroutines.Dispatchers",
            ),
        ),
        ":core:playback" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.network", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.aisubtitle", "dev.gyro.feature", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            ),
            engineAllowlist = listOf("dev.gyro.engine.api.", "dev.gyro.engine.model."),
        ),
        ":core:aisubtitle" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.network", "dev.gyro.core.database", "dev.gyro.core.datastore",
                "dev.gyro.core.domain", "dev.gyro.core.playback", "dev.gyro.feature",
                "dev.gyro.player", "kotlinx.coroutines.Dispatchers",
            ),
            engineAllowlist = listOf("dev.gyro.engine.api.", "dev.gyro.engine.model."),
        ),
        // Leaf business modules: zero dependencies on each other and only see the core layer below.
        ":feature:library" to leafFeatureBoundary("dev.gyro.feature.library"),
        ":feature:remote" to leafFeatureBoundary("dev.gyro.feature.remote"),
        ":feature:playlist" to leafFeatureBoundary("dev.gyro.feature.playlist"),
        ":feature:history" to leafFeatureBoundary("dev.gyro.feature.history"),
        ":feature:search" to Boundary(
            forbidden = leafFeatureBoundary("dev.gyro.feature.search").forbidden + "dev.gyro.core.navigation",
        ),
        ":feature:downloads" to leafFeatureBoundary("dev.gyro.feature.downloads"),
        ":feature:browser" to leafFeatureBoundary("dev.gyro.feature.browser"),
        ":feature:settings" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.database", "dev.gyro.core.datastore", "dev.gyro.engine",
                "dev.gyro.player", "kotlinx.coroutines.Dispatchers",
            )
        ),
        // :feature:player owns the Compose surface host (dev.gyro.feature.player.surface) and consumes
        // only RenderController, immutable engine models, and switch tracing — never PlayerEngine.
        ":feature:player" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.database", "dev.gyro.core.datastore", "dev.gyro.player",
                "kotlinx.coroutines.Dispatchers",
            ),
            engineAllowlist = listOf(
                "dev.gyro.engine.api.controller.RenderController",
                "dev.gyro.engine.model.",
                "dev.gyro.engine.trace.",
            ),
        ),
        ":app" to Boundary(
            forbidden = listOf(
                "dev.gyro.core.database", "dev.gyro.core.datastore",
                "kotlinx.coroutines.Dispatchers",
            ),
            engineAllowlist = listOf("dev.gyro.engine.model."),
            diEngineAllowlist = listOf(
                "dev.gyro.engine.GyroPlayerEngine",
                "dev.gyro.engine.api.PlayerEngine",
            ),
        ),
    )
}
