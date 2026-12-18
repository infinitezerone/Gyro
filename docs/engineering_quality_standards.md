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
  - 不静默吞错、不把网络慢误判成解码或核心故障、不在后台猜测性自杀重启；
  - 关键决策点保留低噪音的结构化证据，排障靠证据而不是靠猜。
- **验证方式**：假设用户只反馈「点开黑屏」或「卡死了」，检查仅凭日志与堆栈能否唯一还原当时命中的分支。
- **Gyro 实践示例**：
  - 由 `VideoDecodeCapability`（预加载查表）与 mpv 内建 `hwdec-software-fallback` / `network-timeout` 处理硬件能力缺失与网络超时，避免 Kotlin 定时器轮询误杀慢速流；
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
   - 长生命周期收集器（如 `DefaultPlaybackSession` 对 `engine.facts` 与睡眠定时器的订阅）是否挂在了可被系统回收的短生命周期宿主（如 `Service`）上？
2. **代数类型穷尽性**
   - 对 `sealed` / `enum` 是否用了 `!= null`、`!= STATE`、`is SubType` 或 `else` 绕过了编译器穷尽检查？
3. **跨异步边界的代际门控**
   - 跨线程、`SerialTaskQueue`、`suspend` IO、Activity 重建回来后，修改状态前是否校验了 `epoch` / `generation` / 当前 URI / 表单签名？
   - `release()` / `stop()` / `onDestroy()` 是否与异步线程的清理顺序存在竞争？
4. **单向棘轮与死路状态**
   - 新增的标志位、持久化开关/配置回退、UI 锁（如 `isExiting`、`leaving`）是否有明确的复位路径和用户可见出口？
   - 失败卡片、空状态、返回键在边界栈（如外部 Intent 单页栈 `[Player]`）下是否会卡死无响应？

---

## 三、Domain 分层与抽象取舍原则

借鉴社区复杂单页（如多轨视频剪辑）的 `UI → StateHolder/ViewModel → UseCase → Repository` 分层时，应按**「变化原因」与「状态归属」**裁剪，而不是按分层图对称套模板：

1. **Domain 层（UseCase）是可选层，不做无意义透传**
   - **保留 UseCase 的三种正当理由**：
     1. **跨多 Repository / 跨组件协同**：例如 `DeleteRemoteSourceUseCase` 同步清理配置、连接池、活跃中继、连接状态与离线字幕缓存；`ObserveMediaFeedUseCase` 聚合本地扫描、历史进度、自定义目录与设置。
     2. **多方复用且含业务不变量**：例如 `SavePlaybackProgressUseCase` 同时服务 `PlaybackViewModel` 与 `DefaultPlaybackSession`，并封装 EOF 进度落盘保护规则。
     3. **模块边界隔离**：例如 `DiscoverSmbHostsUseCase` 隔离 `:feature:remote` 与 `:core:network` 的 `SmbDiscovery`，避免 UI 模块直接依赖网络实现细节。
   - **直接注入 Repository**：单表 CRUD、1 行透传读写（如收藏夹增删改查、远程来源列表与单条查询）直接由 ViewModel 注入 `FavoritesRepository` / `RemoteSourceRepository`，避免构造函数膨胀与样板代码。

2. **有状态聚合根 vs 无状态 UseCase，以及 UI StateHolder vs Domain 状态机**
   - 共享同一套锁、代际（`loadGeneration`）与状态转移的全局会话能力，应收拢在聚合根 [`DefaultPlaybackSession`](../core/domain/src/main/kotlin/dev/gyro/core/domain/session/DefaultPlaybackSession.kt) 内，而不是把一次会话的几个状态转移拆成多个外部 UseCase。
   - 内部协作者（[`PlaybackSessionStateHolder`](../core/domain/src/main/kotlin/dev/gyro/core/domain/session/PlaybackSessionStateHolder.kt)、[`PlaylistStateHolder`](../core/domain/src/main/kotlin/dev/gyro/core/domain/session/PlaylistStateHolder.kt)）属于 Domain 层全局状态机而非 UI 层的 `UiStateHolder`，以 `internal` 封装在 `:core:domain` 内部，防止外部绕过 [`PlaybackSession`](../core/domain/src/main/kotlin/dev/gyro/core/domain/session/PlaybackSession.kt) 门面。

3. **引入统一门面后同步做减法**
   - 每次新增聚合入口统一外部调用时，立即核查旧的底层拆分是否还有外部调用者；若无，及时合并或收紧为 `internal`，避免两代架构长期并存产生隐性时序耦合。
