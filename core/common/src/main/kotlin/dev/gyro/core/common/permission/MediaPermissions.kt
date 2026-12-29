package dev.gyro.core.common.permission

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit

/** 本地媒体库权限快照；granted 含部分授权，isPartial 标记 Android 14+ 的「部分照片和视频」。 */
data class MediaPermissionSnapshot(
    val granted: Boolean = false,
    val isPartial: Boolean = false,
)

/** 应用内统一的本地媒体权限状态（OS 授权快照 + 持久化的永久拒绝标记）。 */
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
 * 持久化管理媒体权限状态机：
 * 1. 同步「已授予 / 部分授权 / 拒绝一次 / 永久拒绝」状态，避免冷重启或切页后丢失永久拒绝标记；
 * 2. 区分首次弹窗被返回键取消（>=350ms 且 !wasRequestedBefore）与系统静默秒拒（<350ms 或已请求过），避免误跳设置；
 * 3. 在第 2 次拒绝变为永久拒绝时立即同步 UI 状态，不强行弹出设置打断用户。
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
            // 用户刚在第二次系统弹窗里明确点了“不允许”，立即更新永久拒绝标记，等用户主动点「打开设置」。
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
        // 首次弹窗由用户通过返回键/点空白取消（未点拒绝），保持未永久拒绝状态，不误跳设置。
        return PermissionRequestOutcome(
            state = MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false),
            shouldOpenSettings = false,
        )
    }

    companion object {
        const val SILENT_REJECT_THRESHOLD_MS = 350L
    }
}

/** 完整媒体读取权限（Android 13+ 为 READ_MEDIA_VIDEO，更低版本为 READ_EXTERNAL_STORAGE）。 */
fun primaryMediaPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

/** 请求本地媒体权限所需的完整权限组（Android 14+ 附带部分授权与音频播单读取常量）。 */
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

/** 直接向 OS 查询当前本地媒体权限真值；OS 是唯一事实来源，结果不缓存在此。 */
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

/** 本地播单（.m3u/.m3u8/.pls）读取权限（Android 13+ 为 READ_MEDIA_AUDIO，更低版本为 READ_EXTERNAL_STORAGE）。 */
fun localPlaylistPermission(): String =
    localPlaylistPermissionForApi(Build.VERSION.SDK_INT)

internal fun localPlaylistPermissionForApi(apiLevel: Int): String =
    if (apiLevel >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

/** 检查当前是否已授予读取本地 .m3u/.m3u8 播单文件所需的权限。 */
fun hasLocalPlaylistPermission(context: Context): Boolean =
    context.checkSelfPermission(localPlaylistPermission()) == PackageManager.PERMISSION_GRANTED
