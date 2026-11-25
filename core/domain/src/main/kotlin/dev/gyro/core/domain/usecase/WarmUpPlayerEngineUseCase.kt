package dev.gyro.core.domain.usecase

import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.engine.api.PlayerEngine
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 后台无状态预加载播放器原生动态库（`libgyro_engine.so` / `libmpv.so`）。
 * 只做 `.so` 映射与重定位，不提前 `mpv_initialize()` 创建实例，从而既把冷启动百毫秒级
 * 加载成本挪出「首次进入播放页」转场，又彻底避免与 DataStore / `mpv.conf` 首帧配置竞态。
 */
class WarmUpPlayerEngineUseCase @Inject constructor(
    private val engine: PlayerEngine,
    @ApplicationScope private val scope: CoroutineScope,
) {
    operator fun invoke() {
        scope.launch { engine.preloadLibraries() }
    }
}
