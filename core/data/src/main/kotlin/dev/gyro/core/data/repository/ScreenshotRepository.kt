package dev.gyro.core.data.repository

import android.graphics.Bitmap
import java.io.File

/**
 * Repository interface for persisting captured video frame screenshots.
 * Implementations must guarantee main-safety.
 */
interface ScreenshotRepository {
    suspend fun saveScreenshot(
        bitmap: Bitmap,
        mediaTitle: String,
        positionMs: Long,
    ): Boolean

    suspend fun saveScreenshotFile(
        sourceFile: File,
        mediaTitle: String,
        positionMs: Long,
        extension: String = "png",
        mimeType: String = "image/png",
    ): Boolean = false
}
