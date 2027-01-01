package dev.gyro.core.data.repository

import android.graphics.Bitmap
import android.net.Uri

/**
 * Repository interface for retrieving and caching video frame thumbnails and poster artwork.
 * Implementations must guarantee all suspend calls are main-safe.
 */
interface ThumbnailRepository {
    /**
     * Synchronous O(1) memory-cache lookup with no disk or decoder I/O, or `null` on a miss.
     * Lets UI filmstrip cards render cached frames immediately without launching a coroutine.
     */
    fun peekThumbnail(uri: Uri?, timeMs: Long): Bitmap? = null

    suspend fun getThumbnail(uri: Uri?, timeMs: Long): Bitmap?

    /**
     * Whether frames can be extracted at all for [uri].
     *
     * Only sources the retriever can open locally qualify: pointing it at a network target costs a
     * full index pass per call (measured at ~60s per frame) and still yielded null frames, so the UI
     * degrades the filmstrip to a time ruler instead of asking for something that cannot arrive.
     */
    fun canExtractFrames(uri: Uri?): Boolean = isLocalThumbnailUri(uri)
    suspend fun getArtwork(uri: Uri?, width: Int = 720, height: Int = 1280): Bitmap? = null

    /**
     * Resolves a poster for an online stream. When [posterUrl] is an http(s) image URL it is loaded
     * through the bounded remote image loader under the shared stream poster cache key; otherwise
     * only an already-cached stream poster is read (never the video stream URL over the network).
     */
    suspend fun getStreamArtwork(
        streamUri: String?,
        posterUrl: String? = null,
        headers: Map<String, String> = emptyMap(),
        width: Int = 720,
        height: Int = 1280,
    ): Bitmap? = null
    fun release()
}

/**
 * Schemes whose frames can be read locally by MediaMetadataRetriever / the video decoder. Anything
 * else (http(s) streams, remote-source schemes, etc.) has no locally decodable frame: handing such
 * a URI to Coil lets its network fetcher pull the whole video through the image pipeline.
 */
private val LOCAL_THUMBNAIL_SCHEMES: Set<String> = setOf(
    "content",
    "file",
    "android.resource",
    "asset",
)

internal fun isLocalThumbnailScheme(scheme: String?): Boolean =
    scheme != null && scheme.lowercase() in LOCAL_THUMBNAIL_SCHEMES

internal fun isLocalThumbnailUri(uri: Uri?): Boolean {
    if (uri == null) return false
    val scheme = uri.scheme ?: return uri.path?.startsWith("/") == true
    return isLocalThumbnailScheme(scheme)
}
