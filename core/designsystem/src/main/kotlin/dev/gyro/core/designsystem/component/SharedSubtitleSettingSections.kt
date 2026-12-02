package dev.gyro.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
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
