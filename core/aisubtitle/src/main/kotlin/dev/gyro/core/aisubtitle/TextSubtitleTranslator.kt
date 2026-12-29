package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.LiveSubtitleCue
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

sealed interface TextSubtitleTranslationState {
    data object Idle : TextSubtitleTranslationState
    data class Extracting(val trackTitle: String) : TextSubtitleTranslationState
    data class Translating(
        val completedCues: Int,
        val totalCues: Int,
        val trackTitle: String,
        val targetLanguage: String,
    ) : TextSubtitleTranslationState
    data class Failed(val reason: String) : TextSubtitleTranslationState
}

/**
 * Whole-track text subtitle translator with:
 * - Duplicate-line deduplication (translates each unique line once and fans out to all occurrences)
 * - Dynamic character-budget batching + 4-way concurrency for BYOK cloud engines
 * - Automatic glossary extraction for recurring names/terms on long tracks
 * - Incremental `.partial` checkpointing for instant resume after interruption
 * - Content-addressed final output caching
 */
object TextSubtitleTranslator {

    private const val CLOUD_MAX_BATCH_CHARS = 1_600
    private const val CLOUD_MAX_BATCH_CUES = 45
    private const val CLOUD_CONCURRENCY = 4
    private const val LOCAL_CONCURRENCY = 1
    private const val CONTEXT_HISTORY_LINES = 3
    private const val MAX_BATCH_RETRIES = 2
    private const val GLOSSARY_MIN_UNIQUE_LINES = 40
    private const val GLOSSARY_SAMPLE_COUNT = 60

    private data class UniqueEntry(
        val representative: TextSubtitleDocument.TranslatableCue,
        val ids: List<Int>,
    )

    suspend fun translateDocument(
        document: TextSubtitleDocument,
        translator: SubtitleTranslationEngine,
        targetLanguage: String,
        bilingual: Boolean,
        modelTag: String,
        cacheDir: File,
        mediaTitle: String? = null,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): File {
        val cleanTarget = targetLanguage.trim()
        require(cleanTarget.isNotEmpty()) { "Target language must not be blank" }
        require(document.items.isNotEmpty()) { "Subtitle track contains no translatable text" }

        cacheDir.mkdirs()
        val cacheKey = buildCacheKey(
            contentSha256 = document.contentSha256,
            targetLanguage = cleanTarget,
            bilingual = bilingual,
            engineId = translator.id,
            modelTag = modelTag,
            outputExtension = document.outputExtension,
        )
        val cachedFile = File(cacheDir, "tr_${cacheKey.take(16)}.${document.outputExtension}")
        if (cachedFile.isFile && cachedFile.length() > 0L) {
            onProgress(document.items.size, document.items.size)
            return cachedFile
        }

        val partialFile = File(cacheDir, "tr_${cacheKey.take(16)}.partial")
        val uniqueEntries = deduplicateEntries(document.items)
        val translationsByText = ConcurrentHashMap<String, String>(uniqueEntries.size)
        loadPartialCheckpoints(partialFile, translationsByText)

        val totalItems = document.items.size
        val initialCompleted = uniqueEntries.sumOf { entry ->
            if (translationsByText.containsKey(entry.representative.plainText)) entry.ids.size else 0
        }
        val completed = AtomicInteger(initialCompleted)
        if (initialCompleted > 0) {
            onProgress(initialCompleted.coerceAtMost(totalItems), totalItems)
        }

        val remaining = uniqueEntries.filter { !translationsByText.containsKey(it.representative.plainText) }
        if (remaining.isNotEmpty()) {
            translateRemainingEntries(
                remaining = remaining,
                uniqueEntries = uniqueEntries,
                translationsByText = translationsByText,
                translator = translator,
                targetLanguage = cleanTarget,
                mediaTitle = mediaTitle,
                partialFile = partialFile,
                completed = completed,
                totalItems = totalItems,
                onProgress = onProgress,
            )
        }

        val translationsById = HashMap<Int, String>(totalItems)
        for (entry in uniqueEntries) {
            val translated = translationsByText[entry.representative.plainText] ?: continue
            for (id in entry.ids) {
                translationsById[id] = translated
            }
        }
        if (translationsById.isEmpty()) {
            throw IllegalStateException("Translation produced no usable lines")
        }

        val rendered = document.render(translations = translationsById, bilingual = bilingual)
        if (rendered.isBlank()) {
            throw IllegalStateException("Rendered subtitle output is empty")
        }

        val tempFile = File.createTempFile("tr_tmp_", ".${document.outputExtension}", cacheDir)
        try {
            tempFile.writeText(rendered, Charsets.UTF_8)
            if (cachedFile.exists()) cachedFile.delete()
            if (!tempFile.renameTo(cachedFile)) {
                tempFile.copyTo(cachedFile, overwrite = true)
            }
            runCatching { partialFile.delete() }
        } finally {
            if (tempFile.exists()) runCatching { tempFile.delete() }
        }
        return cachedFile
    }

    @Suppress("LongParameterList")
    private suspend fun translateRemainingEntries(
        remaining: List<UniqueEntry>,
        uniqueEntries: List<UniqueEntry>,
        translationsByText: ConcurrentHashMap<String, String>,
        translator: SubtitleTranslationEngine,
        targetLanguage: String,
        mediaTitle: String?,
        partialFile: File,
        completed: AtomicInteger,
        totalItems: Int,
        onProgress: (completed: Int, total: Int) -> Unit,
    ) {
        translator.resetSession()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { translator.cancel() }
            }
        }
        try {
            val isCloud = translator.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            val glossary = if (isCloud && uniqueEntries.size >= GLOSSARY_MIN_UNIQUE_LINES) {
                val samples = sampleEvenly(uniqueEntries, GLOSSARY_SAMPLE_COUNT)
                runCatching {
                    translator.extractGlossary(samples, targetLanguage, mediaTitle)
                }.getOrDefault(emptyMap())
            } else {
                emptyMap()
            }

            val batches = if (isCloud) {
                buildCharBudgetBatches(remaining, CLOUD_MAX_BATCH_CHARS, CLOUD_MAX_BATCH_CUES)
            } else {
                remaining.map { listOf(it) }
            }
            val indexByText = uniqueEntries.withIndex().associate { (i, e) -> e.representative.plainText to i }
            val concurrency = if (isCloud) CLOUD_CONCURRENCY else LOCAL_CONCURRENCY
            val semaphore = Semaphore(concurrency)
            val partialMutex = Mutex()

            coroutineScope {
                batches.map { batchEntries ->
                    async {
                        semaphore.withPermit {
                            val firstGlobalIdx = indexByText[batchEntries.first().representative.plainText] ?: 0
                            val contextHistory = buildContextHistory(
                                uniqueEntries = uniqueEntries,
                                translationsByText = translationsByText,
                                firstGlobalIdx = firstGlobalIdx,
                            )
                            val batchResults = translateBatchWithRetryAndSplit(
                                translator = translator,
                                batch = batchEntries.map { it.representative },
                                contextHistory = contextHistory,
                                targetLanguage = targetLanguage,
                                mediaTitle = mediaTitle,
                                glossary = glossary,
                            )
                            val newlyTranslated = mutableListOf<Pair<String, String>>()
                            for (entry in batchEntries) {
                                val text = batchResults[entry.representative.id] ?: continue
                                translationsByText[entry.representative.plainText] = text
                                newlyTranslated += entry.representative.plainText to text
                            }
                            if (newlyTranslated.isNotEmpty()) {
                                partialMutex.withLock {
                                    appendPartialCheckpoints(partialFile, newlyTranslated)
                                }
                            }
                            val batchItemCount = batchEntries.sumOf { it.ids.size }
                            val done = completed.addAndGet(batchItemCount).coerceAtMost(totalItems)
                            onProgress(done, totalItems)
                        }
                    }
                }.awaitAll()
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun buildContextHistory(
        uniqueEntries: List<UniqueEntry>,
        translationsByText: ConcurrentHashMap<String, String>,
        firstGlobalIdx: Int,
    ): List<LiveSubtitleCue> {
        val historyStart = (firstGlobalIdx - CONTEXT_HISTORY_LINES).coerceAtLeast(0)
        return (historyStart until firstGlobalIdx).map { idx ->
            val item = uniqueEntries[idx].representative
            LiveSubtitleCue(
                startMs = item.startMs,
                endMs = item.startMs + 1_000L,
                originalText = item.plainText,
                translatedText = translationsByText[item.plainText],
            )
        }
    }

    private fun deduplicateEntries(items: List<TextSubtitleDocument.TranslatableCue>): List<UniqueEntry> {
        val grouped = LinkedHashMap<String, MutableList<TextSubtitleDocument.TranslatableCue>>(items.size)
        for (item in items) {
            grouped.getOrPut(item.plainText) { mutableListOf() }.add(item)
        }
        return grouped.values.map { group ->
            UniqueEntry(
                representative = group.first(),
                ids = group.map { it.id },
            )
        }
    }

    private fun buildCharBudgetBatches(
        entries: List<UniqueEntry>,
        maxChars: Int,
        maxCues: Int,
    ): List<List<UniqueEntry>> {
        val batches = mutableListOf<List<UniqueEntry>>()
        var current = mutableListOf<UniqueEntry>()
        var currentChars = 0
        for (entry in entries) {
            val len = entry.representative.plainText.length
            if (current.isNotEmpty() && (current.size >= maxCues || currentChars + len > maxChars)) {
                batches += current
                current = mutableListOf()
                currentChars = 0
            }
            current += entry
            currentChars += len
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    private fun sampleEvenly(entries: List<UniqueEntry>, limit: Int): List<String> {
        if (entries.size <= limit) return entries.map { it.representative.plainText }
        val step = entries.size.toDouble() / limit
        return (0 until limit).map { i ->
            entries[(i * step).toInt().coerceIn(0, entries.lastIndex)].representative.plainText
        }
    }

    private fun loadPartialCheckpoints(
        partialFile: File,
        target: ConcurrentHashMap<String, String>,
    ) {
        if (!partialFile.isFile) return
        val decoder = Base64.getDecoder()
        runCatching {
            partialFile.forEachLine(Charsets.UTF_8) { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab >= line.lastIndex) return@forEachLine
                val src = String(decoder.decode(line.substring(0, tab)), Charsets.UTF_8)
                val dst = String(decoder.decode(line.substring(tab + 1)), Charsets.UTF_8)
                if (src.isNotEmpty() && dst.isNotEmpty()) {
                    target[src] = dst
                }
            }
        }
    }

    private fun appendPartialCheckpoints(
        partialFile: File,
        pairs: List<Pair<String, String>>,
    ) {
        val encoder = Base64.getEncoder()
        runCatching {
            partialFile.appendText(
                buildString {
                    for ((src, dst) in pairs) {
                        append(encoder.encodeToString(src.toByteArray(Charsets.UTF_8)))
                        append('\t')
                        append(encoder.encodeToString(dst.toByteArray(Charsets.UTF_8)))
                        append('\n')
                    }
                },
                Charsets.UTF_8,
            )
        }
    }

    private suspend fun translateBatchWithRetryAndSplit(
        translator: SubtitleTranslationEngine,
        batch: List<TextSubtitleDocument.TranslatableCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
        glossary: Map<String, String>,
    ): Map<Int, String> {
        if (batch.isEmpty()) return emptyMap()
        val requestCues = batch.map { item ->
            LiveSubtitleCue(
                startMs = item.startMs,
                endMs = item.startMs + 1_000L,
                originalText = item.plainText,
            )
        }

        var lastError: Throwable? = null
        var translated: List<LiveSubtitleCue> = emptyList()
        for (attempt in 0..MAX_BATCH_RETRIES) {
            try {
                translated = SubtitleTextPreprocessor.translateCues(
                    translator = translator,
                    cues = requestCues,
                    contextHistory = contextHistory,
                    targetLanguage = targetLanguage,
                    mediaTitle = mediaTitle,
                    glossary = glossary,
                )
                lastError = null
                break
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
                if (attempt < MAX_BATCH_RETRIES) {
                    delay(300L * (attempt + 1))
                }
            }
        }

        if (lastError != null) {
            if (batch.size == 1) throw lastError
            return splitAndTranslate(translator, batch, contextHistory, targetLanguage, mediaTitle, glossary)
        }

        val mapped = HashMap<Int, String>(batch.size)
        batch.forEachIndexed { idx, item ->
            val text = translated.getOrNull(idx)?.translatedText?.trim()
            if (!text.isNullOrEmpty()) {
                mapped[item.id] = text
            }
        }

        if (mapped.size < batch.size && batch.size > 1) {
            val missing = batch.filter { it.id !in mapped }
            if (missing.size == batch.size) {
                return splitAndTranslate(translator, batch, contextHistory, targetLanguage, mediaTitle, glossary)
            }
            val recovered = translateBatchWithRetryAndSplit(
                translator = translator,
                batch = missing,
                contextHistory = contextHistory,
                targetLanguage = targetLanguage,
                mediaTitle = mediaTitle,
                glossary = glossary,
            )
            mapped.putAll(recovered)
        }
        return mapped
    }

    private suspend fun splitAndTranslate(
        translator: SubtitleTranslationEngine,
        batch: List<TextSubtitleDocument.TranslatableCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
        glossary: Map<String, String>,
    ): Map<Int, String> {
        val mid = batch.size / 2
        val left = translateBatchWithRetryAndSplit(
            translator = translator,
            batch = batch.subList(0, mid),
            contextHistory = contextHistory,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle,
            glossary = glossary,
        )
        val right = translateBatchWithRetryAndSplit(
            translator = translator,
            batch = batch.subList(mid, batch.size),
            contextHistory = contextHistory,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle,
            glossary = glossary,
        )
        return left + right
    }

    private fun buildCacheKey(
        contentSha256: String,
        targetLanguage: String,
        bilingual: Boolean,
        engineId: String,
        modelTag: String,
        outputExtension: String,
    ): String {
        val raw = "$contentSha256|$targetLanguage|$bilingual|$engineId|$modelTag|$outputExtension"
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
