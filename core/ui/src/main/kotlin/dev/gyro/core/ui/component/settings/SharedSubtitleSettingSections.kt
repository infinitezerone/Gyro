package dev.gyro.core.ui.component.settings

import dev.gyro.core.designsystem.component.settings.GyroChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO

/**
 * 全局设置与播放页抽屉共用的字幕字符编码清单与显示文案。
 */
val GyroSubtitleCodepageOptions: List<Pair<String, Int>> = listOf(
    SUBTITLE_CODEPAGE_AUTO to R.string.sub_codepage_auto,
    "utf-8" to R.string.sub_codepage_utf8,
    "gb18030" to R.string.sub_codepage_gb18030,
    "big5" to R.string.sub_codepage_big5,
    "shift-jis" to R.string.sub_codepage_shift_jis,
    "euc-kr" to R.string.sub_codepage_euc_kr,
)

@Composable
fun gyroSubtitleCodepageLabel(codepage: String): String = when (codepage.trim().lowercase()) {
    "", SUBTITLE_CODEPAGE_AUTO -> stringResource(R.string.sub_codepage_auto)
    "utf-8", "utf8" -> stringResource(R.string.sub_codepage_utf8)
    "gb18030", "gbk", "gb2312" -> stringResource(R.string.sub_codepage_gb18030)
    "big5" -> stringResource(R.string.sub_codepage_big5)
    "shift-jis", "sjis" -> stringResource(R.string.sub_codepage_shift_jis)
    "euc-kr" -> stringResource(R.string.sub_codepage_euc_kr)
    else -> codepage.trim().uppercase()
}

/**
 * 全局设置与播放页抽屉共用的字幕字符编码 3×2 网格选择器。
 */
@Composable
fun SubtitleCodepageGrid(
    selectedCodepage: String,
    onSelectCodepage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GyroSubtitleCodepageOptions.chunked(3).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEach { (codepage, labelRes) ->
                    GyroChip(
                        label = stringResource(labelRes),
                        selected = selectedCodepage.equals(codepage, ignoreCase = true),
                        onClick = { onSelectCodepage(codepage) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
