package dev.gyro.player.playback

import android.os.Build
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.session.PlaybackSession
import dev.gyro.core.domain.usecase.SavePlaybackProgressUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ends the process when the native playback core stops answering.
 *
 * This is not a recovery attempt — a wedged mpv core cannot be released, rebuilt or reasoned with
 * from here (see docs/playback_wedge_recovery.md). What it fixes is the state after the failure: the
 * engine is process-wide, so leaving it alive means the app cannot play *anything* until the user
 * force-stops it, with a foreground service still running.
 *
 * Three things happen before the process goes:
 * 1. progress is written, so reopening resumes where the user was;
 * 2. the build fingerprint is remembered, so the restarted process does not pick the same decoder
 *    and wedge again (a crash loop would be worse than a dead app);
 * 3. the crash is raised on a plain thread with a distinct message, so it leaves a tombstone
 *    instead of vanishing silently.
 */
@Singleton
class WedgedCoreGuard @Inject constructor(
    private val session: PlaybackSession,
    private val saveProgress: SavePlaybackProgressUseCase,
    private val settingsRepository: SettingsRepository,
) {

    private val started = AtomicBoolean(false)

    fun start(scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            session.events
                .filterIsInstance<PlaybackSessionEvent.EngineUnrecoverable>()
                .collect { event -> abort(markHardwareWedged = event.markHardwareWedged) }
        }
    }

    private fun abort(markHardwareWedged: Boolean) {
        runCatching { saveProgress() }
        if (markHardwareWedged) {
            runCatching {
                // Blocking on purpose: the process is about to die and an async write would be lost,
                // which is exactly the write that stops the next launch from repeating this.
                runBlocking { settingsRepository.markHardwareDecodeWedged() }
            }
        }
        runCatching { Thread.sleep(PROGRESS_FLUSH_GRACE_MS) }

        // A raw thread, not a coroutine: an exception in a service-scoped coroutine would only
        // cancel that scope. This one reaches the default handler and records a fatal exception.
        Thread {
            throw IllegalStateException(
                "mpv core stopped answering (fingerprint=${Build.FINGERPRINT}, " +
                    "markHardwareWedged=$markHardwareWedged); restarting"
            )
        }.apply { name = "wedged-core-abort" }.start()
    }

    private companion object {
        /** Room writes land well within this; the process is dead either way after it. */
        const val PROGRESS_FLUSH_GRACE_MS = 350L
    }
}
