package dev.gyro.core.domain.usecase

import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.engine.api.PlayerEngine
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 预热播放引擎 native 核心（libmpv 加载 + context 创建，约百毫秒级）。
 * 供宿主在首页空闲时调用，把这笔一次性成本挪出「首次进入播放页」的导航转场瞬间。
 * 在 [ApplicationScope] 后台执行；幂等，引擎已初始化（含正在播放）时为 no-op。
 */
class WarmUpPlayerEngineUseCase @Inject constructor(
    private val engine: PlayerEngine,
    @ApplicationScope private val scope: CoroutineScope,
) {
    operator fun invoke() {
        scope.launch { engine.warmUp() }
    }
}
