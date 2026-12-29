package dev.gyro.core.data.repository

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.subtitle.ParsedSubtitleMedia
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.data.subtitle.VideoFingerprintExtractor
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceStatus
import dev.gyro.core.network.subtitle.CustomJsonSubtitleProvider
import dev.gyro.core.network.subtitle.OnlineSubtitleProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultOnlineSubtitleRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val providers: Set<@JvmSuppressWildcards OnlineSubtitleProvider>,
    private val settingsRepository: SettingsRepository,
    private val customJsonProvider: CustomJsonSubtitleProvider?,
    private val fingerprintExtractor: VideoFingerprintExtractor?,
) : OnlineSubtitleRepository {

    constructor(
        context: Context,
        ioDispatcher: CoroutineDispatcher,
        providers: Set<OnlineSubtitleProvider>,
        settingsRepository: SettingsRepository,
        customJsonProvider: CustomJsonSubtitleProvider? = null,
    ) : this(
        context = context,
        ioDispatcher = ioDispatcher,
        providers = providers,
        settingsRepository = settingsRepository,
        customJsonProvider = customJsonProvider,
        fingerprintExtractor = null,
    )

    override suspend fun search(query: String): OnlineSubtitleSearchResult =
        search(query, mediaTitle = null, mediaUri = null)

    override suspend fun search(query: String, mediaTitle: String?): OnlineSubtitleSearchResult =
        search(query, mediaTitle = mediaTitle, mediaUri = null)

    override suspend fun search(
        query: String,
        mediaTitle: String?,
        mediaUri: String?,
    ): OnlineSubtitleSearchResult = search(
        query = query,
        mediaTitle = mediaTitle,
        mediaUri = mediaUri,
        mediaDurationMs = 0L,
        httpHeadersRaw = null,
    )

    override suspend fun search(
        query: String,
        mediaTitle: String?,
        mediaUri: String?,
        mediaDurationMs: Long,
        httpHeadersRaw: String?,
    ): OnlineSubtitleSearchResult = withContext(ioDispatcher) {
        val userSettings = settingsRepository.settings.first()
        val sourceConfigs = userSettings.onlineSubtitleSources
        val activeBuiltIns = providers.mapNotNull { provider ->
            val config = sourceConfigs[provider.id.key]
            val isEnabled = isProviderEnabled(provider, config)
            if (isEnabled) provider to config?.apiKey.orEmpty() else null
        }
        val activeCustomSources = if (customJsonProvider != null) {
            userSettings.customOnlineSubtitleSources.filter {
                it.enabled && it.name.isNotBlank() && it.searchUrlTemplate.isNotBlank()
            }
        } else {
            emptyList()
        }

        if (activeBuiltIns.isEmpty() && activeCustomSources.isEmpty()) {
            return@withContext OnlineSubtitleSearchResult.NoEnabledSources
        }

        if (query.isBlank()) {
            return@withContext OnlineSubtitleSearchResult.Success(emptyList())
        }

        val fingerprint = mediaUri?.let {
            runCatching { fingerprintExtractor?.extract(it, httpHeadersRaw) }.getOrNull()
        }
        val preferredLangs = userSettings.preferredSubtitleLanguages
            .split(',', ' ')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }

        val outcomes = coroutineScope {
            val builtInJobs = activeBuiltIns.map { (provider, apiKey) ->
                async {
                    runWithTimeout(
                        sourceId = provider.id.key,
                        sourceName = provider.name,
                    ) { provider.search(query, apiKey, fingerprint, preferredLangs) }
                }
            }
            val customJobs = activeCustomSources.map { custom ->
                async {
                    runWithTimeout(
                        sourceId = custom.id,
                        sourceName = custom.name,
                    ) { customJsonProvider!!.search(custom, query) }
                }
            }
            (builtInJobs + customJobs).awaitAll()
        }

        val anySuccess = outcomes.any { it.errorMessage == null }
        if (!anySuccess) {
            val firstError = outcomes.firstNotNullOfOrNull { it.errorMessage } ?: "Network error"
            return@withContext OnlineSubtitleSearchResult.Error(firstError)
        }

        val seenUrls = HashSet<String>()
        val aggregated = mutableListOf<OnlineSubtitleItem>()
        for (outcome in outcomes) {
            for (item in outcome.items) {
                if (seenUrls.add(item.downloadUrl)) {
                    aggregated.add(item)
                }
            }
        }

        val mediaContext = SubtitleQueryParser.parse(mediaTitle?.takeIf { it.isNotBlank() } ?: query)

        val sorted = aggregated.sortedByDescending { item ->
            scoreCandidate(item, mediaContext, preferredLangs, mediaDurationMs)
        }

        val usedKeywordSearch = activeCustomSources.isNotEmpty() ||
            activeBuiltIns.any { it.first.supportsKeywordSearch }

        OnlineSubtitleSearchResult.Success(
            items = sorted,
            sourceStatuses = outcomes.map { it.status },
            usedKeywordSearch = usedKeywordSearch,
        )
    }

    override suspend fun downloadToCache(item: OnlineSubtitleItem): Uri? =
        downloadToCache(item, mediaTitle = null)

    override suspend fun downloadToCache(
        item: OnlineSubtitleItem,
        mediaTitle: String?,
    ): Uri? = downloadToCacheResult(item, mediaTitle).getOrNull()

    override suspend fun downloadToCacheResult(
        item: OnlineSubtitleItem,
        mediaTitle: String?,
    ): Result<Uri> = withContext(ioDispatcher) {
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return@withContext Result.failure(java.io.IOException("Cannot create subtitle cache directory"))
        }
        trimCache(cacheDir)

        val safeBase = item.fileName
            .substringBeforeLast('.')
            .replace(Regex("""[^A-Za-z0-9._\-\u4E00-\u9FFF]+"""), "_")
            .trim('_')
            .take(48)
            .ifBlank { "subtitle" }
        val hash8 = Integer.toHexString(item.downloadUrl.hashCode()).padStart(8, '0').take(8)
        val rawExt = item.extension.lowercase()
        val ext = if (rawExt.isBlank() || rawExt in ARCHIVE_EXTENSIONS) "srt" else rawExt
        val targetFile = File(cacheDir, "${safeBase}_${hash8}.$ext")
        val episodeHint = mediaTitle?.let { SubtitleQueryParser.extractEpisodeNumber(it) }

        val builtInProvider = providers.firstOrNull { it.name == item.sourceName }
        val downloadResult = if (builtInProvider != null) {
            val apiKey = settingsRepository.settings.first()
                .onlineSubtitleSources[builtInProvider.id.key]
                ?.apiKey
                .orEmpty()
            builtInProvider.downloadResult(item, targetFile, apiKey, episodeHint)
        } else if (customJsonProvider != null) {
            if (customJsonProvider.download(item, targetFile, episodeHint)) {
                Result.success(Unit)
            } else {
                Result.failure(java.io.IOException("Download failed"))
            }
        } else {
            Result.failure(java.io.IOException("Subtitle source unavailable"))
        }

        if (downloadResult.isSuccess && targetFile.exists() && targetFile.length() > 0L) {
            val finalFile = if (rawExt in ARCHIVE_EXTENSIONS) {
                val sniffedExt = sniffSubtitleExtension(targetFile)
                if (sniffedExt != ext) {
                    val renamed = File(cacheDir, "${safeBase}_${hash8}.$sniffedExt")
                    if (renamed.exists()) renamed.delete()
                    if (targetFile.renameTo(renamed)) renamed else targetFile
                } else {
                    targetFile
                }
            } else {
                targetFile
            }
            Result.success(Uri.fromFile(finalFile))
        } else {
            Result.failure(downloadResult.exceptionOrNull() ?: java.io.IOException("Download failed"))
        }
    }

    override suspend fun testBuiltInSource(
        sourceId: dev.gyro.core.model.OnlineSubtitleSourceId,
        apiKey: String,
    ): Result<Unit> {
        val provider = providers.firstOrNull { it.id == sourceId }
            ?: return Result.failure(IllegalStateException("Provider not found"))
        return provider.testConnection(apiKey)
    }

    private suspend inline fun runWithTimeout(
        sourceId: String,
        sourceName: String,
        crossinline block: suspend () -> List<OnlineSubtitleItem>,
    ): ProviderSearchOutcome = try {
        val items = withTimeout(PROVIDER_TIMEOUT_MS) { block() }
        ProviderSearchOutcome(
            status = OnlineSubtitleSourceStatus(
                sourceId = sourceId,
                sourceName = sourceName,
                resultCount = items.size,
            ),
            items = items,
        )
    } catch (_: TimeoutCancellationException) {
        ProviderSearchOutcome(
            status = OnlineSubtitleSourceStatus(
                sourceId = sourceId,
                sourceName = sourceName,
                resultCount = 0,
                errorMessage = "Timeout",
            ),
            items = emptyList(),
            errorMessage = "Timeout",
        )
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        val msg = t.message?.takeIf { it.isNotBlank() } ?: "Network error"
        ProviderSearchOutcome(
            status = OnlineSubtitleSourceStatus(
                sourceId = sourceId,
                sourceName = sourceName,
                resultCount = 0,
                errorMessage = msg,
            ),
            items = emptyList(),
            errorMessage = msg,
        )
    }

    private fun isProviderEnabled(
        provider: OnlineSubtitleProvider,
        config: OnlineSubtitleSourceConfig?,
    ): Boolean = provider.id.isEnabled(config)

    private fun sniffSubtitleExtension(file: File): String {
        val head = runCatching {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                buildString {
                    repeat(15) {
                        val line = reader.readLine() ?: return@repeat
                        appendLine(line)
                    }
                }
            }
        }.getOrDefault("")
        return when {
            head.contains("[Script Info]", ignoreCase = true) ||
                head.contains("Dialogue:", ignoreCase = true) -> "ass"
            head.trimStart().startsWith("WEBVTT", ignoreCase = true) -> "vtt"
            else -> "srt"
        }
    }

    private fun scoreCandidate(
        item: OnlineSubtitleItem,
        mediaContext: ParsedSubtitleMedia,
        preferredLangs: List<String>,
        mediaDurationMs: Long = 0L,
    ): Double {
        var total = if (item.isHashMatch) 200.0 else 0.0
        total += languagePriority(item.languages, preferredLangs) * 100.0
        total += chineseVariantBonus(item)

        val candidateText = "${item.title} ${item.fileName}"
        val targetEp = mediaContext.episode
        if (targetEp != null) {
            val itemEp = SubtitleQueryParser.extractEpisodeNumber(candidateText)
            if (itemEp == targetEp) {
                total += 50.0
            } else if (itemEp != null) {
                total -= 35.0
            }
        }

        if (mediaContext.releaseTokens.isNotEmpty()) {
            val itemTokens = SubtitleQueryParser.extractReleaseTokens(candidateText)
            val overlap = mediaContext.releaseTokens.count { it in itemTokens }
            total += (overlap * 20.0).coerceAtMost(80.0)
        }

        if (mediaDurationMs > 0L && item.durationMs > 0L) {
            val diffMs = kotlin.math.abs(mediaDurationMs - item.durationMs)
            total += when {
                diffMs <= 15_000L -> 40.0
                diffMs <= 60_000L -> 15.0
                diffMs > 300_000L -> -30.0
                else -> 0.0
            }
        }

        total += extensionPriority(item.extension) * 4.0
        total += item.score.coerceIn(0.0, 20.0)
        return total
    }

    private fun languagePriority(languages: List<String>, preferredLangs: List<String>): Int {
        val joined = languages.joinToString(" ").lowercase()
        if (preferredLangs.isNotEmpty()) {
            preferredLangs.forEachIndexed { idx, pref ->
                val matched = when (pref) {
                    "zh", "chi", "zho", "chs", "cht" -> isChineseLabel(joined)
                    "en", "eng" -> joined.contains("en") || joined.contains("英")
                    "ja", "jpn" -> joined.contains("ja") || joined.contains("jp") || joined.contains("日")
                    else -> joined.contains(pref)
                }
                if (matched) return (preferredLangs.size - idx + 2)
            }
        }
        return when {
            isChineseLabel(joined) -> 2
            joined.contains("en") || joined.contains("英") -> 1
            else -> 0
        }
    }

    private fun isChineseLabel(joined: String): Boolean =
        joined.contains("zh") || joined.contains("chi") || joined.contains("简") ||
            joined.contains("繁") || joined.contains("中") || joined.contains("chs") ||
            joined.contains("cht")

    private fun chineseVariantBonus(item: OnlineSubtitleItem): Double {
        val text = "${item.languages.joinToString(" ")} ${item.title} ${item.fileName}".lowercase()
        return when {
            text.contains("双语") || text.contains("简") || text.contains("chs") || text.contains(".sc.") -> 12.0
            text.contains("繁") || text.contains("cht") || text.contains(".tc.") -> 6.0
            else -> 0.0
        }
    }

    private fun extensionPriority(extension: String): Int = when (extension.lowercase()) {
        "ass", "ssa" -> 3
        "srt" -> 2
        "vtt" -> 1
        else -> 0
    }

    private fun trimCache(cacheDir: File) {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
        if (files.size < MAX_CACHED_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_FILES + 1)
            .forEach { it.delete() }
    }

    private data class ProviderSearchOutcome(
        val status: OnlineSubtitleSourceStatus,
        val items: List<OnlineSubtitleItem>,
        val errorMessage: String? = null,
    )

    companion object {
        private const val CACHE_DIR_NAME = "online_subtitles"
        private const val MAX_CACHED_FILES = 50
        private const val PROVIDER_TIMEOUT_MS = 8_000L
        private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z")
    }
}
