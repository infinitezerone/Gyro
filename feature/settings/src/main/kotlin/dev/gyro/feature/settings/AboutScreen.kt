package dev.gyro.feature.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.SnackbarKind
import dev.gyro.core.designsystem.component.setPlainText
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.launch

@Composable
fun AboutScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    onNavigateToDebugMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val engineCoreInfo by viewModel.engineCoreInfo.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()

    val openUrl: (String) -> Unit = { url ->
        if (!openExternalUrl(context, url)) {
            coroutineScope.launch {
                snackbarHostState.showTransient(
                    resources.getString(R.string.diagnostics_no_browser_toast),
                    SnackbarKind.ERROR,
                )
            }
        }
    }

    AboutContent(
        settings = settings,
        engineCoreInfo = engineCoreInfo,
        appVersionName = viewModel.appVersionName,
        aiSubtitlesEnabled = viewModel.aiSubtitlesEnabled,
        onBack = onBack,
        onNavigateToDiagnostics = onNavigateToDiagnostics,
        onNavigateToDebugMenu = onNavigateToDebugMenu,
        onOpenUrl = openUrl,
        onUpdateDeveloperOptionsEnabled = { viewModel.setDeveloperOptionsEnabled(it) },
        modifier = modifier,
    )
}

@Composable
fun AboutContent(
    settings: UserSettings,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    engineCoreInfo: EngineCoreInfo = EngineCoreInfo(),
    appVersionName: String = "",
    aiSubtitlesEnabled: Boolean = false,
    onNavigateToDiagnostics: () -> Unit = {},
    onNavigateToDebugMenu: () -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    onUpdateDeveloperOptionsEnabled: (Boolean) -> Unit = {},
) {
    var versionTapCount by remember { mutableIntStateOf(0) }
    var lastVersionTapMs by remember { mutableLongStateOf(0L) }
    val snackbarHostState = LocalSnackbarHostState.current
    val clipboard = LocalClipboard.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()

    val primaryAbi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty() }
    val editionLabel = stringResource(
        if (aiSubtitlesEnabled) R.string.about_edition_ai else R.string.about_edition_standard,
    )
    val versionLabel = appVersionName.ifBlank { stringResource(R.string.common_unknown) }
    val configuredLabel = when (settings.renderBackendMode) {
        RenderBackendMode.GPU -> stringResource(R.string.settings_engine_render_backend_gpu)
        RenderBackendMode.GPU_NEXT -> stringResource(R.string.settings_engine_render_backend_gpu_next)
    }
    val engineCoreVersionLabel = if (engineCoreInfo.mpvVersion.isNotBlank()) {
        "mpv ${engineCoreInfo.mpvVersion}"
    } else {
        "mpv"
    }
    val copySummary = remember(versionLabel, editionLabel, primaryAbi, engineCoreVersionLabel, configuredLabel) {
        buildVersionClipboardSummary(
            versionLabel = versionLabel,
            editionLabel = editionLabel,
            primaryAbi = primaryAbi,
            engineCoreSummary = "$engineCoreVersionLabel ($configuredLabel)",
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.about_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(ABOUT_SECTION_GAP),
        ) {
            item(key = "hero") {
                AboutHeroHeader(
                    editionLabel = editionLabel,
                    abiLabel = primaryAbi.takeIf { it.isNotBlank() },
                )
            }

            item(key = "build_and_feedback") {
                GyroSettingsGroup {
                    AboutCardRow(
                        icon = GyroIcons.Info,
                        title = stringResource(R.string.settings_app_version),
                        subtitle = versionLabel,
                        trailingIcon = GyroIcons.ContentCopy,
                        onClick = {
                            coroutineScope.launch {
                                clipboard.setPlainText(copySummary, label = "Gyro Version Info")
                            }
                            if (settings.developerOptionsEnabled) {
                                coroutineScope.launch {
                                    snackbarHostState.showTransient(
                                        resources.getString(R.string.about_version_copied_toast),
                                        SnackbarKind.CONFIRM,
                                    )
                                }
                                return@AboutCardRow
                            }
                            val now = SystemClock.elapsedRealtime()
                            val next = if (now - lastVersionTapMs <= DEBUG_MENU_TAP_WINDOW_MS) {
                                versionTapCount + 1
                            } else {
                                1
                            }
                            lastVersionTapMs = now
                            if (next >= DEBUG_MENU_UNLOCK_TAPS) {
                                versionTapCount = 0
                                onUpdateDeveloperOptionsEnabled(true)
                                coroutineScope.launch {
                                    snackbarHostState.showTransient(
                                        resources.getString(R.string.settings_debug_menu_unlocked_toast),
                                        SnackbarKind.CONFIRM,
                                    )
                                }
                            } else {
                                versionTapCount = next
                                val message = if (next == 1) {
                                    resources.getString(R.string.about_version_copied_toast)
                                } else {
                                    resources.getString(
                                        R.string.settings_debug_menu_remaining_taps_fmt,
                                        DEBUG_MENU_UNLOCK_TAPS - next,
                                    )
                                }
                                coroutineScope.launch {
                                    snackbarHostState.showTransient(message, SnackbarKind.CONFIRM)
                                }
                            }
                        },
                    )
                    AboutCardDivider()
                    AboutCardRow(
                        icon = GyroIcons.Movie,
                        title = stringResource(R.string.settings_engine_core),
                        subtitle = engineCoreVersionLabel,
                        trailingContent = {
                            AboutMetaChip(
                                text = configuredLabel,
                                containerColor = GyroColors.PanelTrack,
                            )
                        },
                    )
                    AboutCardDivider()
                    AboutCardRow(
                        icon = GyroIcons.ArrowDownward,
                        title = stringResource(R.string.about_releases),
                        subtitle = stringResource(R.string.about_releases_subtitle),
                        trailingIcon = GyroIcons.OpenInNew,
                        onClick = { onOpenUrl(GYRO_RELEASES_URL) },
                    )
                    AboutCardDivider()
                    AboutCardRow(
                        icon = GyroIcons.Help,
                        title = stringResource(R.string.settings_diagnostics),
                        trailingIcon = GyroIcons.ChevronRight,
                        onClick = onNavigateToDiagnostics,
                    )
                    if (settings.developerOptionsEnabled) {
                        AboutCardDivider()
                        AboutCardRow(
                            icon = GyroIcons.Tune,
                            title = stringResource(R.string.settings_debug_menu_title),
                            trailingIcon = GyroIcons.ChevronRight,
                            onClick = onNavigateToDebugMenu,
                        )
                    }
                }
            }

            item(key = "open_source") {
                GyroSettingsGroup {
                    AboutCardRow(
                        icon = GyroIcons.Globe,
                        title = stringResource(R.string.about_source_code),
                        subtitle = GYRO_REPO_SLUG,
                        trailingIcon = GyroIcons.OpenInNew,
                        onClick = { onOpenUrl(GYRO_REPO_URL) },
                    )
                    AboutCardDivider()
                    AboutCardRow(
                        icon = GyroIcons.Info,
                        title = stringResource(R.string.about_license),
                        subtitle = GYRO_LICENSE_NAME,
                        trailingIcon = GyroIcons.OpenInNew,
                        onClick = { onOpenUrl(GYRO_LICENSE_URL) },
                    )
                }
            }

            item(key = "footer") {
                Text(
                    text = stringResource(R.string.about_copyright),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 20.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutHeroHeader(
    editionLabel: String,
    abiLabel: String?,
    modifier: Modifier = Modifier,
) {
    val purpleGlow = Color(0xFF8F72CC)
    val mintGlow = Color(0xFF34D399)
    val glowAlpha = if (GyroColors.IsDark) 0.16f else 0.11f

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val radius = minOf(size.height * 0.42f, size.width * 0.34f)
            drawGlow(
                color = purpleGlow.copy(alpha = glowAlpha),
                center = Offset(size.width * 0.42f, size.height * 0.36f),
                radius = radius,
            )
            drawGlow(
                color = mintGlow.copy(alpha = glowAlpha * 0.8f),
                center = Offset(size.width * 0.59f, size.height * 0.46f),
                radius = radius * 0.9f,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GyroBrandMark(size = 80.dp)
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Gyro",
                style = GyroTypography.DisplayTitle,
                color = GyroColors.TextPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.about_tagline),
                style = GyroTypography.Body,
                color = GyroColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AboutMetaChip(text = editionLabel, emphasized = true)
                if (abiLabel != null) {
                    AboutMetaChip(text = abiLabel)
                }
            }
        }
    }
}

@Composable
private fun AboutMetaChip(
    text: String,
    emphasized: Boolean = false,
    containerColor: Color? = null,
) {
    val resolvedContainer = containerColor ?: if (emphasized && !GyroColors.IsMonochrome) {
        GyroColors.AccentGreenContainer.copy(alpha = 0.7f)
    } else {
        GyroColors.PanelCard
    }
    val contentColor = if (emphasized && !GyroColors.IsMonochrome) {
        GyroColors.AccentGreenStrong
    } else {
        GyroColors.TextSecondary
    }
    Surface(
        shape = GyroShapes.Badge,
        color = resolvedContainer,
    ) {
        Text(
            text = text,
            style = GyroTypography.Subtitle,
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun AboutCardDivider() {
    GyroGroupDivider(insetStart = ABOUT_DIVIDER_INSET, insetEnd = ABOUT_ROW_HORIZONTAL_PADDING)
}

@Composable
private fun AboutCardRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingIcon: ImageVector? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val minHeight = if (subtitle.isNullOrBlank()) 58.dp else 66.dp
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = ABOUT_ROW_HORIZONTAL_PADDING, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = GyroColors.TextSecondary,
            modifier = Modifier.size(ABOUT_ICON_SIZE),
        )
        Spacer(modifier = Modifier.width(ABOUT_ICON_GAP))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style = GyroTypography.CardTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = GyroTypography.Body,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingContent != null) {
            Spacer(modifier = Modifier.width(12.dp))
            trailingContent()
        } else if (trailingIcon != null) {
            val trailingSize = if (trailingIcon == GyroIcons.ChevronRight) {
                GyroDimens.Chevron
            } else {
                GyroDimens.IconInline
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(trailingSize),
            )
        }
    }
}

private fun DrawScope.drawGlow(color: Color, center: Offset, radius: Float) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color, Color.Transparent),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

@Composable
private fun GyroBrandMark(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(size * 0.24f)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Color.Transparent),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            drawRoundRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF3B2E5E),
                        0.58f to Color(0xFF231B3A),
                        1.0f to Color(0xFF120E1D),
                    ),
                    center = Offset(w * 0.50f, h * 0.46f),
                    radius = w * 0.58f,
                ),
                cornerRadius = CornerRadius(w * 0.24f, h * 0.24f),
                size = Size(w, h),
            )
            val ringRadius = w * 0.315f
            val ringStroke = w * 0.105f
            drawCircle(
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFC4B0F0),
                        0.48f to Color(0xFF8F72CC),
                        1.0f to Color(0xFF6B4FA8),
                    ),
                    start = Offset(w * 0.22f, h * 0.22f),
                    end = Offset(w * 0.78f, h * 0.78f),
                ),
                radius = ringRadius,
                center = Offset(w * 0.5f, h * 0.5f),
                style = Stroke(width = ringStroke),
            )
            val playPath = Path().apply {
                moveTo(w * 0.45f, h * 0.39f)
                lineTo(w * 0.64f, h * 0.50f)
                lineTo(w * 0.45f, h * 0.61f)
                close()
            }
            val playBrush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to Color(0xFF4AE3AA),
                    0.55f to Color(0xFF34D399),
                    1.0f to Color(0xFF10B981),
                ),
                start = Offset(w * 0.46f, h * 0.40f),
                end = Offset(w * 0.63f, h * 0.60f),
            )
            drawPath(
                path = playPath,
                brush = playBrush,
            )
            drawPath(
                path = playPath,
                brush = playBrush,
                style = Stroke(
                    width = w * 0.045f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

private fun buildVersionClipboardSummary(
    versionLabel: String,
    editionLabel: String,
    primaryAbi: String,
    engineCoreSummary: String,
): String = buildString {
    append("Gyro ")
    append(versionLabel)
    append(" (")
    append(editionLabel)
    if (primaryAbi.isNotBlank()) {
        append(", ")
        append(primaryAbi)
    }
    appendLine(")")
    appendLine("Engine: $engineCoreSummary")
    append("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
}

private fun openExternalUrl(context: Context, url: String): Boolean =
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.isSuccess

private val ABOUT_SECTION_GAP = 16.dp
private val ABOUT_ROW_HORIZONTAL_PADDING = 18.dp
private val ABOUT_ICON_SIZE = GyroDimens.IconLeading
private val ABOUT_ICON_GAP = 16.dp
private val ABOUT_DIVIDER_INSET = ABOUT_ROW_HORIZONTAL_PADDING + ABOUT_ICON_SIZE + ABOUT_ICON_GAP

private const val DEBUG_MENU_UNLOCK_TAPS = 3
private const val DEBUG_MENU_TAP_WINDOW_MS = 1_500L
private const val GYRO_REPO_SLUG = "infinitezerone/Gyro"
private const val GYRO_REPO_URL = "https://github.com/infinitezerone/Gyro"
private const val GYRO_RELEASES_URL = "https://github.com/infinitezerone/Gyro/releases"
private const val GYRO_LICENSE_URL = "https://github.com/infinitezerone/Gyro/blob/master/LICENSE"
private const val GYRO_LICENSE_NAME = "GPL-3.0"
