# Feature Specifications

> 面向人与 AI 的**现行功能与决策说明书**。
> 与 [`docs/architecture/`](../architecture/README.md)（自动校验的模块拓扑与调用链）互补，这里只记录三件事：
> 1. **功能清单与权威代码入口**（按表直达，不贴大段易过期的代码）
> 2. **核心规则、状态机与关键参数**
> 3. **刻意不做的决策（Why Not）**（避免后续重复评审或误改）

| 文档 | 覆盖范围 | 关键模块 |
| :--- | :--- | :--- |
| [Offline Downloads](offline-downloads.md) | 后台调度、传输引擎、通知策略、设置语义、下载页 IA 与归组规则、`NetworkMonitor` | `:core:data`, `:core:database`, `:feature:downloads`, `:app` |
| [Gallery & Video Thumbnails](gallery-thumbnails.md) | 封面/画廊双层缓存、`resolvedMediaUri`、原生 FFmpeg 可复用抽帧、滑动防抖与 seek 行为 | `crates/gyro-engine`, `:core:engine`, `:core:data`, `:core:domain`, `:feature:player` |
| [Local Library](local-library.md) | 本地 MediaStore/SAF 读时去重、Android 13+ 播单权限契约、虚拟目录（「全部视频 / 离线下载 / 播单」） | `:core:common`, `:core:data`, `:core:database`, `:feature:library` |

## 维护约定
- 改动某个子系统的**用户可见行为、缓存/并发/重试参数、或关键取舍**时，在同一个切片里顺手更新对应规格页。
- 阶段性审查与回归测试清单放在 `docs/*_todo.md`，不要混进这里。
