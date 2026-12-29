package dev.gyro.player.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.EmbeddedSubtitleExporter
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.EngineLogProvider
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.TrackType
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.player.BuildConfig
import dev.gyro.player.service.PlaybackServiceLauncherImpl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Installs the native FFmpeg thumbnail extractor into `:core:data` from `:app`'s DI package so
 * non-DI app classes never import `:core:engine-api` directly.
 */
@Singleton
class NativeFrameExtractorInstaller @Inject constructor(
    private val engine: PlayerEngine,
) {
    fun install() {
        VideoThumbnailLoader.installNativeFrameExtractor { file, maxWidth, maxHeight ->
            VideoThumbnailLoader.decodePackedRgbaFrame(
                engine.extractVideoFrame(file.absolutePath, maxWidth, maxHeight),
            )
        }
        VideoThumbnailLoader.installNativeSeekFrameExtractor(
            extractor = { file, timeMs, maxWidth, maxHeight ->
                VideoThumbnailLoader.decodePackedRgbaFrame(
                    engine.extractVideoFrameAt(file.absolutePath, timeMs, maxWidth, maxHeight),
                )
            },
            releaser = { engine.releaseVideoFrameExtractor() },
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
object PlayerModule {

    @Provides
    @Singleton
    fun provideGyroPlayerEngine(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        @Dispatcher(GyroDispatchers.Default) defaultDispatcher: CoroutineDispatcher,
        remoteMediaResolver: RemoteMediaResolver,
        networkMonitor: dev.gyro.core.data.util.NetworkMonitor,
    ): GyroPlayerEngine = GyroPlayerEngine(
        context = context,
        ioDispatcher = ioDispatcher,
        defaultDispatcher = defaultDispatcher,
        remoteResolver = remoteMediaResolver,
        isMeteredNetworkProvider = { networkMonitor.currentState().isMetered },
    )

    @Provides
    @Singleton
    fun providePlayerEngine(engine: GyroPlayerEngine): PlayerEngine = engine

    @Provides
    @Singleton
    fun providePlaybackServiceLauncher(impl: PlaybackServiceLauncherImpl): PlaybackServiceLauncher = impl

    @Provides
    @Singleton
    fun provideEngineCoreInfoProvider(
        engine: PlayerEngine,
        @ApplicationScope appScope: CoroutineScope,
    ): EngineCoreInfoProvider {
        val buildMpvVersion = BuildConfig.MPV_VERSION
        val initial = EngineCoreInfo(mpvVersion = buildMpvVersion)
        val infoFlow = engine.engineCoreInfo
            .map { runtime ->
                if (runtime.mpvVersion.isBlank() && buildMpvVersion.isNotBlank()) {
                    runtime.copy(mpvVersion = buildMpvVersion)
                } else {
                    runtime
                }
            }
            .stateIn(appScope, SharingStarted.Eagerly, initial)
        return object : EngineCoreInfoProvider {
            override val engineCoreInfo: StateFlow<EngineCoreInfo> = infoFlow
            override val appVersionName: String = BuildConfig.VERSION_NAME

            override fun observeAudioPassthroughStatus(enabled: Flow<Boolean>): Flow<AudioPassthroughStatus> =
                engine.observeAudioPassthroughStatus(enabled)
        }
    }

    @Provides
    @Singleton
    fun provideEngineLogProvider(
        engine: PlayerEngine,
        @ApplicationScope appScope: CoroutineScope,
    ): EngineLogProvider {
        val lastSummary = AtomicReference("")
        engine.state
            .onEach { snapshot ->
                formatMediaSummary(snapshot).takeIf { it.isNotEmpty() }?.let { summary ->
                    lastSummary.set(summary)
                }
            }
            .launchIn(appScope)
        return object : EngineLogProvider {
            override fun getDiagnosticLogs(): String = engine.getDiagnosticLogs()
            override fun clearDiagnosticLogs() = engine.clearDiagnosticLogs()
            override fun setVerboseLogging(enabled: Boolean) = engine.setVerboseLogging(enabled)
            override fun getGpuRendererName(): String = engine.getGpuRendererName()
            override fun getLastMediaSummary(): String =
                formatMediaSummary(engine.state.value).ifEmpty { lastSummary.get() }
        }
    }

    private fun formatMediaSummary(snapshot: PlaybackSnapshot): String {
        val parts = buildList {
            val videoTrack = snapshot.tracks.firstOrNull { it.type == TrackType.VIDEO && it.isSelected }
                ?: snapshot.tracks.firstOrNull { it.type == TrackType.VIDEO }
            val audioTrack = snapshot.tracks.firstOrNull { it.type == TrackType.AUDIO && it.isSelected }
            val subTrack = snapshot.tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }

            val videoDesc = listOfNotNull(
                videoTrack?.codec?.takeIf { it.isNotBlank() }?.uppercase(),
                snapshot.videoDimensions.takeIf { it.width > 0 && it.height > 0 }?.let { "${it.width}x${it.height}" },
                snapshot.hdrFormat.takeIf { snapshot.isHdr && it.isNotBlank() }
                    ?: if (snapshot.isHdr) "HDR" else null,
            ).joinToString(" ")
            if (videoDesc.isNotBlank()) add(videoDesc)

            audioTrack?.codec?.takeIf { it.isNotBlank() }?.uppercase()?.let { add("Audio: $it") }
            subTrack?.codec?.takeIf { it.isNotBlank() }?.uppercase()?.let { add("Sub: $it") }
            snapshot.hwdecCurrent.takeIf { it.isNotBlank() }?.let { add("hwdec=$it") }
        }
        return parts.joinToString(", ")
    }

    @Provides
    @Singleton
    fun provideEmbeddedSubtitleExporter(
        engine: PlayerEngine,
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ): EmbeddedSubtitleExporter = object : EmbeddedSubtitleExporter {
        override suspend fun listTextSubtitleTracks(
            mediaUri: android.net.Uri,
        ): List<dev.gyro.core.model.EmbeddedSubtitleTrack> = withContext(ioDispatcher) {
            engine.listTextSubtitleTracks(mediaUri)
        }

        override suspend fun exportTrackToUri(
            mediaUri: android.net.Uri,
            track: dev.gyro.core.model.EmbeddedSubtitleTrack,
            preferAss: Boolean,
            targetUri: android.net.Uri,
        ): Int = withContext(ioDispatcher) {
            val ext = if (preferAss && track.isStyledAss) "ass" else "srt"
            val exportDir = File(context.cacheDir, "sub_export").apply { mkdirs() }
            val tempFile = File(exportDir, "lib_export_${System.currentTimeMillis()}.$ext")
            try {
                val cueCount = engine.extractSubtitleTrackToSrt(
                    mediaUri,
                    track.ordinal,
                    tempFile.absolutePath,
                )
                if (cueCount <= 0 || !tempFile.isFile || tempFile.length() == 0L) {
                    return@withContext 0
                }
                val copied = context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                    true
                } ?: false
                if (copied) cueCount else 0
            } catch (_: Throwable) {
                0
            } finally {
                runCatching { tempFile.delete() }
            }
        }
    }
}
