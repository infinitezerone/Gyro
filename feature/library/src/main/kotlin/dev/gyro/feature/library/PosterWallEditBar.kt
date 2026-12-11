package dev.gyro.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.WallGrouping
import dev.gyro.core.model.WallSection
import dev.gyro.core.model.WallSort

/**
 * 版式编辑面板。
 *
 * 只放**确定性**控件：列数、分组、排序、角标。这些都是立刻生效、可以预期结果的调节，
 * 覆盖"太挤了 / 顺序不对 / 角标碍眼"这类绝大多数诉求。自然语言生成是另一层，
 * 不在这里 —— 把两者平铺会让用户每次都去描述，结果反而不可控。
 *
 * [selectedSection] 为 null 时只显示全局的列数，并提示可以点某一栏单独调。
 */
@Composable
fun PosterWallEditBar(
    layout: PosterWallLayout,
    renderedSectionCount: Int,
    selectedSection: Int?,
    onColumnsChange: (Int) -> Unit,
    onSectionChange: (Int, WallSection) -> Unit,
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface
    val section = selectedSection?.let { layout.sections.getOrNull(it) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = GyroDimens.ContentInset,
                vertical = 14.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "版式",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = layout.summary(renderedSectionCount, selectedSection),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                GyroButton(
                    text = "取消",
                    onClick = onCancel,
                    style = GyroButtonStyle.Outlined,
                    height = 34.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                )
                GyroButton(
                    text = "保存",
                    onClick = onSave,
                    height = 34.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            ControlRow(label = "列数") {
                GyroSegmentedControl(
                    options = COLUMN_OPTIONS.map { it.toString() },
                    selectedIndex = COLUMN_OPTIONS.indexOf(layout.columns).coerceAtLeast(0),
                    onSelect = { onColumnsChange(COLUMN_OPTIONS[it]) },
                )
            }

            if (section == null) {
                Text(
                    text = "点一下某一栏，可以单独调整它",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = section.label(renderedSectionCount),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )

                ControlRow(label = "分组") {
                    GyroSegmentedControl(
                        options = GROUPING_LABELS,
                        selectedIndex = GROUPING_VALUES.indexOf(section.grouping).coerceAtLeast(0),
                        onSelect = { index ->
                            onSectionChange(
                                selectedSection,
                                section.copy(grouping = GROUPING_VALUES[index]),
                            )
                        },
                    )
                }

                ControlRow(label = "排序") {
                    GyroSegmentedControl(
                        options = SORT_LABELS,
                        selectedIndex = SORT_VALUES.indexOf(section.sort).coerceAtLeast(0),
                        onSelect = { index ->
                            onSectionChange(
                                selectedSection,
                                section.copy(sort = SORT_VALUES[index]),
                            )
                        },
                    )
                }

                GyroSwitchRow(
                    title = "显示时长角标",
                    checked = section.showDuration,
                    onCheckedChange = { checked ->
                        onSectionChange(selectedSection, section.copy(showDuration = checked))
                    },
                )
            }

            Text(
                text = "恢复默认版式",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clickableText(onReset),
            )
        }
    }
}

@Composable
private fun ControlRow(label: String, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(44.dp),
        )
        content()
    }
}

/** 版式的一句话摘要。栏数用**渲染**后的数量：`ByFolder` 下一个区块会显示成好几栏。 */
internal fun PosterWallLayout.summary(renderedSectionCount: Int, selectedSection: Int?): String {
    val count = renderedSectionCount.coerceAtLeast(1)
    val focus = when {
        selectedSection == null -> ""
        // 分组模式下用户点的只是同一份配置展开出来的一份，说"第 N 栏"会误导。
        sections.getOrNull(selectedSection)?.grouping == WallGrouping.ByFolder -> " · 按文件夹分组"
        else -> " · 正在调第 ${selectedSection + 1} 栏"
    }
    return "$columns 列 · $count 栏$focus"
}

/**
 * 面板标题。
 *
 * `ByFolder` 下用户点的某一栏只是同一份配置展开出来的一份，所以标题要说明"这条配置覆盖几栏"，
 * 而不是假装它是一个独立的区块。
 */
private fun WallSection.label(renderedSectionCount: Int): String {
    val heading = title
    return when {
        grouping == WallGrouping.ByFolder ->
            "按文件夹 · ${renderedSectionCount.coerceAtLeast(1)} 栏"
        !heading.isNullOrBlank() -> heading
        else -> "这一栏"
    }
}

private fun Modifier.clickableText(onClick: () -> Unit): Modifier =
    this.padding(vertical = 4.dp).clickable(onClick = onClick)

private val COLUMN_OPTIONS = listOf(2, 3, 4, 5)

private val GROUPING_VALUES = listOf(WallGrouping.All, WallGrouping.ByFolder)
private val GROUPING_LABELS = listOf("不分组", "按文件夹")

private val SORT_VALUES = listOf(WallSort.DateModifiedDesc, WallSort.NameAsc, WallSort.DurationDesc)
private val SORT_LABELS = listOf("时间", "名称", "时长")
