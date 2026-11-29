package dev.gyro.core.data.repository

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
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
    private val customJsonProvider: CustomJsonSubtitleProvider? = null,
) : OnlineSubtitleRepository {

    override suspend fun search(query: String): OnlineSubtitleSearchResult = withContext(ioDispatcher) {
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

        val outcomes = coroutineScope {
            val builtInJobs = activeBuiltIns.map { (provider, apiKey) ->
                async {
                    runWithTimeout(
                        sourceId = provider.id.key,
                        sourceName = provider.name,
                    ) { provider.search(query, apiKey) }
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

        val sorted = aggregated.sortedWith(
            compareByDescending<OnlineSubtitleItem> { languagePriority(it.languages) }
                .thenByDescending { it.score }
                .thenByDescending { extensionPriority(it.extension) },
        )

        OnlineSubtitleSearchResult.Success(
            items = sorted,
            sourceStatuses = outcomes.map { it.status },
        )
    }

    override suspend fun downloadToCache(item: OnlineSubtitleItem): Uri? = withContext(ioDispatcher) {
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return@withContext null
        }
        trimCache(cacheDir)

        val safeBase = item.fileName
            .substringBeforeLast('.')
            .replace(Regex("""[^A-Za-z0-9._\-\u4E00-\u9FFF]+"""), "_")
            .trim('_')
            .take(48)
            .ifBlank { "subtitle" }
        val hash8 = Integer.toHexString(item.downloadUrl.hashCode()).padStart(8, '0').take(8)
        val ext = item.extension.lowercase().ifBlank { "srt" }
        val targetFile = File(cacheDir, "${safeBase}_${hash8}.$ext")

        val builtInProvider = providers.firstOrNull { it.name == item.sourceName }
        val downloaded = if (builtInProvider != null) {
            val apiKey = settingsRepository.settings.first()
                .onlineSubtitleSources[builtInProvider.id.key]
                ?.apiKey
                .orEmpty()
            builtInProvider.download(item, targetFile, apiKey)
        } else if (customJsonProvider != null) {
            customJsonProvider.download(item, targetFile)
        } else {
            false
        }

        if (downloaded && targetFile.exists() && targetFile.length() > 0L) {
            Uri.fromFile(targetFile)
        } else {
            null
        }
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
    ): Boolean {
        if (config == null) return !provider.requiresApiKey
        if (!config.enabled) return false
        return !provider.requiresApiKey || config.apiKey.isNotBlank()
    }

    private fun languagePriority(languages: List<String>): Int {
        val joined = languages.joinToString(" ").lowercase()
        return when {
            joined.contains("zh") || joined.contains("简") || joined.contains("繁") ||
                joined.contains("中") || joined.contains("chs") || joined.contains("cht") -> 2
            joined.contains("en") || joined.contains("英") -> 1
            else -> 0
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
    }
}
