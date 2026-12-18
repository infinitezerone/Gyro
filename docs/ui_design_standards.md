# Gyro UI 设计与交互规范

本文档记录 Gyro 当前实际采用的视觉 Token、控件选型、共享组件与信息架构边界。**代码现状（`:core:designsystem` 与各 `:feature:*`）始终是唯一事实来源**；如本规范与代码演进产生差异，以代码与自动化门禁为准并同步更新本文档。

---

## 1. 视觉 Token 体系（`:core:designsystem/theme`）

- **色彩双轨制（`Color.kt` · `GyroColors`）**：
  - **全局界面**：中性白黑灰基底（浅 `#F7F7F9` / 深 `#0B0B0D`）+ 暮光灰紫 `DuskLavender` 主交互色 + `CyberMint` 技术状态徽标 + `SpinGold` 警示 / Dolby Vision / 未保存标记；Android 12+ 开启「动态取色」时仅替换主交互色阶，保留中性表面基底。
  - **播放页（`monochrome = true`）**：`MonochromePlayerColorScheme` 纯黑白灰光学中性主题，去除所有品牌色相偏色，保证 HDR 与影片白平衡零干扰。
- **播放页专属取值层（`PlayerTokens.kt` · `GyroPlayer.Tokens`）**：
  - 媒体画面上的文字固定使用高明度白墨（`ink` / `inkSecondary` / `inkMuted`），压暗层统一使用三档 `scrimSoft` / `scrimMedium` / `scrimStrong`，抽屉浮在视频上时使用 `sheetBackgroundTranslucent`，时间轴 A-B 循环与跳过片头尾分别使用 `timelineLoopAccent` / `timelineSkipAccent`。
- **圆角阶梯（`Shape.kt` · `GyroShapes`）**：`Badge (6dp)` → `Chip (10dp)` → `Group (12dp)` → `Card (16dp)` → `Dialog / Sheet (20dp)`。
- **单一尺寸来源（`Dimens.kt` · `GyroDimens`）**：页面禁止手写散落间距字面量（如 `46dp` 分割线缩进、`18dp` 箭头），一律消费 `GyroDimens` 语义 Token（如 `ContentInset`、`DividerInset`、`SectionGap`、`RowMinHeight`、`Chevron`）。
- **物理动效（`Motion.kt` & `ExpressiveMotion.kt`）**：交互按压优先使用 `expressivePress` 与 `GyroMotion` 弹簧规格替代全屏涟漪。
- **图标硬契约（[gyro-material-icon](../../.agents/skills/gyro-material-icon/SKILL.md)）**：所有 `ic_*.xml` **必须**使用 `python3 scripts/add_material_icon.py <symbol_name>` 从 Google Material Symbols Rounded 拉取生成并注册到 `GyroIcons.kt`，**严禁手写编造 `pathData`**；由 `GyroIconsTest` 强制校验 `24dp` / `960×960` / `#FFFFFFFF` / 1:1 注册表与 `autoMirrored` 分类。

---

## 2. 配置项交互映射规范

按配置的数据语义与选项基数映射到对应控件：

| 配置类型 | 推荐交互控件 | 说明与典型适用项 |
|---|---|---|
| **1. 二元开关 & 父子依赖** | `GyroSwitchRow` + `AnimatedVisibility` | 关闭父开关后子项无意义时平滑收起（如手势总开关、弹幕总开关、跟随系统等） |
| **2. 2~4 项互斥短选项** | `GyroSegmentedControl` | 就地平铺切换（如解码模式、HDR 输出、去色带强度、画面比例、缩放算法、ASS 样式覆盖、弹幕显示区域） |
| **3. 面板内列表单选** | `GyroRadioRow` | 播放页抽屉内的轨道/版本/着色器/定时预设单选行 |
| **4. 正负双向连续值** | `GyroFineTuneSliderRow(centeredZero = true)` | 音画、字幕与弹幕时间延迟统一复用 `DelayCalibrationBlock`；亮度/对比度/饱和度使用零点对称滑块 |
| **5. 单向倍率 / 百分比** | `GyroFineTuneSliderRow`（可配 `GyroChip` 预设） | 播放倍速、音量软增益、字幕缩放/位置、弹幕透明度/字号/速度、手势灵敏度 |
| **6. >4~5 项或收纳入口** | `GyroNavigationRow` → `GyroOptionBottomSheet` / 二级页 | 非默认值以 `PrimaryLight` 高亮摘要（如应用语言、播放方向、Tone Mapping、字幕编码、字体库、在线源、`mpv.conf`） |
| **7. 视觉强相关参数** | 顶部实时示意卡 | 下方任意参数改动时实时联动预览（`SubtitlePreviewCard`、手势分区示意图） |

---

## 3. 设置页 ↔ 播放页共享复用原则

1. **重叠配置沉淀至 `core/designsystem/component/`**：
   - 凡「全局设置」与「播放页抽屉」同时存在的配置块或弹窗，抽离为无状态共享组件（如 `SharedVideoSettingSections.kt`、`SharedAudioSettingSections.kt`、`SharedSubtitleSettingSections.kt`、`SharedPlaybackSettingSections.kt`、`SubtitleStyleForm.kt`、`SubtitlePreviewCard.kt`、`DanmakuServiceConfigDialog.kt`）。
   - 共享组件只消费 `GyroColors` / `GyroDimens` / `GyroShapes`，通过 `LocalGyroColorScheme` 自动适配全局主题与播放页光学中性主题。
2. **通用面板积木复用**：
   - 主强调动作行统一使用 `GyroActionRow`；
   - 播放页内时间偏移校准统一复用 `DelayCalibrationBlock`（`feature/player/.../common/SheetWidgets.kt`）。

---

## 4. 信息架构边界

- **全局设置（`feature/settings`）**：承载默认行为与应用级管理（权限、自定义目录、存储清理、备份恢复、诊断反馈、字体库、在线字幕源、弹幕服务配置、`mpv.conf` 等）。
- **播放页抽屉（`feature/player`）**：承载当前播放的实时调节。由 `PlayerSheetRoute` 收口，控制在 **2 层以内**（`SETTINGS_HUB` ↔ 分块平铺的单层领域面板，仅字幕页内可进入 `ONLINE_SUBTITLES`），使用 `SheetSectionHeader` + `GyroSettingsGroup` 平铺分块，避免多层折叠套娃。

---

## 5. 文案与双语资源纪律

- **精简无废话**：标题已自明含义的开关/入口省略重复 `subtitle`；仅在补充技术边界、格式/协议支持、前置条件或动态摘要时保留副标题。
- **弹窗正文克制**：确认弹窗直接说明影响范围（是否影响源文件、会删除哪些数据），不重复标题里的「确定要……吗？」。
- **双语同步与零孤立资源**：`core/designsystem/src/main/res/values/strings.xml` 与 `values-en/strings.xml` 保持语义、占位符一致；删除入口或文案时同步清理不再使用的 `<string>`，`:app:lintDebug` 已将 `UnusedResources` 设为编译阻断级 `error`。

---

## 6. Compose 实现规范与自动化门禁

- **状态稳定性与重组优化**：
  - 优先采用单向数据流与状态提升；高频刷新 UI（如进度条、逐帧时间码、`GyroSegmentedControl` 滑动指示器）必须通过 lambda 参数（`() -> Long`、`Modifier.offset { ... }`、`graphicsLayer { ... }`）延迟读取状态到布局/绘制阶段，避免组合阶段高频重组。
  - 纯数据模块（`:core:model`、`:core:engine-api`）及 `android.net.Uri` 统一在 [compose_compiler_config.conf](../../config/compose/compose_compiler_config.conf) 中声明为稳定类型，禁止在其中引入可变属性（`var` / `Mutable*`）；必要时可针对单模块执行 `./gradlew :feature:player:compileDebugKotlin -Pgyro.compose.metrics=true` 生成重组/稳定性报告。
- **Android Lint 阻断级 Compose 门禁（`Lint.kt`）**：
  - 已接入 `compose-lint-checks`，并将官方规则（`ModifierParameter`、`LocalContextResourcesRead`、`UseOfNonLambdaOffsetOverload`）及高信号 Compose 规则（`ComposeRememberMissing`、`ComposeRememberContentMissing`、`ComposeModifierReused`、`ComposeModifierNotUsedAtRoot`、`ComposeModifierMissing`、`ComposeModifierWithoutDefault`、`ComposeMultipleContentEmitters`、`ComposeMutableParameters`、`ComposeSlotReused`、`ComposeContentSlotReused`、`ComposeLambdaParameterInEffect`、`ComposeNaming`、`ComposeM2Api`）全部设为 `error`；特殊如 `PlayerVideoFeedLayer` 因透传手势链需显式注释说明并以 `@SuppressLint` 局部豁免。
  - 为兼顾现有页面、多参数回调与 `@Preview` 复用习惯，保留禁用 `ComposePreviewPublic`、`ComposeParameterOrder`、`ComposeReadOnlyComposable`、`ComposeViewModelForwarding`、`ComposeViewModelInjection`、`ComposeCompositionLocalUsage`、`ComposeNonRestartableComposable`（`ViewModel` 状态容器规范由架构评审把关）。
- **Kotlin 与 Token 门禁**：
  - [detekt.yml](../../config/detekt/detekt.yml) 开启 `warningsAsErrors: true`，统一拦截协程反模式、空实现与可疑空断言等风险；
  - `verifyUiTokens` 阻止 `:feature:*` 模块自建非 Token 颜色常量。
