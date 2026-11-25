package dev.gyro.player

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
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

/** Standalone `standard`-mode host activity for external VIEW / SEND playback intents. */
@AndroidEntryPoint
class ExternalPlaybackActivity : ComponentActivity() {

    private val viewModel: ExternalPlaybackViewModel by viewModels()
    private var request: ExternalPlaybackRequest? = null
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

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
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

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this@ExternalPlaybackActivity,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            LaunchedEffect(playbackState) {
                if (playbackState == PlaybackState.ENDED &&
                    parsed.returnResult &&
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
                    PlayerScreen(
                        viewModel = playerViewModel,
                        currentUri = parsed.primaryUri,
                        onBack = {
                            finishWithResult(completed = false)
                        },
                        onOpenSettings = {
                            startActivity(Intent(this@ExternalPlaybackActivity, MainActivity::class.java))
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
        finish()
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
