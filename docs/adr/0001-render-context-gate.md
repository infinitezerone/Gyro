# ADR 0001：首次加载等待渲染上下文就绪

- 状态：Accepted
- 日期：2026-12-05
- 触发：2026-12 渲染管线审查（提交 `f264aeaa`）

## 背景

`AttachSurface` 只是把命令投递到渲染线程，`mpv_render_context` 的创建是异步的（`gpu-next` 实测 20ms 以上）。mpv 的 render API 要求 vo 初始化时 context 已经存在；在这个窗口内下发 `loadfile` 会让 vo 初始化失败，mpv 再通过 rearm 重试一次——用户看到的就是进入播放页时的那一下黑。

## 决策

1. 第一次加载必须等 `mpv_render_context` 建成、或确认创建失败之后，才下发 `loadfile`。
2. 就绪信号来自 native 的 `RENDER_BACKEND` 事件：成功与失败都会发送；attach 时先做一次 level 查询，避免事件先于等待建立而丢失。
3. 创建失败同样放行：让 mpv 把真实错误报给 UI，而不是把播放卡在等待里。
4. 设 600ms 超时兜底：信号丢失时宁可退回旧行为，也不让加载队列永久挂起。
5. 等待状态的生命周期绑定一次 surface attachment，不绑定引擎会话：surface 脱离、stop、release 都必须复位。

## 后果

- 正面：消除首帧 vo 初始化失败导致的黑帧与 rearm 重试；事件丢失不再造成永久挂起。
- 负面：最坏情况下首帧多等最多 600ms；等待状态多了一处生命周期需要维护。
- 约束：放行路径不得绕过“资源仍在”的判断——没有 surface 且未允许后台播放时，排队源应继续等待下一次 attach。该不变量由 `LoadRequestTest` 锚定。

## 备选方案

- 始终立即下发、依赖 mpv rearm：即本决策之前的行为，黑帧必现，否决。
- 纯事件驱动、无超时：事件丢失时加载队列永久挂起，否决。
- 把等待做成 per-attach 子 Job 的守卫挂起（状态信号 + `withTimeoutOrNull`）：语义更干净，但改动面更大；当前实现保留这个演进方向。

## 验证

- `LoadRequestTest.loadfileWaitsForRenderContextToBeReady`：未就绪不下发，事件到达后下发。
- `LoadRequestTest.detachedSurfaceMustNotFlushQueuedLoad`：surface 脱离后，迟到的就绪事件不得放行排队源。
