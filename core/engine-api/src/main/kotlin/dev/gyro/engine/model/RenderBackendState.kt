package dev.gyro.engine.model

import dev.gyro.core.model.RenderBackendMode

/**
 * 一次渲染后端创建尝试的失败事实。
 *
 * 错误码与"尝试的是哪一档"必须成对出现：UI 要靠 [attempted] 判断还有没有有意义的补救动作
 * （只有显式 `gpu-next` 失败才存在"切换到 gpu"），而不是回头去读持久化配置——那份配置可能
 * 已经从产生这次失败时的值改过了。
 */
data class RenderBackendFailure(
    val errorCode: Int,
    val attempted: RenderBackendMode,
)

/**
 * 渲染后端的完整事实快照。
 *
 * 这是全应用唯一的"后端真相"：其它地方（`EngineCoreInfo.activeRenderBackend`、播放快照里的
 * 同名字段、UI 的提示状态）都只是它的派生视图。分成多个独立 StateFlow 时，任何一次写入遗漏
 * 或读取顺序错乱都会让副本对不上，而"对不上"的表现是黑屏，不是异常。
 */
data class RenderBackendState(
    /** 当前真正建成的后端。 */
    val active: RenderBackendMode = RenderBackendMode.GPU,
    /** 创建失败时的事实；`null` 表示没有待处理失败。 */
    val failure: RenderBackendFailure? = null,
    /** 自动档本次回退为 gpu（仅提示，不代表失败）。 */
    val fellBack: Boolean = false,
)
