package dev.gyro.core.designsystem.component.platform
import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

/** 写入纯文本到系统剪贴板。 */
suspend fun Clipboard.setPlainText(text: String, label: String = "") {
    setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
}

/** 读取系统剪贴板中的首段文本；空剪贴板或非文本内容返回 `null`。 */
suspend fun Clipboard.readPlainText(): String? =
    getClipEntry()
        ?.clipData
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.text
        ?.toString()
