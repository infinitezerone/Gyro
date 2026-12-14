# AI 实时双语字幕实施路线与 TODO 清单

> 分支：`feat/ai-live-subtitles`
> 核心流水线：`LookaheadAudioFeeder -> SpeechActivityDetector (VAD) -> SpeechTranscriptionEngine (ASR) -> SubtitleTranslationEngine (Context Translation) -> LiveSubtitleTimelineCache`

---

## 已完成（Done）

- [x] **后端无关领域层骨架与编排器**（`:core:model` / `:core:domain`）
  - 数据模型：`core/model/src/main/kotlin/dev/gyro/core/model/AiSubtitleModels.kt`（`AudioPcmSegment`、`LiveSubtitleCue`、`AiSubtitleConfig`、`AiSubtitleSessionState`、`SrtFormatter`）
  - 契约接口与时间轴缓存：`core/domain/src/main/kotlin/dev/gyro/core/domain/aisubtitle/AiSubtitleContracts.kt`、`LiveSubtitleTimelineCache.kt`
  - 超前窗口编排与切集/Seek 瞬时作废：`LiveSubtitleOrchestrator.kt`（单调递增 `sessionEpoch`）+ 单元测试
- [x] **旁路无画面 `libmpv` 超前音频抽取器**（`crates/gyro-engine` / `:core:engine-api` / `:core:engine` / `:core:domain`）
  - Rust 独立无画面实例（`vid=no`、`ao=pcm`、16kHz mono s16）：`crates/gyro-engine/src/audio_extract.rs`（含 RAII `HeadlessMpvGuard` 与可抢占取消 `cancel_audio_extraction()`）
  - JNI 契约导出：`crates/gyro-engine/src/jni.rs`、`core/engine/src/main/kotlin/dev/gyro/engine/GyroNative.kt`
  - Engine 抽象与实现：`AudioPcmExtractor.kt`、`MpvAudioPcmExtractor.kt`（`content://` 转 `fd://`、HTTP Header 编码、协程取消联动）+ Domain 适配 `EngineLookaheadAudioFeeder.kt` + 单元测试

---

## 待办清单（TODO）

### P0 · 旁路音频抽取实机/模拟器验证
- [ ] 在模拟器与真机上验证打包的 `libmpv.so` 支持 `ao=pcm` 无头Headerless PCM 输出
- [ ] 覆盖三类媒体源的抽取实测：
  - [ ] 本地 `content://`（转 `fd://`）及多音轨切换（`aid` 指定）
  - [ ] MKV 复杂音轨（DTS / TrueHD / AC3 / EAC3 / FLAC）
  - [ ] SMB / WebDAV / HTTP（含自定义 Header）远程流
- [ ] 验证高频 Seek / 快速切集 / 退出播放器时 `cancelAudioExtraction()` 与 `HeadlessMpvGuard` 的句柄释放无泄漏、无残留临时文件

### P1 · 云端 OpenAI 兼容 ASR + 上下文翻译引擎（最快闭环）
- [x] 新增 PCM16 转轻量 WAV（RIFF Header + `AudioPcmSegment.pcm16`）编码器
- [x] 实现 `OpenAiCompatibleTranscriptionEngine`（multipart `/v1/audio/transcriptions`，支持 Whisper / Groq / SiliconFlow / 自建 Faster-Whisper 等 `verbose_json` 时间戳片段解析）
- [x] 实现 `OpenAiCompatibleTranslationEngine`（`/v1/chat/completions`，传入最近 `contextWindowLines` 条已定稿台词保证人称、术语与语气连贯，批量结构化输出翻译）
- [x] 在 DataStore / `SettingsRepository` 中增加 AI 字幕持久化配置：
  - [x] 开关状态、ASR/翻译 Base URL、API Key、模型名称、源语言、目标语言、超前窗口时长

### P2 · 语音活动检测（VAD）降本与静音过滤
- [x] 先实现纯 Kotlin 轻量能量阈值 + 最小静音切分 `EnergyThresholdVad`（跳过纯背景音/片头片尾静音段，减少无效云端请求并按自然句读切片）
- [ ] 后续可选接入端侧 Silero VAD（更精准的人声端点检测，避免背景音乐误触发）

### P3 · 播放器 UI 与播放生命周期集成
- [ ] 在 DI 模块注入 `MpvAudioPcmExtractor`、`EngineLookaheadAudioFeeder`、`LiveSubtitleOrchestrator` 及默认引擎实例
- [ ] 在 `PlaybackSession` / `PlayerViewModel` 中联动：
  - [ ] 随 `time-pos` 推进调用 `onPlaybackPositionChanged(positionMs)`，Seek/切换音轨/切集同步触发 `onSeek` / `start` / `stop`
  - [ ] 播放器顶部/字幕面板快捷开关 AI 实时字幕与当前状态胶囊（预热缓冲秒数、已识别句数、错误信息）
- [ ] 实现 Compose 双语字幕叠加渲染层（跟随 `activeCue` 实时渲染原文 + 译文，样式尽量与系统字幕统一并避免遮挡 HUD/手势区）
- [ ] 支持将已生成的 `LiveSubtitleTimelineCache` 导出为 `.srt` 文件并自动复用 `ExternalSubtitleStore` 挂载为常规外挂字幕

### P4 · 设置页与端侧离线引擎扩展
- [ ] 在设置页增加「AI 字幕」配置页：常见服务商预设（OpenAI / Groq / 硅基流动 / DeepSeek / 自定义）、API 连通性测试、双语显示偏好
- [ ] 预留并接入端侧离线 ASR / 翻译后端（`AiSubtitleBackendKind.ON_DEVICE_LOCAL`，如 `sherpa-onnx` + 按需模型下载管理器，并接入现有的空间清理管理体系）

### P5 · 稳定性、限流兜底与端到端测试
- [ ] 为云端请求补充 429 限流退避、超时重试、单段失败降级（不中断整体超前队列，可局部展示原文）
- [ ] 补充 `LiveSubtitleOrchestrator` + `MpvAudioPcmExtractor` + Fake HTTP 服务端的联调集成测试（覆盖快速 Seek 竞态、断网恢复、SRT 导出回读一致）
