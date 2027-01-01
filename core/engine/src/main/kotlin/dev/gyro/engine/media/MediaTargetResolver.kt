package dev.gyro.engine.media

import android.net.Uri
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.core.model.RemoteUri
import dev.gyro.engine.api.media.MediaItem

/**
 * The single entry point for resolving load targets.
 *
 * The engine load path should not know whether this is a local content://, an in-app remote protocol, or a direct URL --
 * the three forms converge into one [ResolvedMediaSource] here. New source types only change this class,
 * and `MediaLoadCoordinator` no longer needs to branch.
 */
internal class MediaTargetResolver(
    private val local: MediaResourceResolver,
    private val remote: RemoteMediaResolver?,
) {

    /** Whether this target needs asynchronous resolution (local descriptor or remote credentials); otherwise it can be submitted directly. */
    fun needsResolution(effectiveUri: Uri?, target: String): Boolean =
        isContentTarget(effectiveUri, target) || isRemoteTarget(target)

    suspend fun resolve(
        item: MediaItem,
        target: String,
        effectiveUri: Uri?,
    ): ResolvedMediaSource {
        if (isContentTarget(effectiveUri, target)) {
            val resolvedItem = if (item.uri == null && effectiveUri != null) {
                item.copy(uri = effectiveUri)
            } else {
                item
            }
            return local.resolve(resolvedItem)
        }
        if (isRemoteTarget(target)) {
            val resolved = requireNotNull(remote).resolve(target)
            return ResolvedMediaSource(
                targetPathOrUri = resolved.targetUrl,
                perFileOptions = resolved.perFileOptions,
            )
        }
        return ResolvedMediaSource(target)
    }

    private fun isContentTarget(effectiveUri: Uri?, target: String): Boolean =
        effectiveUri?.scheme == "content" || target.startsWith("content://")

    private fun isRemoteTarget(target: String): Boolean =
        remote != null && RemoteUri.isRemoteUri(target)
}
