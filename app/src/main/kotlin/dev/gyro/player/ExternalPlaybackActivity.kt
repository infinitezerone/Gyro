package dev.gyro.player

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.ThemeMode
import dev.gyro.engine.model.PlaybackState
import dev.gyro.feature.player.PlayerScreen
import dev.gyro.feature.player.PlayerViewModel
import dev.gyro.player.external.ExternalPlaybackIntentParser
import dev.gyro.player.external.ExternalPlaybackRequest

/** Single-instance (`singleTask`) host for external VIEW / SEND playback intents. */
@AndroidEntryPoint
class ExternalPlaybackActivity : ComponentActivity() {

    private val viewModel: ExternalPlaybackViewModel by viewModels()

    // Compose 读取这个状态。singleTask 下第二次 VIEW intent 会走 onNewIntent 换片，
    // 若捕获 onCreate 的局部变量，UI 与退出结果会继续沿用第一个请求的 returnResult。
    private var request by mutableStateOf<ExternalPlaybackRequest?>(null)
    private var resultCommitted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val parsed = ExternalPlaybackIntentParser.parse(intent)
        if (parsed == null) {
            Log.w(TAG, "onCreate: missing playable URI in action=${intent?.action}")
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        request = parsed
        viewModel.initialize(parsed)

        val initialSystemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdge(
            statusBarStyle = if (initialSystemDark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            },
            navigationBarStyle = if (initialSystemDark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            },
        )
        window.attributes.layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
            val isSystemDark = isSystemInDarkTheme()
            val isDark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                )
                onDispose {}
            }

            LaunchedEffect(playbackState, request) {
                val host = request ?: return@LaunchedEffect
                if (playbackState == PlaybackState.ENDED &&
                    host.returnResult &&
                    !viewModel.canAutoAdvanceNext
                ) {
                    finishWithResult(completed = true)
                }
            }

            val playerViewModel: PlayerViewModel = hiltViewModel()

            GyroTheme(darkTheme = isDark) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = GyroColors.Background,
                ) {
                    BackHandler {
                        finishWithResult(completed = false)
                    }
                    PlayerScreen(
                        viewModel = playerViewModel,
                        currentUri = request?.primaryUri,
                        onBack = {
                            finishWithResult(completed = false)
                        },
                        onOpenSettings = {
                            // 主应用有自己的 affinity task。不带 NEW_TASK 的话，MainActivity 会被
                            // 压进外部播放的空 affinity task：host 结束时 task 不空、卡片残留在
                            // recents，launcher 图标也因找不到主 task 而新建重复实例。
                            startActivity(
                                Intent(this@ExternalPlaybackActivity, MainActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    private fun finishWithResult(completed: Boolean) {
        if (resultCommitted) return
        resultCommitted = true
        val activeRequest = request
        val (positionMs, durationMs) = viewModel.snapshotResultTiming(completed)
        if (activeRequest?.returnResult == true) {
            setResult(
                RESULT_OK,
                ExternalPlaybackIntentParser.buildResultIntent(
                    completed = completed,
                    positionMs = positionMs,
                    durationMs = durationMs,
                ),
            )
        }
        viewModel.endExternalSession()
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        // host 是空 affinity task 的唯一住客：移除 task 让 recents 卡片随退出一起消失，
        // 而不是每次外部打开都留下一张死卡片。
        finishAndRemoveTask()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val parsed = ExternalPlaybackIntentParser.parse(intent) ?: return
        // 新一轮结果周期：上一个请求若已回传过结果，这里必须复位。
        resultCommitted = false
        request = parsed
        viewModel.initialize(parsed, replace = true)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isFinishing) {
            viewModel.handleAppStop(isInPictureInPictureMode)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            viewModel.endExternalSession()
        }
    }

    private companion object {
        const val TAG = "ExternalPlayback"
    }
}
