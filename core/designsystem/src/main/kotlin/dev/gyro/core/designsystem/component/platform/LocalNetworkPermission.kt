package dev.gyro.core.designsystem.component.platform
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Unified wrapper for requesting local network permission (`ACCESS_LOCAL_NETWORK`, Android 16+ local network protection).
 * The home remote sources entry and the editor's connection test / SMB scan share this single entry instead of each page owning a launcher.
 */
fun interface LocalNetworkPermissionRunner {
    /** Calls [onGranted] synchronously when granted (or when older versions need no permission); otherwise shows the system dialog and invokes one of the two callbacks. */
    operator fun invoke(onGranted: () -> Unit, onDenied: () -> Unit)
}

fun hasLocalNetworkPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_LOCAL_NETWORK,
        ) == PackageManager.PERMISSION_GRANTED

@Composable
fun rememberLocalNetworkPermissionRunner(): LocalNetworkPermissionRunner {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<Pair<() -> Unit, () -> Unit>?>(null) }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingAction
        pendingAction = null
        if (granted) {
            pending?.first?.invoke()
        } else {
            pending?.second?.invoke()
        }
    }
    return remember(launcher) {
        LocalNetworkPermissionRunner { onGranted, onDenied ->
            if (hasLocalNetworkPermission(context)) {
                onGranted()
            } else {
                pendingAction = onGranted to onDenied
                launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
        }
    }
}
