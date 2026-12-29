package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.database.dao.DanmakuBindingDao
import dev.gyro.core.database.entity.DanmakuBindingEntity
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuMatch
import dev.gyro.core.model.DanmakuMatchState
import dev.gyro.core.model.DanmakuResult
import dev.gyro.core.model.DanmakuSourceType
import dev.gyro.core.network.danmaku.DandanCommentsOutcome
import dev.gyro.core.network.danmaku.DandanSearchOutcome
import dev.gyro.core.network.danmaku.DandanplayClient
import dev.gyro.core.network.danmaku.DanmakuParseResult
import dev.gyro.core.network.danmaku.DanmakuParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class DefaultDanmakuRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dandanplayClient: DandanplayClient,
    private val bindingDao: DanmakuBindingDao? = null,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    @Dispatcher(GyroDispatchers.Default) private val defaultDispatcher: CoroutineDispatcher,
) : DanmakuRepository {

    override suspend fun loadForMedia(
        mediaUri: String,
        mediaTitle: String?,
        config: DanmakuConfig,
    ): DanmakuResult {
        val existing = runCatching { withContext(ioDispatcher) { bindingDao?.get(mediaUri) } }.getOrNull()
        val offsetMs = existing?.timeOffsetMs ?: 0L

        existing?.localXmlUri?.takeIf { it.isNotBlank() }?.let { boundXml ->
            val xmlResult = loadFromXmlUri(boundXml, mediaUri = null)
            if (xmlResult.errorMessage == null) {
                return xmlResult.copy(timeOffsetMs = offsetMs)
            }
        }

        if (config.isConfigured && existing != null && existing.dandanEpisodeId != null && existing.dandanEpisodeId!! > 0L) {
            val boundCandidate = DanmakuEpisodeCandidate(
                animeId = existing.dandanAnimeId ?: 0L,
                animeTitle = existing.dandanAnimeTitle.orEmpty(),
                episodeId = existing.dandanEpisodeId!!,
                episodeTitle = existing.dandanEpisodeTitle.orEmpty(),
            )
            val match = DanmakuMatch(
                chosen = boundCandidate,
                candidates = listOf(boundCandidate),
                state = DanmakuMatchState.USER_OVERRIDE,
            )
            return fetchCommentsForMatch(match, config, offsetMs)
        }

        findCompanionXmlUri(mediaUri)?.let { companionXml ->
            val xmlResult = loadFromXmlUri(companionXml, mediaUri = null)
            if (xmlResult.items.isNotEmpty() || xmlResult.errorMessage == null) {
                return xmlResult.copy(timeOffsetMs = offsetMs)
            }
        }

        // No endpoint means no implicit online service: local XML still loads, but no network search.
        if (!config.isConfigured) {
            return DanmakuResult(items = emptyList(), timeOffsetMs = offsetMs)
        }

        val rawTitle = mediaTitle?.takeIf { it.isNotBlank() }
            ?: extractFallbackName(mediaUri)
            ?: return DanmakuResult(items = emptyList(), timeOffsetMs = offsetMs)

        val parsed = SubtitleQueryParser.parse(rawTitle)
        val searchTitle = parsed.title.ifBlank { SubtitleQueryParser.stripVideoExtension(rawTitle) }.trim()
        if (searchTitle.isEmpty()) {
            return DanmakuResult(items = emptyList(), timeOffsetMs = offsetMs)
        }
        return searchAndLoadInternal(
            query = searchTitle,
            episode = parsed.episode,
            config = config,
            offsetMs = offsetMs,
        )
    }

    override suspend fun searchAndLoad(
        mediaUri: String,
        query: String,
        episode: Int?,
        config: DanmakuConfig,
    ): DanmakuResult {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return DanmakuResult(items = emptyList())
        }
        val offsetMs = runCatching { withContext(ioDispatcher) { bindingDao?.get(mediaUri)?.timeOffsetMs } }
            .getOrNull() ?: 0L
        if (!config.isConfigured) {
            return DanmakuResult(items = emptyList(), timeOffsetMs = offsetMs)
        }
        val parsed = if (episode == null) SubtitleQueryParser.parse(clean) else null
        val effectiveQuery = parsed?.title?.takeIf { it.isNotBlank() } ?: clean
        val effectiveEpisode = episode ?: parsed?.episode
        return searchAndLoadInternal(
            query = effectiveQuery,
            episode = effectiveEpisode,
            config = config,
            offsetMs = offsetMs,
        )
    }

    override suspend fun loadFromCandidate(
        mediaUri: String,
        candidate: DanmakuEpisodeCandidate,
        allCandidates: List<DanmakuEpisodeCandidate>,
        config: DanmakuConfig,
    ): DanmakuResult {
        if (!config.isConfigured) {
            return DanmakuResult(items = emptyList())
        }
        val existingOffset = withContext(ioDispatcher) {
            val prev = runCatching { bindingDao?.get(mediaUri) }.getOrNull()
            val offset = prev?.timeOffsetMs ?: 0L
            runCatching {
                bindingDao?.upsert(
                    DanmakuBindingEntity(
                        mediaUri = mediaUri,
                        dandanAnimeId = candidate.animeId,
                        dandanAnimeTitle = candidate.animeTitle,
                        dandanEpisodeId = candidate.episodeId,
                        dandanEpisodeTitle = candidate.episodeTitle,
                        localXmlUri = null,
                        timeOffsetMs = offset,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            offset
        }
        val match = DanmakuMatch(
            chosen = allCandidates.firstOrNull { it.episodeId == candidate.episodeId } ?: candidate,
            candidates = allCandidates,
            state = DanmakuMatchState.USER_OVERRIDE,
        )
        return fetchCommentsForMatch(match, config, existingOffset)
    }

    override suspend fun loadFromXmlUri(
        xmlUri: String,
        mediaUri: String?,
    ): DanmakuResult = withContext(ioDispatcher) {
        val uri = runCatching { xmlUri.toUri() }.getOrNull()
            ?: return@withContext DanmakuResult(
                items = emptyList(),
                sourceType = DanmakuSourceType.LOCAL_XML,
                localXmlUri = xmlUri,
                errorMessage = "Invalid XML URI",
            )

        val xmlText = runCatching { readTextFromUri(uri) }.getOrElse { err ->
            return@withContext DanmakuResult(
                items = emptyList(),
                sourceType = DanmakuSourceType.LOCAL_XML,
                localXmlUri = xmlUri,
                errorMessage = err.message ?: "Failed to read XML danmaku",
            )
        }
        if (xmlText == null) {
            return@withContext DanmakuResult(
                items = emptyList(),
                sourceType = DanmakuSourceType.LOCAL_XML,
                localXmlUri = xmlUri,
                errorMessage = "Cannot open XML danmaku file",
            )
        }

        val items = withContext(defaultDispatcher) { DanmakuParser.parseXml(xmlText) }
        val label = resolveDisplayName(uri) ?: "XML"
        val effectiveLocalXmlUri = if (!mediaUri.isNullOrBlank() && uri.scheme == ContentResolver.SCHEME_CONTENT) {
            persistLocalXmlCopy(xmlText) ?: xmlUri
        } else {
            xmlUri
        }
        var offsetMs = 0L
        if (!mediaUri.isNullOrBlank()) {
            val prev = runCatching { bindingDao?.get(mediaUri) }.getOrNull()
            offsetMs = prev?.timeOffsetMs ?: 0L
            runCatching {
                bindingDao?.upsert(
                    DanmakuBindingEntity(
                        mediaUri = mediaUri,
                        dandanAnimeId = null,
                        dandanAnimeTitle = null,
                        dandanEpisodeId = null,
                        dandanEpisodeTitle = null,
                        localXmlUri = effectiveLocalXmlUri,
                        timeOffsetMs = offsetMs,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
        }
        DanmakuResult(
            items = items,
            sourceType = DanmakuSourceType.LOCAL_XML,
            sourceLabel = label,
            localXmlUri = effectiveLocalXmlUri,
            timeOffsetMs = offsetMs,
        )
    }

    override suspend fun saveTimeOffset(mediaUri: String, offsetMs: Long) {
        if (mediaUri.isBlank()) return
        withContext(ioDispatcher) {
            runCatching {
                val prev = bindingDao?.get(mediaUri)
                bindingDao?.upsert(
                    DanmakuBindingEntity(
                        mediaUri = mediaUri,
                        dandanAnimeId = prev?.dandanAnimeId,
                        dandanAnimeTitle = prev?.dandanAnimeTitle,
                        dandanEpisodeId = prev?.dandanEpisodeId,
                        dandanEpisodeTitle = prev?.dandanEpisodeTitle,
                        localXmlUri = prev?.localXmlUri,
                        timeOffsetMs = offsetMs,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

    override suspend fun clearBinding(mediaUri: String) {
        if (mediaUri.isBlank()) return
        withContext(ioDispatcher) {
            runCatching { bindingDao?.delete(mediaUri) }
        }
    }

    private suspend fun searchAndLoadInternal(
        query: String,
        episode: Int?,
        config: DanmakuConfig,
        offsetMs: Long,
    ): DanmakuResult {
        return when (val outcome = dandanplayClient.searchEpisodes(config, query, episode)) {
            is DandanSearchOutcome.Error -> DanmakuResult(
                items = emptyList(),
                sourceType = DanmakuSourceType.DANDANPLAY,
                timeOffsetMs = offsetMs,
                errorMessage = outcome.message,
            )
            is DandanSearchOutcome.Success -> {
                val match = resolveMatch(
                    candidates = outcome.candidates,
                    queryTitle = query,
                    targetEpisode = episode,
                ) ?: return DanmakuResult(
                    items = emptyList(),
                    sourceType = DanmakuSourceType.DANDANPLAY,
                    timeOffsetMs = offsetMs,
                )
                fetchCommentsForMatch(match, config, offsetMs)
            }
        }
    }

    private suspend fun fetchCommentsForMatch(
        match: DanmakuMatch,
        config: DanmakuConfig,
        offsetMs: Long,
    ): DanmakuResult {
        val chosen = match.chosen ?: return DanmakuResult(
            items = emptyList(),
            match = match,
            sourceType = DanmakuSourceType.DANDANPLAY,
            timeOffsetMs = offsetMs,
        )
        return when (val outcome = dandanplayClient.fetchComments(config, chosen.episodeId)) {
            is DandanCommentsOutcome.Error -> DanmakuResult(
                items = emptyList(),
                match = match,
                sourceType = DanmakuSourceType.DANDANPLAY,
                sourceLabel = "${chosen.animeTitle} · ${chosen.episodeTitle}",
                timeOffsetMs = offsetMs,
                errorMessage = outcome.message,
            )
            is DandanCommentsOutcome.Success -> when (val parsed = outcome.result) {
                is DanmakuParseResult.Failure -> DanmakuResult(
                    items = emptyList(),
                    match = match,
                    sourceType = DanmakuSourceType.DANDANPLAY,
                    sourceLabel = "${chosen.animeTitle} · ${chosen.episodeTitle}",
                    timeOffsetMs = offsetMs,
                    errorMessage = parsed.reason,
                )
                is DanmakuParseResult.Success -> DanmakuResult(
                    items = parsed.items,
                    match = match,
                    sourceType = DanmakuSourceType.DANDANPLAY,
                    sourceLabel = "${chosen.animeTitle} · ${chosen.episodeTitle}",
                    timeOffsetMs = offsetMs,
                )
            }
        }
    }

    private fun findCompanionXmlUri(mediaUri: String): String? {
        val uri = runCatching { mediaUri.toUri() }.getOrNull() ?: return null
        val isLocalFile = uri.scheme == ContentResolver.SCHEME_FILE ||
            (uri.scheme == null && uri.path?.startsWith("/") == true)
        if (!isLocalFile) return null
        val path = uri.path ?: return null
        val videoFile = File(path)
        val dir = videoFile.parentFile ?: return null
        if (!dir.isDirectory) return null
        val rawBaseName = videoFile.nameWithoutExtension
        val exactCandidate = File(dir, "$rawBaseName.xml")
        if (exactCandidate.isFile && exactCandidate.canRead()) {
            return Uri.fromFile(exactCandidate).toString()
        }
        val matched = dir.listFiles()?.firstOrNull { file ->
            file.isFile &&
                file.canRead() &&
                file.extension.equals("xml", ignoreCase = true) &&
                file.nameWithoutExtension.equals(rawBaseName, ignoreCase = true)
        } ?: return null
        return Uri.fromFile(matched).toString()
    }

    private fun persistLocalXmlCopy(xmlText: String): String? = runCatching {
        val dir = File(context.filesDir, "danmaku_xml").apply { mkdirs() }
        val bytes = xmlText.toByteArray(Charsets.UTF_8)
        val hash16 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .take(8)
            .joinToString("") { "%02x".format(it) }
        val target = File(dir, "$hash16.xml")
        if (!target.isFile || target.length() == 0L) {
            target.writeBytes(bytes)
        }
        Uri.fromFile(target).toString()
    }.getOrNull()

    private fun readTextFromUri(uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE ||
            (uri.scheme == null && uri.path?.startsWith("/") == true)
        ) {
            val file = File(uri.path ?: return null)
            if (!file.isFile || !file.canRead()) return null
            return file.inputStream().use { readBoundedUtf8(it) }
        }
        return context.contentResolver.openInputStream(uri)?.use { readBoundedUtf8(it) }
    }

    private fun readBoundedUtf8(input: java.io.InputStream): String {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (total < MAX_XML_BYTES) {
            val read = input.read(buffer, 0, minOf(buffer.size, MAX_XML_BYTES - total))
            if (read == -1) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun extractFallbackName(mediaUri: String): String? =
        runCatching { mediaUri.toUri().lastPathSegment?.substringAfterLast('/') }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    internal companion object {
        private const val MAX_XML_BYTES = 16 * 1024 * 1024
        private const val EPISODE_MATCH_EPSILON = 0.01f
        private val WHITESPACE_OR_PUNCTUATION = Regex("""[\s\p{Punct}]+""")

        internal fun resolveMatch(
            candidates: List<DanmakuEpisodeCandidate>,
            queryTitle: String,
            targetEpisode: Int?,
        ): DanmakuMatch? {
            if (candidates.isEmpty()) return null
            val auto = pickAutoMatch(candidates, queryTitle, targetEpisode)
            if (auto != null) {
                return DanmakuMatch(
                    chosen = auto,
                    candidates = candidates,
                    state = DanmakuMatchState.AUTO_MATCHED,
                )
            }
            return DanmakuMatch(
                chosen = candidates.firstOrNull(),
                candidates = candidates,
                state = DanmakuMatchState.FALLBACK,
            )
        }

        internal fun pickAutoMatch(
            candidates: List<DanmakuEpisodeCandidate>,
            queryTitle: String,
            targetEpisode: Int?,
        ): DanmakuEpisodeCandidate? {
            val pool = if (targetEpisode != null && targetEpisode > 0) {
                val target = targetEpisode.toFloat()
                candidates.filter { candidate ->
                    val parsed = DanmakuParser.episodeNumberFromLabel(candidate.episodeTitle)
                    parsed != null && abs(parsed - target) < EPISODE_MATCH_EPSILON
                }
            } else {
                candidates
            }
            if (pool.isEmpty()) return null
            if (pool.size == 1) return pool.first()
            val scored = pool
                .map { it to titleSimilarity(it.animeTitle, queryTitle) }
                .sortedByDescending { it.second }
            return if (scored[0].second > scored[1].second) scored[0].first else null
        }

        internal fun titleSimilarity(a: String, b: String): Double {
            val left = a.normalizeForMatch()
            val right = b.normalizeForMatch()
            if (left.isEmpty() || right.isEmpty()) return 0.0
            if (left == right || left.contains(right) || right.contains(left)) return 1.0
            val leftChars = left.toSet()
            val rightChars = right.toSet()
            return leftChars.intersect(rightChars).size.toDouble() / maxOf(leftChars.size, rightChars.size)
        }

        private fun String.normalizeForMatch(): String =
            lowercase().replace(WHITESPACE_OR_PUNCTUATION, "")
    }
}
