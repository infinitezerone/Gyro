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
     * Branches automatically on the current grant state:
     * - Android 14+ partial grant: open the partial-selection drawer / settings;
     * - permanently denied (or fully granted with [openSettingsWhenGranted]): go straight to system settings;
     * - otherwise: show the system runtime permission dialog.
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
 * Lightweight local media permission UI trigger:
 * state comes from the repository (SSOT); this only shows the system dialog, keeps the request context across configuration changes,
 * and renders the partial-grant drawer and the jump to system settings.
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
 * Opens this app's system permission management page directly where the OEM ROM supports it, and falls back safely to the standard
 * 'App details' page ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) on failure or tightened system restrictions.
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
            // Try the next fallback on ActivityNotFoundException / SecurityException
        }
    }
}

/** Android 14+ partial media access drawer: clearly separates 'select more videos' from 'change permission scope in settings'. */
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
