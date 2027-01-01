package dev.gyro.core.designsystem.component.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.edit

private const val PREFS_NAME = "gyro_notification_permission_prefs"
private const val KEY_HAS_REQUESTED_DOWNLOAD_NOTIFICATION = "has_requested_download_notification"

/**
 * Lightweight entry point for requesting notification permission (`POST_NOTIFICATIONS`, Android 13+) on demand.
 *
 * Called once on the first trigger/resume of downloads to avoid disturbing users at cold start and to avoid repeated prompts after a denial.
 */
fun interface NotificationPermissionRequester {
    fun requestIfNeeded()
}

fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

@Composable
fun rememberNotificationPermissionRequester(): NotificationPermissionRequester {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Even if denied, the download flow is not blocked; progress is still visible on the downloads page and in snackbars.
    }
    return remember(context, launcher) {
        NotificationPermissionRequester {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                return@NotificationPermissionRequester
            }
            if (hasNotificationPermission(context)) {
                return@NotificationPermissionRequester
            }
            val prefs = runCatching {
                (context.applicationContext ?: context)
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }.getOrNull() ?: return@NotificationPermissionRequester
            if (prefs.getBoolean(KEY_HAS_REQUESTED_DOWNLOAD_NOTIFICATION, false)) {
                return@NotificationPermissionRequester
            }
            prefs.edit { putBoolean(KEY_HAS_REQUESTED_DOWNLOAD_NOTIFICATION, true) }
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
