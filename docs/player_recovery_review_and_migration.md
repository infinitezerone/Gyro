# 播放恢复链路：排查记录与两步迁移

> 排查日期：2026-12-01
> 范围：当日 9 个提交（`b041798f`…`ff4a2bf3`）的代码审查 + 在模拟器上的行为验证 + 后续两步迁移
> 关联文档：[player_recovery_architecture.md](player_recovery_architecture.md)、[playback_wedge_recovery.md](playback_wedge_recovery.md)

## 一、结论摘要

**方向盘点：6 对、2 条件成立、1 偏。**

- 对的：外部播放折叠进主 Activity、外部意图直达播放页、引擎报事实/会话定策略、能力探测选软解、发布符号表、panic 上报 logcat。
- 条件成立：网络停滞窗口抬高（治标但方向对）、核心不响应时退进程（目标合理，判据不合格）。
- 偏：attach 路径的 `ATTACH[n]` 编号日志常驻，无回收计划。

**两条架构级问题**（其余是局部收尾）：

1. 同一概念有三处表示 —— "当前解码器"在 `NoProgress.hwdecInUse`、`DegradationSignal.hwdecInUse`、`snapshot.hwdecCurrent` 各存一份，会话层被迫自己拼装策略输入。
2. 解码器解析没有单一 owner —— 能力探测、设备 wedge 记忆、持久化默认值分散在三处，且与当天写下的"选择解码器属于会话层"原则自相矛盾。

另有两条次一级：外部播放意图的 origin 未建模（只能从返回栈形状反推）、设备故障态被塞进 `UserSettings`。

## 二、模拟器实测（sdk_gphone16k_arm64 / API 37）

| # | 用例 | 现象 | 结论 |
|---|---|---|---|
| 1 | 冷启动 + 外部 VIEW intent | 直接进播放页，首帧 960ms | 外部意图直达成立 |
| 2 | 播放中再来 VIEW intent | epoch+1，首帧 72ms，native 打印"换片中的重绘帧（内容仍是上一部），继续等待首帧" | 残帧被拦，单片顶替正常 |
| 3 | 外部播放页按返回 | 直接退出应用回到上一个 App | 与 `[Player]` 根栈设计一致 |
| 4 | 网络停滞源（accept 后不响应） | mpv 自身 curl 约 30s 超时 → `END_FILE reason=4` → 错误卡片；40s 看门狗未触发，进程存活 | 40s 窗口在默认配置下高于 mpv 自身 abort |
| 5 | 纯音频（aac） | 25s 无 `progress watch` 报错、无错误卡片 | `hasVideo=false → firstFrameRendered=true` 分支有效，看门狗不误报 |
| 6 | 播到结尾 | 停在播放页最后一帧，未跳媒体库 | 会话在 ENDED 时仍 active，不会触发 `removePlayerScreens()` |
| 7 | 不存在的 content 源（冷/热） | 错误卡片「Video file not found」 | 事实通道驱动 UI 的路径端到端可用 |

**新发现（未修）**：加载失败路径上，同一 URI 会在 ~190ms 内被 load 两次（`LOAD_URI` epoch 2/3）。成功路径与纯音频路径均只有一次，疑似"外部 intent 的 effect 加载 + 播放页自身 effect 加载"这条双触发在 `beginLoad` 清空错误后去重失效。

## 三、第 1 步：解码器解析收成一个 owner（已合并）

`DecoderResolver` + `DeviceDecoderFacts` 成为"这次 load 用哪个解码器"的唯一出口：

- 优先级：设备 wedge 记忆 → 配置默认（含 zero-copy 回退）→ 能力表收窄。
- `forConfiguration()` 供引擎级 `hwdec` 选项，`forLoad()` 供 per-file `loadfile` 选项；只有"能力表判定无硬件"才落成 per-file 选项。
- 每次 load 打一行 `decoder: value=… reason=… mime=… size=…`：`hwdec-current` 在真正解码前是空的，这是唯一可观测的"我们要了什么"。
- 删除 `HwdecValues.forDevice`（逻辑搬入 resolver），并移除 `USER_PINNED`：GUI 设置是最后一层、永远覆盖 mpv.conf 的 `hwdec`，该状态不可能存在。
- 修掉 `hwdecRequested` 陈旧：`submit()` 按「per-file 选项 → 运行时切换 → 本次决策」刷新，`PlaybackLifecycleController.requestedHwdec` 记录运行时切换值。
- 单测：`DecoderResolverTest`（9 例，含"强制软解不影响下一支片子"）、`DecoderReportingTest`（2 例）。

顺带得到一个可观测性收益：模拟器上 `decoder: value=no reason=DEVICE_WEDGED`，把"这台机器为什么莫名在用软解"变成了日志里的一句话。

## 四、第 2 步：事实单通道 + 预算外置（已合并）

- `PlaybackFact`：`NoProgress` / `DecoderFailed` / `SourceUnavailable` / `PipelineBroken` / `Unattributed`，每个都带 `decoderInUse`。`PlayerEngine.degradationSignals` 由 `facts: Flow<PlaybackFact>` 取代，`DegradationSignal` 删除。
- 生产点收敛为三处：watchdog、`END_FILE error`、两个 native 管线信号；`PlaybackError.toFact()` 保证快照里的 error 与事实同源。
- `PlaybackRecoveryPolicy` 变成纯函数（facts + budget → action）；`RecoveryBudget` 独立持有 per-source 计数，生命周期就是"源"，不再靠外部调 `onSourceChanged` 重置。
- `PlaybackSessionStateHolder` 的 `hwdecOverride` / `overrideFromRecovery` / `degradedSourceKey` 折叠为一个 `sealed HwdecOverride.User / .Recovery(mode, sourceKey)`；`lastHandledError` 的身份去重随事实通道一起删掉。
- 快照里的 `PlaybackError` 保留，但只服务 UI 与 media3，不再参与任何决策。
- 测试：policy 13 例、domain use case 30 例；模拟器三条路径（正常播放 / 冷启动坏源 / 热替换坏源）均正常。

## 五、第 3 步（未实施）：wedge 到底怎么处置

**前置事实**：`GyroPlayerEngine.release()` 在生产代码里没有调用者，引擎是进程级单例；mpv 核心被 vendor 解码器焊死后进程内无法重建（见 `playback_wedge_recovery.md`）。因此"进程内恢复"不存在，可选范围只有"降级存活"或"结束进程"。

**与 Media3 的对照**（这是本轮讨论的结论）：

- Media3 不跨进程，是因为它的解码器本来就在平台进程（`media.swcodec` / vendor `media.c2`），且播放器实例可 `release()` 后新建，错误以 `PlaybackException` 回调返回。
- 但在这个故障类里 Media3 同样会僵死：codec 代理调用卡住后，`release()` 排在同一个线程上，一样卡。
- 差别只在：Media3 报完错之后还有"换实例"这条路，Gyro 没有。

**决定**：

- 不做 bulkhead（`:playback` 独立进程）：帧与音频本来就不走 binder，IPC 开销不是理由，真正的代价是多一个 ART 进程（约 +15–25MB）与 Surface/MediaSession/状态通道的改造量；在当前阶段不值得。
- 不做"抛异常闪退"：会被计为崩溃，且掩盖真实原因。
- 采用最小诚实方案：**对 `PlayerUnresponsive` 不显示 Retry**（该错误下 `loadfile` 必然排在同一个被卡住的队列后面），文案改为提示重启应用；把引擎标记为不可用，播放入口给出同一提示；下次启动靠 fingerprint 记忆落到软解。

**备选与代价**（若以后要更进一步）：

| 方案 | 做法 | 代价 | 自愈能力 |
|---|---|---|---|
| A 进程重启当实例重启 | 判定 wedge → 落盘进度 + 记 fingerprint → 有序退出 | 改 guard + UI | 高（系统保证旧状态消失） |
| B 僵尸 + 用户重启 | 标记引擎不可用、停服务、提示重启 | 同上，用户可能不重启 | 中 |
| C 实例可重建 | 泄漏旧 mpv 实例、重置 Rust 全局、新建实例并先走软解 | 动 Rust 全局与渲染上下文，风险最高 | 低（历史上已判定走不通） |

## 六、遗留问题（已全部收敛）

1. ~~失败路径重复 `loadfile`~~：已在 `PlaybackSessionStateHolder.isSessionHandlingUri` 中将活跃会话当前 URI 上的 `ERROR` 视为已处理（`1ad8bf11`），并在 `DefaultPlaybackSession` 常驻监听（`7f5d3ff0`）收口。
2. ~~设备 wedge 状态对用户不可见~~：已在 `VideoRenderingSettingsScreen` 展示自动回退提示并提供「恢复硬件解码」重置按钮（`4d3e2bd6`），配合 `MediaLoadCoordinator` 的 2s 核心活性探针避免网络卡顿误触发（`f78659e6`）。
3. ~~`PlayerUnresponsive` 的 Retry 按钮仍存在~~：已在 `PlayerPlaybackErrorCard` 中对 `PlayerUnresponsive` 隐藏 Retry/Skip 按钮并更新引导文案（`581eca9b`）。
4. ~~引擎没有生产销毁路径~~：已明确约定为**进程级单例**（仅在 `EGL_CONTEXT_LOST` 时重建渲染上下文，运行期不销毁重建 `mpv_handle`），并补齐了 `WedgedCoreGuard` 进程级常驻（`7f5d3ff0`）与 `release()` 状态复位（`edf3a063`）。
5. ~~外部播放意图的 origin 仍未建模~~：已在 `GyroAppState` 记录 `startedFromExternalIntent`，会话因外部意图结束且栈仅剩 `Player` 时直接 `finish()` Activity 而不再注入 `Home`。
