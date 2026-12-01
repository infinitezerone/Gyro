# 工程质量标准与结构性审计清单

> 目的：判断一个项目或子系统是否「真正好」，不能只看正常路径能不能跑通，而要看它在**异常、并发、生命周期打断与长期演进**下的表现。本文档沉淀一套可直接验证的质量标准，以及用于 Code Review / 排查的结构性清单。

一句话原则：**正常靠架构、异常靠不变量、并发靠代际、排障靠证据、演进靠门禁。**

---

## 一、五条可验证的工程质量标准

### 1. 状态空间是否封闭（非法状态能否被构造出来？）

- **标准**：每个状态都有明确的进入和退出条件，不存在「只能进不能出」的单向棘轮；领域状态优先用代数类型（`sealed` / `enum` + 穷尽 `when`）约束，而不是靠零散的 `Boolean` 标志和注释维持约定。
- **验证方式**：随机抽查 `var isXxx: Boolean`、持久化故障标志和 `when` 分支，追问两句：
  1. 如果这里抛异常、切后台、切集或重建，这个标志会不会永远回不到 `false`？
  2. 如果新增一种状态，编译器会不会强制改完所有消费点？
- **Gyro 实践示例**：
  - `HwdecOverride` 用 `sealed interface` 区分 `User` 与 `Recovery`，配合穷尽 `when` 决定何时清除、何时保留。
  - 消除 `G_FRAME_GATE` 发送失败不释放、`rememberUserLeavingHint` 在 PiP 暂停时丢失 `ON_RESUME` 监听等单向棘轮。

### 2. 边界与所有权是否单一（同一件事是不是只有一个 Owner？）

- **标准**：**事实与策略分离、概念有唯一权威源（SSOT）**。修改一条规则只需要动一层，不需要在两层同时加 `if`（见 [player_recovery_architecture.md](player_recovery_architecture.md)）。
- **验证方式**：回看最近 10–20 个提交：
  - 修一个问题是不是经常要跨 UI、ViewModel、UseCase、Engine 同时打补丁？
  - 是否有自动化门禁（如 `ModuleBoundaryPlugin`、`TerminologyTest`）把架构边界固化下来，而不是只靠人工记忆？
- **Gyro 实践示例**：
  - 引擎层只报 `PlaybackFact` 与通过 `DecoderResolver` 解析设备事实；恢复阶梯与重试预算完全归属会话层的 `PlaybackRecoveryPolicy` + `RecoveryBudget`。

### 3. 异步与生命周期是否对齐（事件会不会丢，旧操作会不会污染新状态？）

- **标准**：
  - **生产与消费生命周期对齐**：不会出现先发事件后建订阅（`SharedFlow(replay = 0)` 丢事件），也不会出现消费者异常退出后静默断流；
  - **跨异步边界带代际校验**：所有跨线程、协程、任务队列、网络 IO 或 Activity 重建的回写，在落地前必须复核自己是否仍属于当前代际（`epoch` / `loadGeneration` / URI / `connectionSignature`）。
- **验证方式**：专挑边界时序做验证——冷启动立刻失败、快速连切、后台秒切前台、网络请求在途改表单、长流播放超过空闲阈值。
- **Gyro 实践示例**：
  - `DefaultPlaybackSession` 常驻监听 `engine.facts`，消除 UseCase 懒启动的冷启动竞态；
  - `GyroPlayerEngine.dispatchPlaybackEvent` 复查 `event.epoch < bridge.currentEpoch()`，拦截队列积压的过期事件；
  - `RemoteRelayServer`、`SmbBrowser`、`DefaultPlaybackHistoryRepository` 均以代际/序列号防止过期回写或已删记录复活。

### 4. 失败路径是否诚实且可归因（出事时能不能 10 分钟定位根因？）

- **标准**：
  - 不静默吞错、不提供必然无效的操作（如原生核心已焊死仍显示 Retry 按钮）、不把网络慢误判成硬件故障；
  - 关键决策点保留低噪音的结构化证据，排障靠证据而不是靠猜。
- **验证方式**：假设用户只反馈「点开黑屏」或「卡死了」，检查仅凭日志与堆栈能否唯一还原当时命中的分支。
- **Gyro 实践示例**：
  - `watchLoadProgress` 超时后先执行 2s 核心活性探针，区分 `NO_DATA`（源超时，中止加载不杀进程）与 `CORE_UNRESPONSIVE`（核心焊死）；
  - 每次加载输出 `decoder: value=… reason=…`，CI 同步发布未 strip 原生符号包用于 `llvm-addr2line` 归因。

### 5. 演进信心与自动化门禁（重构核心后敢不敢发版？）

- **标准**：核心状态机与恢复策略具备快、稳、无外部依赖的单测，再配合覆盖冷/热启动、异常源、PiP、后台恢复的端到端回归用例。
- **验证方式**：看重构后的反馈速度——当核心状态结构调整时，单测能否在几十秒内把遗漏的分支和竞态直接打红。

---

## 二、结构性审计清单（PR / 排查用 4 把标尺）

排查问题或评审较大改动时，按以下 4 个维度逐项过一遍，而不是只看表面报错：

1. **流与订阅生命周期对齐**
   - 是否存在 `MutableSharedFlow(replay = 0)` 在订阅前发射（冷启动/init 竞态）？
   - `Channel` / 后台循环的消费者是否有 `try/catch`（非取消异常），避免一次失败导致永久无人消费？
   - 长生命周期守护（如 `WedgedCoreGuard`）是否挂在了可被系统回收的短生命周期宿主（如 `Service`）上？
2. **代数类型穷尽性**
   - 对 `sealed` / `enum` 是否用了 `!= null`、`!= STATE`、`is SubType` 或 `else` 绕过了编译器穷尽检查？
3. **跨异步边界的代际门控**
   - 跨线程、`SerialTaskQueue`、`suspend` IO、Activity 重建回来后，修改状态前是否校验了 `epoch` / `generation` / 当前 URI / 表单签名？
   - `release()` / `stop()` / `onDestroy()` 是否与异步线程的清理顺序存在竞争？
4. **单向棘轮与死路状态**
   - 新增的标志位、持久化故障记忆（如 `hardwareDecodeWedgedOn`）、UI 锁（如 `isExiting`、`leaving`）是否有明确的复位路径和用户可见出口？
   - 失败卡片、空状态、返回键在边界栈（如外部 Intent 单页栈 `[Player]`）下是否会卡死无响应？
