package dev.gyro.feature.player

import android.graphics.Bitmap
import android.net.Uri
import dev.gyro.core.data.repository.ScreenshotRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.playback.session.PlaybackSession
import javax.inject.Inject

/**
 * Coordinates thumbnail extraction, poster artwork loading, and PNG screenshot capture/export
 * on behalf of [PlayerViewModel].
 */
class PlayerCaptureDelegate @Inject constructor(
    private val thumbnailRepository: ThumbnailRepository,
    private val screenshotRepository: ScreenshotRepository,
) {
    fun peekFilmstripThumbnail(activeUri: Uri?, timeMs: Long): Bitmap? =
        thumbnailRepository.peekThumbnail(activeUri, timeMs)

    suspend fun getFilmstripThumbnail(activeUri: Uri?, timeMs: Long): Bitmap? =
        thumbnailRepository.getThumbnail(activeUri, timeMs)

    fun canPreviewFrames(uri: Uri?): Boolean =
        thumbnailRepository.canExtractFrames(uri)

    suspend fun loadPosterBitmap(uri: Uri): Bitmap? =
        thumbnailRepository.getArtwork(uri, POSTER_WIDTH, POSTER_HEIGHT)

    suspend fun saveScreenshot(bitmap: Bitmap, mediaTitle: String, positionMs: Long): Boolean =
        screenshotRepository.saveScreenshot(bitmap, mediaTitle, positionMs)

    suspend fun captureNativeScreenshot(
        session: PlaybackSession,
        includeSubtitles: Boolean,
        mediaTitle: String,
        positionMs: Long,
    ): Boolean {
        val bitmap = session.captureScreenshot(includeSubtitles = includeSubtitles) ?: return false
        return try {
            screenshotRepository.saveScreenshot(
                bitmap = bitmap,
                mediaTitle = mediaTitle,
                positionMs = positionMs,
                format = Bitmap.CompressFormat.PNG,
                quality = 100,
            )
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val POSTER_WIDTH = 720
        const val POSTER_HEIGHT = 1280
    }
}
