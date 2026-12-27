package dev.gyro.core.playback.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.storage.StorageBucketProvider
import dev.gyro.core.data.storage.clearDirectoryContents
import dev.gyro.core.data.storage.measureDirectoryUsage
import dev.gyro.core.model.CUSTOM_SHADERS_DIR_NAME
import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import dev.gyro.engine.api.PlayerEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Storage bucket provider for user-imported GLSL shaders (`filesDir/shaders/custom`).
 * Lives in `:core:domain` so clearing also resets active shaders on [PlayerEngine] without
 * coupling `:core:data` to `:core:engine-api`.
 */
@Singleton
class CustomShadersBucketProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val engine: PlayerEngine,
) : StorageBucketProvider {

    override val id: StorageBucketId = StorageBucketId.CUSTOM_SHADERS
    override val group: StorageBucketGroup = StorageBucketGroup.USER_DATA
    override val clearable: Boolean = true

    override suspend fun measure(): StorageBucketUsage = withContext(ioDispatcher) {
        val (bytes, count) = measureDirectoryUsage(File(context.filesDir, CUSTOM_SHADERS_DIR_NAME))
        StorageBucketUsage(
            id = id,
            group = group,
            bytes = bytes,
            itemCount = count,
            clearable = clearable,
        )
    }

    override suspend fun clear(): Long = withContext(ioDispatcher) {
        runCatching { engine.shaders.clearShaders() }
        clearDirectoryContents(File(context.filesDir, CUSTOM_SHADERS_DIR_NAME))
    }
}
