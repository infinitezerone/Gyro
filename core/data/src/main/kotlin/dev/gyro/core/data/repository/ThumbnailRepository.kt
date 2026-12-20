package dev.gyro.core.data.repository

import android.graphics.Bitmap
import android.net.Uri

/**
 * Repository interface for retrieving and caching video frame thumbnails and poster artwork.
 * Implementations must guarantee all suspend calls are main-safe.
 */
interface ThumbnailRepository {
    suspend fun getThumbnail(uri: Uri?, timeMs: Long): Bitmap?

    /**
     * Whether frames can be extracted at all for [uri].
     *
     * Only sources the retriever can open locally qualify: pointing it at a network target costs a
     * full index pass per call (measured at ~60s per frame) and still yielded null frames, so the UI
     * degrades the filmstrip to a time ruler instead of asking for something that cannot arrive.
     */
    fun canExtractFrames(uri: Uri?): Boolean {
        val scheme = uri?.scheme ?: return false
        return !isNetworkStreamScheme(scheme)
    }
    suspend fun getArtwork(uri: Uri?, width: Int = 720, height: Int = 1280): Bitmap? = null
    fun release()
}

/**
 * Schemes pointing at a remote media stream. Extracting a frame or poster from one requires
 * downloading the stream, so thumbnail/artwork pipelines must refuse them instead of letting
 * Coil's network fetcher pull the whole video through the image loader.
 */
internal fun isNetworkStreamScheme(scheme: String?): Boolean =
    scheme.equals("http", ignoreCase = true) ||
        scheme.equals("https", ignoreCase = true) ||
        scheme.equals("rtsp", ignoreCase = true) ||
        scheme.equals("rtmp", ignoreCase = true)
