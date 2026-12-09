package dev.gyro.engine.media

import android.net.Uri
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.core.model.RemoteUri
import dev.gyro.engine.api.media.MediaItem

/**
 * 唯一的加载目标解析入口。
 *
 * 引擎的加载路径不该知道"这次是本地 content://、应用内远程协议，还是直链"——
 * 三种形态在这里收敛成一个 [ResolvedMediaSource]。新增来源类型只改这个类，
 * `MediaLoadCoordinator` 不再需要判断。
 */
internal class MediaTargetResolver(
    private val local: MediaResourceResolver,
    private val remote: RemoteMediaResolver?,
) {

    /** 该目标是否需要异步解析（本地描述符或远程凭据）；否则可以直链提交。 */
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
