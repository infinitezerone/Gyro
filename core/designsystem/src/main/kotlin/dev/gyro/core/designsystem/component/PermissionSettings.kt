package dev.gyro.core.designsystem.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons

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
