package dev.gyro.core.designsystem.component.platform
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.common.permission.primaryMediaPermission
import dev.gyro.core.common.permission.requiredMediaPermissions
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem

private val PermissionRequestAttemptSaver: Saver<PermissionRequestAttempt?, Any> = Saver(
    save = { attempt ->
        attempt?.let { listOf(it.wasRequestedBefore, it.rationaleBefore, it.launchElapsedMs) } ?: emptyList<Any>()
    },
    restore = { raw ->
        val list = raw as? List<*> ?: return@Saver null
        if (list.size != 3) return@Saver null
        PermissionRequestAttempt(
            wasRequestedBefore = list[0] as? Boolean ?: return@Saver null,
            rationaleBefore = list[1] as? Boolean ?: return@Saver null,
            launchElapsedMs = (list[2] as? Number)?.toLong() ?: return@Saver null,
        )
    },
)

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
 * 轻量级本地媒体权限 UI 触发器：
 * 状态统一来自仓库层（SSOT），此处只负责发起系统弹窗、保存配置变更期间的请求上下文、
 * 展示部分授权抽屉及跳转系统设置页。
 */
@Composable
fun rememberMediaPermissionController(
    state: MediaPermissionState,
    onBeginPrompt: (shouldShowRationale: Boolean, nowElapsedMs: Long) -> PermissionRequestAttempt,
    onResolvePrompt: (
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ) -> PermissionRequestOutcome,
    onReturnedFromSettings: () -> Unit = {},
): MediaPermissionController {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val primaryPermission = remember { primaryMediaPermission() }
    val requiredPermissions = remember { requiredMediaPermissions() }

    val currentOnBeginPrompt by rememberUpdatedState(onBeginPrompt)
    val currentOnResolvePrompt by rememberUpdatedState(onResolvePrompt)
    val currentOnReturnedFromSettings by rememberUpdatedState(onReturnedFromSettings)

    fun currentRationale(): Boolean {
        val activity = context.findActivity() ?: return false
        return ActivityCompat.shouldShowRequestPermissionRationale(activity, primaryPermission)
    }

    var pendingAttempt by rememberSaveable(stateSaver = PermissionRequestAttemptSaver) {
        mutableStateOf(null)
    }
    var awaitingSettingsReturn by rememberSaveable { mutableStateOf(false) }
    var showPartialPermissionSheet by remember { mutableStateOf(false) }

    val openSettingsAction = remember(context) {
        {
            awaitingSettingsReturn = true
            openAppPermissionSettings(context)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingSettingsReturn) {
                awaitingSettingsReturn = false
                currentOnReturnedFromSettings()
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
        val attempt = pendingAttempt ?: PermissionRequestAttempt(
            wasRequestedBefore = true,
            rationaleBefore = false,
            launchElapsedMs = 0L,
        )
        pendingAttempt = null
        val outcome = currentOnResolvePrompt(
            attempt,
            currentRationale(),
            SystemClock.elapsedRealtime(),
        )
        if (outcome.shouldOpenSettings) {
            openSettingsAction()
        }
    }

    val launchPromptAction = remember(permissionLauncher, requiredPermissions, context) {
        {
            pendingAttempt = currentOnBeginPrompt(
                currentRationale(),
                SystemClock.elapsedRealtime(),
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

    return remember(state, launchPromptAction, openSettingsAction) {
        MediaPermissionController(
            state = state,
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
