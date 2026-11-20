package dev.gyro.core.data.repository

import android.graphics.Bitmap
import android.net.Uri

/**
 * Repository interface for retrieving and caching video frame thumbnails and poster artwork.
 * Implementations must guarantee all suspend calls are main-safe.
 */
interface ThumbnailRepository {
    suspend fun getThumbnail(uri: Uri?, timeMs: Long): Bitmap?
    suspend fun getArtwork(uri: Uri?, width: Int = 720, height: Int = 1280): Bitmap? = null
    fun release()
}
