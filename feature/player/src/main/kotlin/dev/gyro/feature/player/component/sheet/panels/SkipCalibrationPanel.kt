package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipScopeLevel
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState

/** 端点未设置时的哨兵值；用非空 Long 是为了让 rememberSaveable 能直接存。 */
private const val UNSET_MS = -1L

/**
 * 「跳过片头/片尾」标定页。
 *
 * 四个端点先落在本地草稿里，只有点保存才写库：拖动、反复标记都不产生写入，
 * 中途放弃则整份草稿丢弃，不会留下半个区间。
 */
@Composable
internal fun SkipCalibrationPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onDismiss: () -> Unit,
) {
    val existing = state.skipProfile
    val initialScope = existing?.level ?: defaultScope(state.skipCanUseSeriesScope)

    var scopeName by rememberSaveable { mutableStateOf(initialScope.name) }
    var introStart by rememberSaveable { mutableStateOf(existing?.intro?.startMs ?: UNSET_MS) }
    var introEnd by rememberSaveable { mutableStateOf(existing?.intro?.endMs ?: UNSET_MS) }
    var outroStart by rememberSaveable { mutableStateOf(existing?.outro?.startMs ?: UNSET_MS) }
    var outroEnd by rememberSaveable { mutableStateOf(existing?.outro?.endMs ?: UNSET_MS) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val scope = SkipScopeLevel.entries.firstOrNull { it.name == scopeName } ?: initialScope
    val intro = rangeOf(introStart, introEnd)
    val outro = rangeOf(outroStart, outroEnd)
    val dirty = scope != initialScope || intro != existing?.intro || outro != existing?.outro
    val canSave = dirty && (intro != null || outro != null || existing != null)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        // 自动跳过是模式开关，即时生效，不进草稿——它不改变标定本身。
        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.skip_auto_title),
                subtitle = stringResource(R.string.skip_auto_desc),
                checked = state.autoSkipIntroOutro,
                onCheckedChange = callbacks.onSetAutoSkipIntroOutro,
            )
        }

        if (state.skipCanUseSeriesScope) {
            ScopeCard(scope = scope, onSelect = { scopeName = it.name })
        }

        SegmentCard(
            title = stringResource(R.string.skip_intro_title),
            startMs = introStart,
            endMs = introEnd,
            positionMs = state.currentTimePosMs,
            onMarkStart = { introStart = it },
            onMarkEnd = { introEnd = it },
            onClear = {
                introStart = UNSET_MS
                introEnd = UNSET_MS
            },
        )

        SegmentCard(
            title = stringResource(R.string.skip_outro_title),
            startMs = outroStart,
            endMs = outroEnd,
            positionMs = state.currentTimePosMs,
            onMarkStart = { outroStart = it },
            onMarkEnd = { outroEnd = it },
            onClear = {
                outroStart = UNSET_MS
                outroEnd = UNSET_MS
            },
        )

        Text(
            text = stringResource(R.string.skip_mark_hint),
            style = GyroTypography.Caption,
            color = GyroColors.TextMuted,
            modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dirty) {
                Text(
                    text = stringResource(R.string.skip_unsaved),
                    style = GyroTypography.Caption,
                    color = GyroColors.AccentOrange,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            TextButton(onClick = { if (dirty) confirmDiscard = true else onDismiss() }) {
                Text(text = stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
            Button(
                onClick = {
                    if (intro == null && outro == null) {
                        callbacks.onClearSkipCalibration()
                    } else {
                        callbacks.onSaveSkipCalibration(scope, intro, outro)
                    }
                    onDismiss()
                },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = Color.White,
                ),
            ) {
                Text(text = stringResource(R.string.action_save), fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.skip_confirm_discard_title)) },
            text = { Text(stringResource(R.string.skip_confirm_discard_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        onDismiss()
                    },
                ) {
                    Text(text = stringResource(R.string.action_discard), color = GyroColors.AccentOrange)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(text = stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
                }
            },
            containerColor = GyroColors.PanelCardElevated,
        )
    }
}

@Composable
private fun ScopeCard(
    scope: SkipScopeLevel,
    onSelect: (SkipScopeLevel) -> Unit,
) {
    GyroSettingsGroup {
        GyroSectionHeader(
            title = stringResource(R.string.skip_scope_title),
            horizontalPadding = GyroDimens.ContentInset,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SkipScopeLevel.entries.forEach { level ->
                GyroChip(
                    label = stringResource(level.labelRes()),
                    selected = scope == level,
                    onClick = { onSelect(level) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SegmentCard(
    title: String,
    startMs: Long,
    endMs: Long,
    positionMs: Long,
    onMarkStart: (Long) -> Unit,
    onMarkEnd: (Long) -> Unit,
    onClear: () -> Unit,
) {
    val markable = positionMs > 0L
    GyroSettingsGroup {
        GyroSectionHeader(
            title = title,
            actionLabel = stringResource(R.string.action_clear),
            onActionClick = onClear,
            actionEnabled = startMs != UNSET_MS || endMs != UNSET_MS,
            horizontalPadding = GyroDimens.ContentInset,
            modifier = Modifier.padding(top = 8.dp),
        )
        EndpointRow(
            label = stringResource(R.string.skip_mark_start),
            valueMs = startMs,
            markable = markable,
            onMark = { onMarkStart(positionMs) },
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        EndpointRow(
            label = stringResource(R.string.skip_mark_end),
            valueMs = endMs,
            markable = markable,
            onMark = { onMarkEnd(positionMs) },
        )
    }
}

@Composable
private fun EndpointRow(
    label: String,
    valueMs: Long,
    markable: Boolean,
    onMark: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 动作本身就是标签：点它就是取当前位置，不需要再额外解释。
        TextButton(onClick = onMark, enabled = markable) {
            Text(
                text = label,
                style = GyroTypography.RowTitle,
                color = if (markable) GyroColors.PrimaryLight else GyroColors.TextMuted,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (valueMs == UNSET_MS) "—" else formatDuration(valueMs),
            style = GyroTypography.RowValue,
            fontWeight = FontWeight.Medium,
            color = if (valueMs == UNSET_MS) GyroColors.TextMuted else GyroColors.PrimaryLight,
        )
    }
}

private fun defaultScope(canUseSeries: Boolean): SkipScopeLevel =
    if (canUseSeries) SkipScopeLevel.SERIES else SkipScopeLevel.FILE

private fun rangeOf(startMs: Long, endMs: Long): SkipRange? {
    if (startMs == UNSET_MS || endMs == UNSET_MS) return null
    return SkipRange.of(startMs, endMs)
}

private fun SkipScopeLevel.labelRes(): Int = when (this) {
    SkipScopeLevel.SERIES -> R.string.skip_scope_series
    SkipScopeLevel.FILE -> R.string.skip_scope_file
}
