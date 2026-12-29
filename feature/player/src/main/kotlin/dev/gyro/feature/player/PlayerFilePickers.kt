package dev.gyro.feature.player

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.launch

/**
 * Stable holder for SAF document/folder picker launchers used by [PlayerScreen] and [PlayerSheetsHost].
 */
@Stable
internal class PlayerFilePickers(
    val onImportCustomShader: () -> Unit,
    val onAddExternalSubtitle: () -> Unit,
    val onImportSubtitleFonts: () -> Unit,
    val onGrantSubtitleFolder: () -> Unit,
    val onAddExternalAudio: () -> Unit,
    val onOpenVideoFile: () -> Unit,
    val onPickDanmakuXml: () -> Unit = {},
    val onExportEmbeddedSubtitle: (preferAss: Boolean) -> Unit = {},
)

@Composable
internal fun rememberPlayerFilePickers(
    viewModel: PlayerViewModel,
    onShowNotice: (String) -> Unit = {},
): PlayerFilePickers {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val showNoticeState = rememberUpdatedState(onShowNotice)
    var pendingExportPreferAss by remember { mutableStateOf(false) }

    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val loaded = viewModel.addExternalSubtitleAndReport(uri)
                showNoticeState.value(
                    resources.getString(
                        if (loaded) {
                            dev.gyro.core.designsystem.R.string.sub_import_success
                        } else {
                            dev.gyro.core.designsystem.R.string.sub_import_failed
                        },
                    ),
                )
            }
        }
    }

    val subtitleFontPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val result = viewModel.importSubtitleFonts(uris)
                val skippedOrFailed = result.skippedCount + result.failedCount
                val message = when {
                    result.importedCount > 0 && skippedOrFailed > 0 -> resources.getString(
                        dev.gyro.core.designsystem.R.string.sub_fonts_import_partial_fmt,
                        result.importedCount,
                        skippedOrFailed,
                    )
                    result.importedCount > 0 -> resources.getString(
                        dev.gyro.core.designsystem.R.string.sub_fonts_import_success_fmt,
                        result.importedCount,
                    )
                    else -> resources.getString(
                        dev.gyro.core.designsystem.R.string.sub_fonts_import_none,
                    )
                }
                showNoticeState.value(message)
            }
        }
    }

    val subtitleFolderGrantLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            scope.launch {
                val loaded = viewModel.authorizeSubtitleFolderAndLoad(treeUri)
                if (loaded >= 0) {
                    val message = if (loaded > 0) {
                        resources.getString(
                            dev.gyro.core.designsystem.R.string.subtitle_auto_match_granted_loaded_fmt,
                            loaded,
                        )
                    } else {
                        resources.getString(
                            dev.gyro.core.designsystem.R.string.subtitle_auto_match_granted_empty,
                        )
                    }
                    showNoticeState.value(message)
                }
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let(viewModel::addExternalAudioTrack)
    }

    val danmakuXmlPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val count = viewModel.loadDanmakuXmlAndReport(uri)
                showNoticeState.value(
                    if (count >= 0) {
                        resources.getString(
                            dev.gyro.core.designsystem.R.string.danmaku_import_success_fmt,
                            count,
                        )
                    } else {
                        resources.getString(
                            dev.gyro.core.designsystem.R.string.danmaku_import_failed,
                        )
                    },
                )
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { viewModel.setSingleAndPlay(it) }
    }

    val embeddedSubtitleExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { targetUri: Uri? ->
        if (targetUri != null) {
            val preferAss = pendingExportPreferAss
            showNoticeState.value(
                resources.getString(dev.gyro.core.designsystem.R.string.sub_export_in_progress),
            )
            scope.launch {
                val result = viewModel.exportEmbeddedSubtitleToUri(
                    context = context,
                    targetUri = targetUri,
                    preferAss = preferAss,
                )
                showNoticeState.value(
                    when (result) {
                        is PlayerViewModel.EmbeddedSubtitleExportResult.Success -> resources.getString(
                            dev.gyro.core.designsystem.R.string.sub_export_success_fmt,
                            result.cueCount,
                        )
                        PlayerViewModel.EmbeddedSubtitleExportResult.Failed -> resources.getString(
                            dev.gyro.core.designsystem.R.string.sub_export_failed,
                        )
                    },
                )
            }
        }
    }

    val shaderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.importCustomShaders(uris) {
                showNoticeState.value(
                    resources.getString(dev.gyro.core.designsystem.R.string.shader_auto_switched_hw_plus),
                )
            }
        }
    }

    return remember(
        viewModel,
        shaderPicker,
        subtitlePicker,
        subtitleFontPicker,
        subtitleFolderGrantLauncher,
        audioPicker,
        danmakuXmlPicker,
        videoPicker,
        embeddedSubtitleExporter,
    ) {
        PlayerFilePickers(
            onImportCustomShader = { shaderPicker.launch(arrayOf("*/*")) },
            onAddExternalSubtitle = {
                subtitlePicker.launch(arrayOf("*/*"))
            },
            onImportSubtitleFonts = { subtitleFontPicker.launch(arrayOf("*/*")) },
            onGrantSubtitleFolder = {
                subtitleFolderGrantLauncher.launch(
                    viewModel.subtitleFolderCoverage.value.initialDocumentUri
                )
            },
            onAddExternalAudio = {
                audioPicker.launch(arrayOf("audio/*", "video/*", "application/*"))
            },
            onOpenVideoFile = { videoPicker.launch(arrayOf("video/*", "audio/*", "*/*")) },
            onPickDanmakuXml = {
                danmakuXmlPicker.launch(arrayOf("text/xml", "application/xml", "*/*"))
            },
            onExportEmbeddedSubtitle = { preferAss ->
                pendingExportPreferAss = preferAss
                embeddedSubtitleExporter.launch(
                    viewModel.suggestEmbeddedSubtitleExportFilename(preferAss),
                )
            },
        )
    }
}
