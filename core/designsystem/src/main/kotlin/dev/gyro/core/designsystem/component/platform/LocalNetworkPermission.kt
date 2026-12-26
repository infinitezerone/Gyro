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
 * 统一的本地网络权限（`ACCESS_LOCAL_NETWORK`，Android 16+ 本地网络保护）申请包装。
 * 首页打开远程来源、编辑页测试连接 / SMB 扫描共用这一个入口，避免各页自带一套 launcher。
 */
fun interface LocalNetworkPermissionRunner {
    /** 已授权（或低版本无需权限）时同步执行 [onGranted]；否则弹系统窗，按结果二选一回调。 */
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
