# AI 实时双语字幕实施路线与 TODO 清单

> 分支：`feat/ai-live-subtitles`
> 核心流水线：`LookaheadAudioFeeder -> SpeechActivityDetector (VAD) -> SpeechTranscriptionEngine (ASR) -> SubtitleTranslationEngine (Context Translation) -> LiveSubtitleTimelineCache`

## 播放诊断

连接 Android 设备后运行：

```sh
adb logcat -s 'Gyro/AiSubtitle:I'
```

搜索 `subtitle_metric` 可查看各阶段的耗时和数量。日志中的时间单位均为毫秒。

- `session start` 记录本次配置的模型、实际 ASR 引擎及可用性、VAD 配置，以及翻译配置和最终选中的翻译引擎。它不代表 Silero 原生会话已经成功打开，实际选择以 `stage=stream` 和 `stage=event` 为准。
- `stage=stream` 记录音频流状态。`status=ok` 表示持久流已打开，并给出最终 `vad`；`status=open_failed fallback=legacy` 表示退回旧抽取路径；`status=read_failed` 记录读流失败次数。
- `stage=event` 记录状态变化和异常类型，例如 `event=vad_selected`、`event=vad_fallback`、`event=vad_unavailable`、`event=asr_retry`、`event=asr_failed`、`event=translation_unavailable`、`event=worker_error`。`vad_unavailable` 会区分 `disabled`、`runtime_unavailable`、`model_missing` 和 `open_failed`；`asr_retry` 通过 `reason=empty|error` 区分空结果重试与异常重试。
- `stage=vad` 每约 5 秒音频汇总一次。查看 `audio_read_ms`、`elapsed_ms` 和 `spans_emitted`。流式 VAD 可能延后输出语音片段，单个窗口的零输出无法确认漏检。
- `stage=asr` 记录每次识别的结果数量、耗时、状态和异常类型。`status` 为 `ok`、`empty` 或 `error`；耗时包含引擎内部和流水线重试。
- `stage=publish` 记录字幕写入内存时间轴时距离播放位置的 `lead_ms`。负值表示字幕已经晚于该句起点。
- `stage=translation` 记录每次翻译请求的条目数、完成数、耗时、状态和异常类型。重试会作为新的请求单独计数。
- `stage=session_end` 每个流水线 epoch 只输出一次，`reason` 包括 `stopped`、`paused`、`seek`、`replaced`、`worker_error`、`asr_unavailable` 等。汇总包含 `vad_spans`、`asr_ok/empty/error/retries`、`cues_published`、`translation_ok/empty/error`、`translation_requested/completed`，以及 VAD、ASR、翻译和读音频累计耗时；`stream_vad_fallbacks` 只统计流式 VAD 的回退次数。

日志只记录时间、数量、状态、引擎 ID 和异常类名，不包含字幕文本、音频、媒体地址或凭据。暂停、Seek 或切换配置会结束当前 epoch 并重新开始统计，因此一次播放可能看到多条 `session_end`，每条对应一个 epoch。

已有缓存的片段可能不会重新经过 VAD 和 ASR。排查时可使用尚未生成 AI 字幕的片源。

---

## 已完成（Done）

- [x] **后端无关领域层骨架与编排器**（`:core:model` / `:core:domain`）
  - 数据模型：`core/model/src/main/kotlin/dev/gyro/core/model/AiSubtitleModels.kt`（`AudioPcmSegment`、`LiveSubtitleCue`、`AiSubtitleConfig`、`AiSubtitleSessionState`、`SrtFormatter`）
  - 契约接口与时间轴缓存：`core/domain/src/main/kotlin/dev/gyro/core/domain/aisubtitle/AiSubtitleContracts.kt`、`LiveSubtitleTimelineCache.kt`
  - 超前窗口编排与切集/Seek 瞬时作废：`LiveSubtitleOrchestrator.kt`（单调递增 `sessionEpoch`）+ 单元测试
- [x] **旁路无画面 `libmpv` 超前音频抽取器**（保留作回退兜底）
- [x] **持久单连接 FFmpeg 音频流 + 连续状态机 VAD**（`crates/gyro-engine/c/ffmpeg_audio_stream.c`、`ffmpeg_audio.rs`、`FfmpegAudioPcmStreamFactory.kt`、`StreamingSubtitlePipeline.kt`）
  - 运行时 `dlopen` `libavformat`/`libavcodec`/`libavutil`/`libswresample`（主版本校验 `63`），支持 `http(s)` 自动重连、HTTP Headers 透传、`content://` `fd` 自定义 `AVIOContext`、精确 `AVFrame.pts`、`swr_convert` 重采样与样本级 Seek 裁剪
  - 连续状态机 TEN/Silero VAD（`SherpaStreamingVadSession` + `150ms` 前后预卷）+ 生产者-消费者有界队列异步解码/识别
- [x] **端侧内存与翻译可靠性加固**
  - `OpenAiTranslationClient` 改为带 `id` 键值映射防错位，支持 HTTP 400 自动去掉 `response_format` 回退重试
  - `LiveSubtitleTimelineCache` 相邻重叠改为裁剪而非删除整句；`stop()` 释放端侧 ONNX 内存、`ENDED` 保留缓存供导出
  - 实时阶段走 Compose 内存层（0 `sub-reload` 掉帧与抽屉抖动），后台静默持久化 `.srt`/`.covered` 供二刷秒开

---

## 待办清单（TODO）

### P6 · 已知问题与后续优化（2026-12-16 实机排查）
- [x] **修复缓存 Key 未隔离模型与 VAD 开关**：`AiSubtitleSessionController` 的 `cacheKey` 已补充 `backendKind`、`localModelId / asrModel`、`useSileroVad` 以及翻译后端/模型/地址，避免切换模型或 VAD 时命中旧 `.srt`/`.covered`
- [x] **继续排查真实素材的极轻声/强 BGM 片段漏句（如 `14:03..14:06`、`Kurumi 04` 实机排查）**：已通过 Parakeet TDT-CTC 0.6B + Silero VAD（`0.30 / 0.12s / 120ms`）+ 80Hz HPF/RMS 归一化 + 环绕声中置加权降混验证；`18:00.75「できたっ」` 轻声感叹已恢复检出，`17:55` 多人重叠说话保留主对话轨（单轨端侧 ASR 合理边界）
- [x] **完成合成样本的 VAD/ASR 准确度基线（2026-12-21）**：Pixel 10 模拟器上三组样本均为 VAD 5/5 检出、ASR 5/5 非空、5/5 原文发布。干净基线 CER 为 0%，整体降低 30 dB 的样本为 12.70%，合成强 BGM 样本为 11.11%，残余错误均为新增字符
- [x] **翻译人名/专有名词漂移优化**：`mediaTitle` 与最近台词上下文已注入云端翻译请求与端侧 Hy-MT3 prompt，并增加 ASR 文本前置清洗与译文后置清洗
- [ ] **整理提交历史**：已合并 `master`，发版前仍建议按垂直切片 `squash` 调试修补提交

#### ASR 句尾补全治理方案（待实施）

> 状态：方案记录，尚未改动流水线实现。本节只约束后续设计，不代表当前分支已经具备该能力。

##### 现有测试结论

测试设备为 Pixel 10 模拟器 `sdk_gphone16k_arm64`，配置为 Silero VAD v6.3、Moonshine Base 日语 INT8、端侧 sherpa-onnx，翻译关闭。参考台词包含 5 句、按去除空格和标点后的 63 个内容字符计算字错误率，「良い」与「よい」按同义写法处理。

| 样本 | 音频特征 | VAD / ASR / 发布 | 完全正确句数 | CER | 残余错误 |
| --- | --- | --- | --- | --- | --- |
| 干净基线 | mean -29.7 dB，max -12.4 dB | 5 / 5 / 5 | 5/5 | 0.00% | 无 |
| 整体降低 30 dB | mean -59.7 dB，max -42.4 dB | 5 / 5 / 5 | 3/5 | 12.70% | 第一句多出「私」，第三句多出「今日は暑い日で」 |
| 合成强 BGM | 原人声叠加 220/277.18/329.63/440 Hz 连续背景声，mean -17.4 dB，max -5.3 dB | 5 / 5 / 5 | 4/5 | 11.11% | 最后一句多出「それは、私たちの」 |

三组测试均未出现 VAD 漏段、ASR 空结果、ASR 异常或原文未发布。剩余字符错误全部是句末新增内容，没有参考字符被删除。该结论只覆盖合成语音和合成连续音调，真实耳语、真实影视配乐和多人叠话仍需使用 `14:03..14:06` 等真实素材复核。

##### 设计目标与边界

- 保持 Silero VAD 和 Moonshine 模型不变，不通过升级 VAD 或切换 ASR 模型处理这批残余错误。
- 不把「句号后的内容」直接视为幻觉。真实对白可以包含多个句子，只有音频边界和复核结果共同支持时才裁剪候选尾句。
- 不为「それは、私たちの」「今日は暑い日で」添加针对性短语黑名单。这类规则无法泛化，也容易误删真实台词。
- 候选尾句无法判定时优先保留原始识别结果。治理目标是减少确定不可信的尾部，不因过度裁剪制造漏字。
- 只对可疑片段追加复核，普通片段维持一次 ASR。复核成本必须受播放器已有的超前窗口和并发预算约束。

##### 提议的边界证据流程

1. VAD 为每段人声保留两组区间。第一组是送入 ASR 的带边缘填充区间，当前实现会在自然句首和句尾各补 150 ms。第二组是未经填充的原始 VAD 人声区间，只作为发布判断证据，不直接替代第一组。
2. 首次识别继续使用带填充音频。该输入能保留轻声和句尾弱音，也与当前稳定基线一致。
3. 当识别结果已经出现完整终止符，后面仍有非空尾部时，将该结果标记为候选复核片段。普通句子直接沿用现有发布路径。
4. sherpa-onnx 的离线识别结果已经提供 `tokens`、`timestamps`、`durations` 和 `words` 字段，当前运行时接口只向上返回文本。后续实现需要扩展结果契约，先验证 Moonshine 实跑时这些字段是否完整有效，再把 token 与原始 VAD 区间做重叠判断。使用 token 时间信息后仍无法确定时，进入第 5 步。
5. 对候选片段的原始 VAD 区间再次识别，不附加句尾预卷。只有第二次结果构成首次结果在终止符处的稳定前缀、第二次结果在终止符结束、首次结果尾部没有得到原始人声支持时，才采用较短结果。第二次结果仍稳定包含相同后文时保留首次结果。

发布时遵循一条统一原则。终止符后的新增内容必须同时得到原始人声区间和复核结果支持。缺少任一项证据时保留原始文本，等待更多证据，不执行自动裁剪。

##### 验证方式

- 使用现有干净基线、整体降低 30 dB、合成强 BGM 三组样本做回归，并加入真实耳语、真实影视配乐、多人叠话和 `14:03..14:06` 片段。
- 继续统计字错误率、整句完全匹配数、新增字符数、删除字符数和替换字符数。当前三组合计 CER 为 7.94%，噪声与 BGM 样本分别为 12.70% 和 11.11%，后续方案需要降低这两个结果。
- 干净基线不得出现新增删除错误，VAD、ASR 非空率和字幕发布时间不得回退。
- 记录额外 ASR 次数、首句延迟和 `session_end` 汇总，确认复核只发生在候选片段且耗时仍在超前窗口内。
- 同时记录严格写法 CER 与将「良い」视为「よい」后的 CER，避免把日文正常异体写法误判为识别失败。

### P7 · 端侧翻译 Hy-MT3 2bit（已接入）
- [x] 端侧翻译模型管理：Hy-MT3-1.8B 2bit GGUF（`AngelSlim/Hy-MT3-1.8B-2bit-GGUF`，约 573MB）下载、断点续传、本地导入、删除与空间统计
- [x] `OnDeviceHyMt3TranslationEngine`：Hy-MT3 中文 prompt、媒体标题/前文上下文注入、小批量编号翻译与逐句回退、译文清洗
- [x] 内置 llama.cpp（PR #19357 `Q2_0C` 量化支持）JNI 运行时 `libgyro_llama.so`，Kotlin 侧通过 `OnDeviceTranslationRuntime` 调用
- [x] 设置页增加「云端 OpenAI 兼容 / 端侧 Hy-MT3 2bit」翻译引擎切换与端侧模型下载/导入/删除 UI
- [x] 端侧/云端翻译引擎自动选择与回退（端侧模型或运行时不可用时回退云端配置，再回退仅原文）
- [x] 真机验证（`PLK110`，2026-12-21）：`Hy-MT3-1.8B 2bit (Q2_0C)` 实测 Prefill `74.6 tok/s`、Decode `26.0 tok/s`，滚动单句 KV 翻译延迟 `224~987ms/cue`；`TOTAL PSS ~1.79 GB`（`1829083 KB`）、`TOTAL RSS ~1.88 GB`（`1928415 KB`）
- [ ] 低端机/并发内存优化：端侧 ASR 与 Hy-MT3 同时加载的内存压力评估，按需释放翻译模型或限制模型选择
- [ ] 云端翻译独立连通性测试与未配置翻译时的 UI 提示完善

### P8 · 2026-12-21 实机排查、性能基线与架构决策（PLK110）
1. **端侧 ASR 选型与真实素材准确度基线**
   - 设备与测试片源：`PLK110`（`dev.gyro.player.debug`），对比 `[UHA-WINGS][FX Senshi Kurumi-chan][04][1080p HEVC][CHS_JP&CHT_JP].mkv` 内嵌 ASS 音轨 `简日双语`（`12:05..18:16`，共 `6m11s`，参考日文台词 `107` 句 / `1,506` 字）。
   - **Parakeet TDT-CTC 0.6B** 实测：CER `11.89%`（Sub=75, Del=38, Ins=66，多为汉字/假名异形与同音字），句级召回率 `98.1%`（`105/107`），起止时间偏差约 `+100~240ms`，ASR RTF `0.068x`（`14.7x` 实时，单段 `64~388ms`），句尾幻觉接近零。
   - **前置预处理与分段调优**：新增 80Hz 高通滤波与有界 RMS 归一化；FFmpeg 环绕声降混（3~16ch）对 `AV_CHAN_FRONT_CENTER` 加权；Silero VAD 阈值调整为 `0.30 / 0.12s / 120ms` 后成功召回轻声短句 `18:00.75「できたっ」`；CTC token 时间戳按 `0.75s` 停顿切句，并禁止在日语助词（`を`/`が` 等）前或 `<4` 字符前导短语处切分。
2. **缓存与策略分离**
   - **移除跨会话磁盘缓存**：删去 `LiveSubtitleTrackPublisher` 及 `AiSubtitleSessionController` 中的 `.srt`/`.covered` 落盘持久化，避免切模型、调参数或视频同名冲突导致旧字幕污染。
   - **按配置分离管线策略（`SubtitlePipelineProfile`）**：区分 `ON_DEVICE_HYMT3` 与云端/其他配置，统一约束 VAD 参数、最大上下文长度、并发/批大小与紧急提前量（`URGENT_TRANSLATION_LEAD_MS = 8_000L`、`MAX_PAST_BACKFILL_AGE_MS = 10_000L`），并去掉不稳定的文件名上下文依赖。
3. **Hy-MT3 2bit（`Q2_0C`）端侧推理优化与指标基线**
   - **算子与解码优化**：启用 `-march=armv8.2-a+dotprod+fp16` 与双累加器 `vdotq_s32`（`quants.c`）、`LLAMA_FLASH_ATTN_TYPE_ENABLED`、`GGML_TYPE_Q8_0` KV cache、greedy 采样、`n_threads_batch` 4..8，并将 prompt 上下文预算压缩至 `MAX_BACKGROUND_CHARS=240`、`MAX_HISTORY_TEXT_CHARS=64`、最多 2 条历史。
   - **速度与内存指标**：Prefill `74.6 tok/s`，Decode `26.0 tok/s`，整批耗时由 `6.0~9.5s`（`lead_ms -2~-8.6s`）降至 `1.6~2.0s`（`lead_ms +12~+22s`）；`TOTAL PSS ~1.79 GB`（`1829083 KB`）、`TOTAL RSS ~1.88 GB`（`1928415 KB`）。
   - **滚动多轮 KV Cache**：实现 `generateTurn` / `resetSession`（Attention Sink + `llama_memory_seq_rm`/`llama_memory_seq_add`，`kMaxRollingTurns = 20`），采用无锁 `g_reset_pending` 原子标志与 Hy-MT3 官方单轮 prompt 后，单句端侧翻译降至 `224~987ms/cue`（`eval 4..56`，`prefill_ms 99~1103`，`decode_ms 122~1693`）。
4. **量化档位与硬件后端决策**
   - **拒绝 `1.25-bit`（`STQ1_0`，约 440MB）**：对比 Hy-MT3-1.8B 官方基准，`Q4_K_M`（`IFMTBench=66.01`, `FLORES=81.10`）降至 `Q2_0C`（`IFMTBench=60.96`, `FLORES=80.12`）已是指令遵循可用底线，继续压至 `1.25-bit` 会显著伤害指令遵循与格式稳定性。
   - **暂不上 Vendor NPU**：自定义 `Q2_0C` 量化算子缺少 NPU 原生支持、ASR 输入为变长序列、且 Android NPU 生态碎片化严重；后续若下沉 GPU 优先评估 Vulkan/OpenCL。
5. **旁路音频抽取（PikPak HTTPS）故障排查与流式演进方向**
   - **PikPak HTTPS 抽取失败根因**：实测 `https://dl-z01a-0027.mypikpak.com/...` 连续 3/3 次失败（`extractToFile returned false` -> `worker_error`），原因是 `ffmpeg_audio_stream.c` 与 `audio_extract.rs` 均未向 FFmpeg 透传 `files/cacert.pem` TLS CA 证书路径。
   - **Demuxer Packet Tap 已落地（待重建 `libmpv.so` 激活）**：新增 `patches/mpv/0005-demux-add-audio-packet-tap.patch`（`mpv_set_audio_packet_tap` 只读压缩音频包回调，复用主播放器单一网络连接与 `demuxer-readahead` 预读缓冲）、Rust/C 独立解码队列（`crates/gyro-engine/src/audio_tap.rs` + `ffmpeg_audio_stream.c`）、JNI 桥接以及 `CompositeAudioPcmStreamFactory`（`MpvAudioTapPcmStreamFactory` 优先，旧 `libmpv.so` 未导出符号时自动回退至 FFmpeg 旁路流）。通过 `.github/workflows/build-mpv-libs.yml` 重新编译并更新 `libmpv.so` 后即可在真机启用。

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
- [x] 后续可选接入端侧 Silero VAD（更精准的人声端点检测，避免背景音乐误触发）

### P3 · 播放器 UI 与播放生命周期集成
- [x] 在 DI 模块注入 `MpvAudioPcmExtractor`、`EngineLookaheadAudioFeeder`、`LiveSubtitleOrchestrator` 及默认引擎实例
- [x] 在 `PlaybackSession` / `PlayerViewModel` 中联动：
  - [x] 随 `time-pos` 推进调用 `onPlaybackPositionChanged(positionMs)`，Seek/切换音轨/切集同步触发 `onSeek` / `start` / `stop`
  - [x] 播放器顶部/字幕面板快捷开关 AI 实时字幕与当前状态胶囊（预热缓冲秒数、已识别句数、错误信息）
- [x] 实现 Compose 双语字幕叠加渲染层（跟随 `activeCue` 实时渲染原文 + 译文，样式尽量与系统字幕统一并避免遮挡 HUD/手势区）
- [x] 支持将已生成的 `LiveSubtitleTimelineCache` 导出为 `.srt` 文件并自动复用 `ExternalSubtitleStore` 挂载为常规外挂字幕

### P4 · 设置页与端侧离线引擎扩展
- [x] 在设置页增加「AI 字幕」配置页：常见服务商预设（OpenAI / Groq / 硅基流动 / DeepSeek / 自定义）、API 连通性测试、双语显示偏好
- [x] 预留并接入端侧离线 ASR / 翻译后端（`AiSubtitleBackendKind.ON_DEVICE_LOCAL`，如 `sherpa-onnx` + 按需模型下载管理器，并接入现有的空间清理管理体系）

### P5 · 稳定性、限流兜底与端到端测试
- [x] 为云端请求补充 429 限流退避、超时重试、单段失败降级（不中断整体超前队列，可局部展示原文）
- [x] 补充 `LiveSubtitleOrchestrator` + `MpvAudioPcmExtractor` + Fake HTTP 服务端的联调集成测试（覆盖快速 Seek 竞态、断网恢复、SRT 导出回读一致）
