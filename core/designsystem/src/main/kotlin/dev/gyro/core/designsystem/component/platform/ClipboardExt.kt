package dev.gyro.core.designsystem.component.platform
import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

/** Writes plain text to the system clipboard. */
suspend fun Clipboard.setPlainText(text: String, label: String = "") {
    setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
}

/** Reads the first text segment from the system clipboard; returns `null` for an empty clipboard or non-text content. */
suspend fun Clipboard.readPlainText(): String? =
    getClipEntry()
        ?.clipData
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.text
        ?.toString()
