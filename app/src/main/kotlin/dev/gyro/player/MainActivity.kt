package dev.gyro.player

import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.GyroSnackbarHost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import dev.gyro.core.navigation.Screen
import dev.gyro.core.navigation.isHomeDestination
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.permission.primaryMediaPermission
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheetHost
import dev.gyro.core.designsystem.component.chrome.GyroThemeRevealHost
import javax.inject.Inject
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.ThemeMode
import dev.gyro.player.external.ExternalPlaybackIntentParser
import dev.gyro.player.external.ExternalPlaybackRequest
import dev.gyro.player.navigation.GyroNavDisplay
import dev.gyro.player.navigation.rememberGyroAppState
import dev.gyro.player.service.DownloadNotifications
import dev.gyro.player.util.isSystemInDarkTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * Single-Activity host adhering to Now in Android architecture guidelines.
 * All feature logic, playback control, viewmodels, and playlist coordination are decentralized
 * into their respective screens.
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    /** A VIEW/SEND intent waiting to be loaded once the composition is ready. */
    private var externalRequest by mutableStateOf<ExternalPlaybackRequest?>(null)
    /** Pending navigation to Downloads triggered by tapping a download notification. */
    private var openDownloadsRequested by mutableStateOf(false)
    /** Pending navigation to AI subtitle settings triggered by tapping a model download notification. */
    private var openAiSubtitleSettingsRequested by mutableStateOf(false)

    private fun consumeIntent(intent: Intent?) {
        when (intent?.action) {
            DownloadNotifications.ACTION_OPEN_DOWNLOADS -> {
                openDownloadsRequested = true
                return
            }
            DownloadNotifications.ACTION_OPEN_AI_SUBTITLE_SETTINGS -> {
                openAiSubtitleSettingsRequested = true
                return
            }
        }
        ExternalPlaybackIntentParser.parse(intent)?.let { externalRequest = it }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }

    private val viewModel: MainActivityViewModel by viewModels()

    @Inject
    lateinit var mediaRepository: MediaRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cold start (process was dead) does not go through onNewIntent; skip on Activity
        // recreation (e.g. Dark Mode / font-scale change) so an old external intent is not replayed.
        if (savedInstanceState == null) {
            consumeIntent(intent)
        }
        var themeSettings by mutableStateOf(
            ThemeSettings(
                darkTheme = resources.configuration.isSystemInDarkTheme,
                dynamicColor = false,
            ),
        )
        applyEdgeToEdge(themeSettings.darkTheme)
        observeThemeSettings { themeSettings = it }
        configureDisplayCutout()

        setContent {
            MainActivityRoot(themeSettings = themeSettings)
        }
    }

    private fun observeThemeSettings(onThemeChanged: (ThemeSettings) -> Unit) {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    isSystemInDarkTheme(),
                    viewModel.uiState,
                ) { systemDark, uiState ->
                    val settings = (uiState as? MainActivityUiState.Success)?.settings
                    val darkTheme = when (settings?.themeMode ?: ThemeMode.SYSTEM) {
                        ThemeMode.SYSTEM -> systemDark
                        ThemeMode.LIGHT -> false
                        ThemeMode.DARK -> true
                    }
                    ThemeSettings(
                        darkTheme = darkTheme,
                        dynamicColor = settings?.dynamicColor ?: false,
                        expressiveUi = settings?.expressiveUi ?: false,
                    )
                }
                    .distinctUntilChanged()
                    .onEach(onThemeChanged)
                    .map { it.darkTheme }
                    .distinctUntilChanged()
                    .collect(::applyEdgeToEdge)
            }
        }
    }

    private fun configureDisplayCutout() {
        // Extend completely into display cutout (camera hole) in both portrait and landscape
        window.attributes.layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
    }

    @androidx.compose.runtime.Composable
    private fun MainActivityRoot(themeSettings: ThemeSettings) {
        val sessionInfo by viewModel.sessionInfo.collectAsStateWithLifecycle()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        val appState = rememberGyroAppState(
            initialSessionActive = sessionInfo.isActive,
            initialActiveUri = sessionInfo.activeUri,
            // The external request was parsed in onCreate/onNewIntent, before composition:
            // making the player the start destination skips the library entirely on this path.
            initialExternalUri = externalRequest?.primaryUri,
        )

        // A video handed to us by another app: load it and show the player, exactly like
        // tapping it in the library.
        LaunchedEffect(externalRequest) {
            val request = externalRequest ?: return@LaunchedEffect
            externalRequest = null
            appState.navigateToPlayer(request.primaryUri)
            viewModel.onExternalRequest(request) { resolvedUri ->
                appState.navigateToPlayer(resolvedUri)
            }
        }

        LaunchedEffect(openDownloadsRequested, uiState is MainActivityUiState.Success) {
            if (openDownloadsRequested && uiState is MainActivityUiState.Success) {
                openDownloadsRequested = false
                appState.navigateToDownloads()
            }
        }

        LaunchedEffect(openAiSubtitleSettingsRequested, uiState is MainActivityUiState.Success) {
            if (openAiSubtitleSettingsRequested && uiState is MainActivityUiState.Success) {
                openAiSubtitleSettingsRequested = false
                appState.navigateToAiSubtitleSettings()
            }
        }

        var wasSessionActive by remember { mutableStateOf(sessionInfo.isActive) }
        LaunchedEffect(sessionInfo.isActive) {
            if (wasSessionActive && !sessionInfo.isActive) {
                if (!appState.removePlayerScreens()) {
                    if (appState.startedFromExternalIntent) {
                        finishAndRemoveTask()
                    } else {
                        finish()
                    }
                }
            }
            wasSessionActive = sessionInfo.isActive
        }

        // Restoration guard only: a session that is active while no Player destination exists
        // (e.g. restored state that no longer shows the player) must not outlive its UI. Runtime
        // exits are detected by the player entry's disposal in GyroNavDisplay, which happens after
        // the pop transition instead of on its first frame.
        LaunchedEffect(Unit) {
            if (viewModel.sessionInfo.value.isActive && !appState.isPlayerOnStack) {
                viewModel.onPlayerDestinationRemoved()
            }
        }

        // Keep system bar icon contrast in sync with current theme whenever not inside the player
        // (the player forces light icons over its dark video canvas).
        LaunchedEffect(themeSettings.darkTheme, appState.isPlayerOnStack) {
            if (!appState.isPlayerOnStack) {
                applyEdgeToEdge(themeSettings.darkTheme)
            }
        }

        GyroThemeRevealHost(
            themeKey = themeSettings,
            isDark = themeSettings.darkTheme,
        ) {
            GyroTheme(
                darkTheme = themeSettings.darkTheme,
                dynamicColor = themeSettings.dynamicColor,
                expressive = themeSettings.expressiveUi,
            ) {
                GyroBottomSheetHost {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = GyroColors.Background
                        ) {
                            if (uiState is MainActivityUiState.Success) {
                                GyroNavDisplay(
                                    appState = appState,
                                    viewModel = viewModel,
                                    onFinish = {
                                        // Root-level Back on an external-start stack finishes the
                                        // Activity without popping the Player entry, so the entry's
                                        // disposal guard never fires and the session would survive
                                        // into the next launch. End it here explicitly; idempotent.
                                        viewModel.onPlayerDestinationRemoved()
                                        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                        }
                                        if (appState.startedFromExternalIntent) {
                                            finishAndRemoveTask()
                                        } else {
                                            finish()
                                        }
                                    },
                                    onPlayerExited = {
                                        viewModel.onPlayerDestinationRemoved()
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                        }
                        val isPlayerScreen = appState.currentScreen is Screen.Player
                        val snackbarBottomPadding = if (appState.currentScreen?.isHomeDestination == true) 84.dp else 16.dp
                        GyroSnackbarHost(
                            hostState = LocalSnackbarHostState.current,
                            isPlayerStyle = isPlayerScreen,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .imePadding()
                                .padding(bottom = snackbarBottomPadding),
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The lifecycle host drives permission re-checks, covering every resume path such as closing the
        // permission dialog or returning from system settings; it syncs the OS permission snapshot and rationale state, which every screen follows via MediaRepository.mediaPermission.
        mediaRepository.refreshMediaPermission(
            shouldShowRationale = ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                primaryMediaPermission(),
            ),
        )
    }

    private fun applyEdgeToEdge(darkTheme: Boolean) {
        val barStyle = if (darkTheme) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.handleAppStart()
    }

    override fun onStop() {
        super.onStop()
        viewModel.handleAppStop(isInPictureInPictureMode)
    }
}

private data class ThemeSettings(
    val darkTheme: Boolean,
    val dynamicColor: Boolean,
    val expressiveUi: Boolean = false,
)
