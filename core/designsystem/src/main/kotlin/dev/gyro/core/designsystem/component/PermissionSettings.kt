package dev.gyro.core.designsystem.component

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MediaPermissionSnapshot(
    val granted: Boolean,
    val isPartial: Boolean,
)

data class MediaPermissionState(
    val snapshot: MediaPermissionSnapshot,
    val isPermanentlyDenied: Boolean,
)

internal interface MediaPermissionStorage {
    var hasRequested: Boolean
    var isPermanentlyDenied: Boolean
}

internal class SharedPrefsMediaPermissionStorage(
    private val prefs: SharedPreferences,
) : MediaPermissionStorage {
    override var hasRequested: Boolean
        get() = prefs.getBoolean(KEY_HAS_REQUESTED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HAS_REQUESTED, value).apply()
            notifyChanged()
        }

    override var isPermanentlyDenied: Boolean
        get() = prefs.getBoolean(KEY_PERMANENTLY_DENIED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PERMANENTLY_DENIED, value).apply()
            notifyChanged()
        }

    companion object {
        private const val PREFS_NAME = "gyro_media_permission_prefs"
        private const val KEY_HAS_REQUESTED = "has_requested_media_permission"
        private const val KEY_PERMANENTLY_DENIED = "permanently_denied_media_permission"

        private val _version = MutableStateFlow(0L)
        val version = _version.asStateFlow()

        private fun notifyChanged() {
            _version.value = _version.value + 1L
        }

        fun from(context: Context): SharedPrefsMediaPermissionStorage =
            SharedPrefsMediaPermissionStorage(
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            )
    }
}

internal data class PermissionRequestAttempt(
    val wasRequestedBefore: Boolean,
    val rationaleBefore: Boolean,
    val launchElapsedMs: Long,
)

internal data class PermissionRequestOutcome(
    val state: MediaPermissionState,
    val shouldOpenSettings: Boolean,
)

/**
 * 持久化管理媒体权限状态机：
 * 1. 同步「已授予 / 部分授权 / 拒绝一次 / 永久拒绝」状态，避免冷重启或切页后丢失永久拒绝标记；
 * 2. 区分首次弹窗被返回键取消（>=350ms 且 !wasRequestedBefore）与系统静默秒拒（<350ms 或已请求过），避免误跳设置；
 * 3. 在第 2 次拒绝变为永久拒绝时立即同步 UI 状态，不强行弹出设置打断用户。
 */
internal class MediaPermissionTracker(
    private val storage: MediaPermissionStorage,
) {
    fun readState(
        snapshot: MediaPermissionSnapshot,
        shouldShowRationale: Boolean,
    ): MediaPermissionState {
        if (snapshot.granted) {
            if (storage.hasRequested) storage.hasRequested = false
            if (storage.isPermanentlyDenied) storage.isPermanentlyDenied = false
            return MediaPermissionState(snapshot = snapshot, isPermanentlyDenied = false)
        }
        if (shouldShowRationale) {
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

@Stable
class MediaPermissionController internal constructor(
    val state: MediaPermissionState,
    private val onLaunchSystemPrompt: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onShowPartialSheet: () -> Unit,
) {
    /**
     * 根据当前授权状态自动分支：
     * - Android 14+ 部分授权：弹出增选 / 进设置抽屉；
     * - 永久拒绝（或已全量授权且设置了 [openSettingsWhenGranted]）：直达系统设置页；
     * - 其余情况：发起系统运行时权限请求弹窗。
     */
    fun requestOrManage(openSettingsWhenGranted: Boolean = true) {
        when {
            state.snapshot.isPartial -> onShowPartialSheet()
            state.isPermanentlyDenied || (openSettingsWhenGranted && state.snapshot.granted) -> onOpenSettings()
            else -> onLaunchSystemPrompt()
        }
    }

    fun launchSystemPrompt() = onLaunchSystemPrompt()

    fun openSettings() = onOpenSettings()
}

/**
 * 统一的本地媒体库权限控制器，供首页与「本地来源与目录管理」共用，
 * 保证权限状态、部分授权抽屉、持久化永久拒绝标记与设置页返回刷新保持一致。
 */
@Composable
fun rememberMediaPermissionController(
    onStateSynced: (
        state: MediaPermissionState,
        previousSnapshot: MediaPermissionSnapshot,
        returnedFromSettings: Boolean,
    ) -> Unit = { _, _, _ -> },
    onAfterPermissionPrompt: (
        state: MediaPermissionState,
        previousSnapshot: MediaPermissionSnapshot,
    ) -> Unit = { _, _ -> },
): MediaPermissionController {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val primaryPermission = remember { primaryMediaPermission() }
    val requiredPermissions = remember { requiredMediaPermissions() }
    val tracker = remember(context) {
        MediaPermissionTracker(SharedPrefsMediaPermissionStorage.from(context))
    }

    fun currentRationale(): Boolean {
        val activity = context.findActivity() ?: return false
        return ActivityCompat.shouldShowRequestPermissionRationale(activity, primaryPermission)
    }

    var currentState by remember(context) {
        mutableStateOf(
            tracker.readState(
                snapshot = readMediaPermission(context),
                shouldShowRationale = currentRationale(),
            )
        )
    }
    var pendingAttempt by remember { mutableStateOf<PermissionRequestAttempt?>(null) }
    var awaitingSettingsReturn by remember { mutableStateOf(false) }
    var showPartialPermissionSheet by remember { mutableStateOf(false) }

    val openSettingsAction = remember(context) {
        {
            awaitingSettingsReturn = true
            openAppPermissionSettings(context)
        }
    }

    val syncFromSystem: (Boolean) -> Unit = { checkSettingsFlag ->
        val prevSnapshot = currentState.snapshot
        val returningFromSettings = checkSettingsFlag && awaitingSettingsReturn
        if (returningFromSettings) {
            awaitingSettingsReturn = false
        }
        val nextState = tracker.readState(
            snapshot = readMediaPermission(context),
            shouldShowRationale = currentRationale(),
        )
        currentState = nextState
        onStateSynced(nextState, prevSnapshot, returningFromSettings)
    }

    val sharedVersion by SharedPrefsMediaPermissionStorage.version.collectAsState()
    LaunchedEffect(sharedVersion) {
        syncFromSystem(false)
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) {
                syncFromSystem(event == Lifecycle.Event.ON_RESUME)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val prevSnapshot = currentState.snapshot
        val attempt = pendingAttempt ?: PermissionRequestAttempt(
            wasRequestedBefore = true,
            rationaleBefore = false,
            launchElapsedMs = 0L,
        )
        pendingAttempt = null
        val outcome = tracker.resolveRequestResult(
            snapshot = readMediaPermission(context),
            rationaleAfter = currentRationale(),
            attempt = attempt,
            nowElapsedMs = SystemClock.elapsedRealtime(),
        )
        currentState = outcome.state
        onAfterPermissionPrompt(outcome.state, prevSnapshot)
        if (outcome.shouldOpenSettings) {
            openSettingsAction()
        }
    }

    val launchPromptAction = remember(permissionLauncher, requiredPermissions, tracker) {
        {
            pendingAttempt = tracker.beginRequest(
                shouldShowRationale = currentRationale(),
                nowElapsedMs = SystemClock.elapsedRealtime(),
            )
            permissionLauncher.launch(requiredPermissions)
        }
    }

    if (showPartialPermissionSheet) {
        PartialPermissionActionSheet(
            onSelectMore = launchPromptAction,
            onOpenSettings = openSettingsAction,
            onDismiss = { showPartialPermissionSheet = false },
        )
    }

    return remember(currentState, launchPromptAction, openSettingsAction) {
        MediaPermissionController(
            state = currentState,
            onLaunchSystemPrompt = launchPromptAction,
            onOpenSettings = openSettingsAction,
            onShowPartialSheet = { showPartialPermissionSheet = true },
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun primaryMediaPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

fun requiredMediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
    )
    else -> arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
    )
}

fun readMediaPermission(context: Context): MediaPermissionSnapshot {
    val hasFull = ContextCompat.checkSelfPermission(
        context,
        primaryMediaPermission(),
    ) == PackageManager.PERMISSION_GRANTED
    if (hasFull) {
        return MediaPermissionSnapshot(granted = true, isPartial = false)
    }
    val hasPartial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        ) == PackageManager.PERMISSION_GRANTED
    return MediaPermissionSnapshot(granted = hasPartial, isPartial = hasPartial)
}

/**
 * 尽量直达本应用的系统权限管理页（部分国产 ROM 支持），失败或受系统收紧限制时
 * 安全回落到标准「应用详情」页（[Settings.ACTION_APPLICATION_DETAILS_SETTINGS]）。
 */
fun openAppPermissionSettings(context: Context) {
    val candidates = buildList {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        if (manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco")) {
            add(
                Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    )
                    putExtra("extra_pkgname", context.packageName)
                }
            )
            add(
                Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.AppPermissionsEditorActivity",
                    )
                    putExtra("extra_pkgname", context.packageName)
                }
            )
        }
        add(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            )
        )
    }

    for (intent in candidates) {
        try {
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        } catch (_: Exception) {
            // ActivityNotFoundException / SecurityException 时尝试下一兜底方案
        }
    }
}

/**
 * Android 14+ 部分媒体访问授权管理抽屉：明确区分“增选视频”与“前往设置更改权限范围”。
 */
@Composable
fun PartialPermissionActionSheet(
    onSelectMore: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    MediaActionBottomSheet(
        title = stringResource(R.string.permission_partial_manage_title),
        subtitle = stringResource(R.string.home_partial_permission_desc),
        actions = listOf(
            MediaActionItem(
                label = stringResource(R.string.permission_partial_select_more),
                icon = GyroIcons.VideoLibrary,
                onClick = onSelectMore,
            ),
            MediaActionItem(
                label = stringResource(R.string.permission_partial_open_settings),
                icon = GyroIcons.Settings,
                onClick = onOpenSettings,
            ),
        ),
        onDismiss = onDismiss,
    )
}
