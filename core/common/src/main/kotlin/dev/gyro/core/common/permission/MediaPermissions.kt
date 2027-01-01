package dev.gyro.core.common.permission

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit

/** Local media permission snapshot; granted includes partial grants and isPartial marks Android 14+'s 'selected photos and videos'. */
data class MediaPermissionSnapshot(
    val granted: Boolean = false,
    val isPartial: Boolean = false,
)

/** Unified in-app local media permission state (OS grant snapshot + persisted permanently-denied flag). */
data class MediaPermissionState(
    val snapshot: MediaPermissionSnapshot = MediaPermissionSnapshot(),
    val isPermanentlyDenied: Boolean = false,
)

interface MediaPermissionStorage {
    var hasRequested: Boolean
    var isPermanentlyDenied: Boolean
}

class SharedPrefsMediaPermissionStorage(
    private val prefs: SharedPreferences?,
) : MediaPermissionStorage {
    override var hasRequested: Boolean
        get() = prefs?.getBoolean(KEY_HAS_REQUESTED, false) ?: false
        set(value) {
            prefs?.edit { putBoolean(KEY_HAS_REQUESTED, value) }
        }

    override var isPermanentlyDenied: Boolean
        get() = prefs?.getBoolean(KEY_PERMANENTLY_DENIED, false) ?: false
        set(value) {
            prefs?.edit { putBoolean(KEY_PERMANENTLY_DENIED, value) }
        }

    companion object {
        private const val PREFS_NAME = "gyro_media_permission_prefs"
        private const val KEY_HAS_REQUESTED = "has_requested_media_permission"
        private const val KEY_PERMANENTLY_DENIED = "permanently_denied_media_permission"

        fun from(context: Context): SharedPrefsMediaPermissionStorage {
            val appContext = context.applicationContext ?: context
            return SharedPrefsMediaPermissionStorage(
                runCatching {
                    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
            )
        }
    }
}

data class PermissionRequestAttempt(
    val wasRequestedBefore: Boolean,
    val rationaleBefore: Boolean,
    val launchElapsedMs: Long,
)

data class PermissionRequestOutcome(
    val state: MediaPermissionState,
    val shouldOpenSettings: Boolean,
)

/**
 * Persistent media permission state machine:
 * 1. Syncs 'granted / partially granted / denied once / permanently denied' so the permanently-denied flag survives cold restarts and page switches;
 * 2. Distinguishes a first dialog cancelled with Back (>=350ms and !wasRequestedBefore) from an instant silent denial (<350ms or already requested) to avoid wrongly jumping to settings;
 * 3. On the second denial, which becomes permanent, updates UI state immediately without forcing the settings screen.
 */
class MediaPermissionTracker(
    private val storage: MediaPermissionStorage,
) {
    fun readState(
        snapshot: MediaPermissionSnapshot,
        shouldShowRationale: Boolean?,
    ): MediaPermissionState {
        if (snapshot.granted) {
            if (storage.hasRequested) storage.hasRequested = false
            if (storage.isPermanentlyDenied) storage.isPermanentlyDenied = false
            return MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false)
        }
        if (shouldShowRationale == true) {
            if (!storage.hasRequested) storage.hasRequested = true
            if (storage.isPermanentlyDenied) storage.isPermanentlyDenied = false
            return MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false)
        }
        return MediaPermissionState(
            snapshot = snapshot,
            isPermanentlyDenied = storage.isPermanentlyDenied,
        )
    }

    fun beginRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt = PermissionRequestAttempt(
        wasRequestedBefore = storage.hasRequested,
        rationaleBefore = shouldShowRationale,
        launchElapsedMs = nowElapsedMs,
    )

    fun resolveRequestResult(
        snapshot: MediaPermissionSnapshot,
        rationaleAfter: Boolean,
        attempt: PermissionRequestAttempt,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome {
        if (snapshot.granted) {
            storage.hasRequested = false
            storage.isPermanentlyDenied = false
            return PermissionRequestOutcome(
                state = MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false),
                shouldOpenSettings = false,
            )
        }
        if (rationaleAfter) {
            storage.hasRequested = true
            storage.isPermanentlyDenied = false
            return PermissionRequestOutcome(
                state = MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false),
                shouldOpenSettings = false,
            )
        }
        val elapsedMs = (nowElapsedMs - attempt.launchElapsedMs).coerceAtLeast(0L)
        if (attempt.rationaleBefore) {
            // The user just explicitly tapped 'Don't allow' in the second system dialog; update the permanent-denial flag now and wait for them to tap 'Open settings'.
            storage.hasRequested = true
            storage.isPermanentlyDenied = true
            return PermissionRequestOutcome(
                state = MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = true),
                shouldOpenSettings = false,
            )
        }
        val isSilentAutoReject = attempt.wasRequestedBefore || elapsedMs < SILENT_REJECT_THRESHOLD_MS
        if (isSilentAutoReject) {
            storage.hasRequested = true
            storage.isPermanentlyDenied = true
            return PermissionRequestOutcome(
                state = MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = true),
                shouldOpenSettings = true,
            )
        }
        // The first dialog was dismissed with Back or an outside tap (no explicit deny), so it stays not-permanently-denied and does not jump to settings.
        return PermissionRequestOutcome(
            state = MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false),
            shouldOpenSettings = false,
        )
    }

    companion object {
        const val SILENT_REJECT_THRESHOLD_MS = 350L
    }
}

/** Full media read permission (READ_MEDIA_VIDEO on Android 13+, READ_EXTERNAL_STORAGE on older versions). */
fun primaryMediaPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

/** Full permission set needed to request local media access (Android 14+ adds partial access and audio playlist read constants). */
fun requiredMediaPermissions(): Array<String> =
    requiredMediaPermissionsForApi(Build.VERSION.SDK_INT)

internal fun requiredMediaPermissionsForApi(apiLevel: Int): Array<String> = when {
    apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        Manifest.permission.READ_MEDIA_AUDIO,
    )
    apiLevel >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO,
    )
    else -> arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
    )
}

/** Queries the OS directly for the current local media permission; the OS is the single source of truth and nothing is cached here. */
fun readMediaPermission(context: Context): MediaPermissionSnapshot {
    val hasFull = context.checkSelfPermission(primaryMediaPermission()) ==
        PackageManager.PERMISSION_GRANTED
    if (hasFull) {
        return MediaPermissionSnapshot(granted = true, isPartial = false)
    }
    val hasPartial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
        PackageManager.PERMISSION_GRANTED
    return MediaPermissionSnapshot(granted = hasPartial, isPartial = hasPartial)
}

/** Permission to read local playlists (.m3u/.m3u8/.pls) (READ_MEDIA_AUDIO on Android 13+, READ_EXTERNAL_STORAGE on older versions). */
fun localPlaylistPermission(): String =
    localPlaylistPermissionForApi(Build.VERSION.SDK_INT)

internal fun localPlaylistPermissionForApi(apiLevel: Int): String =
    if (apiLevel >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

/** Whether the app may read local .m3u/.m3u8 playlist files right now. */
fun hasLocalPlaylistPermission(context: Context): Boolean =
    context.checkSelfPermission(localPlaylistPermission()) == PackageManager.PERMISSION_GRANTED
