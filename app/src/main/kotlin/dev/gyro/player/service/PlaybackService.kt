package dev.gyro.player.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.player.MainActivity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

private data class NotificationArtworkRequest(
    val mediaUri: Uri?,
    val posterUrl: String?,
    val headers: Map<String, String>,
)

/**
 * Foreground media playback service based on Media3 [MediaSessionService].
 * Delegates all playback controls and session teardown to [PlaybackSession] via
 * [SessionPlayerAdapter], letting Media3 own transport notifications and media button routing.
 */
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject lateinit var session: PlaybackSession
    @Inject lateinit var thumbnailRepository: ThumbnailRepository

    @Inject
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    @Inject
    @Dispatcher(GyroDispatchers.Default)
    lateinit var defaultDispatcher: CoroutineDispatcher

    companion object {
        private const val TAG = "PlaybackService"
        private const val ARTWORK_SIZE_PX = 512

        const val ACTION_STOP = "dev.gyro.player.ACTION_STOP"
        const val ACTION_DISMISS = "dev.gyro.player.ACTION_DISMISS"

        fun start(context: Context) {
            val intent = Intent(context, PlaybackService::class.java)
            runCatching { context.startService(intent) }
                .onFailure { Log.w(TAG, "startService failed", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }

    private var currentArtworkRequest: NotificationArtworkRequest? = null
    private var serviceScope: CoroutineScope? = null

    private var mediaSession: MediaSession? = null
    private var playerAdapter: SessionPlayerAdapter? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "PlaybackService created (Media3)")
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        serviceScope = scope

        val adapter = SessionPlayerAdapter(
            session = session,
            mainDispatcher = mainDispatcher,
            compressionDispatcher = defaultDispatcher,
        )
        playerAdapter = adapter

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val createdSession = MediaSession.Builder(this, adapter)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
        mediaSession = createdSession
        addSession(createdSession)

        scope.launch {
            // Downloaded videos keep the remote target URI in currentUri; the locally decodable
            // file that artwork can be extracted from is only exposed on resolvedMediaUri.
            combine(
                session.resolvedMediaUri,
                session.playlist.items,
                session.playlist.currentIndex,
            ) { mediaUri, items, currentIndex ->
                val currentItem = items.getOrNull(currentIndex)
                NotificationArtworkRequest(
                    mediaUri = mediaUri,
                    posterUrl = currentItem?.thumbnailUrl?.trim()?.takeIf { it.isNotEmpty() },
                    headers = currentItem?.httpHeaders.orEmpty(),
                )
            }
                .distinctUntilChanged()
                .collectLatest { request ->
                    loadArtworkIfNeeded(request)
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onBind(intent: Intent?): IBinder? {
        return super.onBind(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        Log.i(TAG, "onStartCommand: action=$action")
        if (action == ACTION_STOP || action == ACTION_DISMISS) {
            return handleCommand(action = action)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    internal fun handleCommand(
        action: String?,
        onNotificationStop: () -> Unit = { session.endSession(SessionEndReason.SERVICE_STOPPED) },
        stopAndReset: () -> Unit = { stopForegroundAndSelf() },
    ): Int {
        if (action == ACTION_STOP || action == ACTION_DISMISS) {
            onNotificationStop()
            stopAndReset()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private suspend fun loadArtworkIfNeeded(request: NotificationArtworkRequest) {
        if (request == currentArtworkRequest) return
        currentArtworkRequest = request
        if (request.mediaUri == null && request.posterUrl == null) {
            playerAdapter?.setArtworkBitmap(null)
            return
        }
        val localArtwork = thumbnailRepository.getArtwork(
            request.mediaUri,
            ARTWORK_SIZE_PX,
            ARTWORK_SIZE_PX,
        )
        val bitmap = localArtwork ?: thumbnailRepository.getStreamArtwork(
            streamUri = request.mediaUri?.toString(),
            posterUrl = request.posterUrl,
            headers = request.headers,
            width = ARTWORK_SIZE_PX,
            height = ARTWORK_SIZE_PX,
        )
        if (currentArtworkRequest != request) return
        playerAdapter?.setArtworkBitmap(bitmap)
    }

    /**
     * True only when this service asked to stop itself.
     *
     * The system also destroys this service when it drops out of the foreground — which happens as
     * soon as playback is paused in the background — and treating that as "playback is over" tore
     * down the session, so returning to the app landed on the library instead of the player.
     */
    private var stopRequestedBySelf = false

    internal fun stopForegroundAndSelf() {
        stopRequestedBySelf = true
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @OptIn(UnstableApi::class)
    override fun onDestroy() {
        if (stopRequestedBySelf) {
            Log.i(TAG, "PlaybackService destroyed after an explicit stop; ending the session")
            session.endSession(SessionEndReason.SERVICE_STOPPED)
        } else {
            Log.i(TAG, "PlaybackService destroyed by the system; keeping the session so the player survives")
        }
        mediaSession?.let { activeSession ->
            if (isSessionAdded(activeSession)) {
                removeSession(activeSession)
            }
            runCatching { activeSession.release() }
                .onFailure { Log.w(TAG, "release MediaSession failed", it) }
        }
        mediaSession = null
        playerAdapter?.release()
        playerAdapter = null
        serviceScope?.cancel()
        serviceScope = null
        currentArtworkRequest = null
        super.onDestroy()
    }
}
