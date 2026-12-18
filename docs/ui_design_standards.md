# Gyro UI 设计与交互规范

本文档定义 Gyro 的统一视觉语言、配置项交互映射规则以及「全局设置 ↔ 播放页抽屉」的共享复用边界，作为后续 UI 演进与重构的单一参考基准。

---

## 1. 视觉基因（Visual DNA）

Gyro 采用**自研克制高对比悬浮容器 + Expressive 物理弹簧动效**体系，不直接套用原生 Material 3 的厚重胶囊或涟漪观感：

- **色彩双轨制（`GyroColors` / `LocalGyroColorScheme`）**：
  - **全局界面**：纯净中性白黑灰基底（浅 `#F7F7F9` / 深 `#0B0B0D`）+ 暮光灰紫 `DuskLavender` 主交互色 + `CyberMint` 技术状态徽标；Android 12+ 开启「动态取色」时仅替换交互强调色，保留中性表面基底。
  - **播放页（`monochrome = true`）**：`MonochromePlayerColorScheme` 纯黑白灰光学中性主题，去除所有品牌色相偏色，保证 HDR 与电影画面白平衡零干扰。
- **圆角阶梯（`GyroShapes`）**：`Badge (6dp)` → `Chip / Segmented Track (10dp)` → `Group (12dp)` → `Card (16dp)` → `Dialog / Sheet (20dp)`。
- **单一像素来源（`GyroDimens`）**：页面禁止手写间距字面量（如 `46dp` 缩进、`18dp` 箭头），一律消费 `GyroDimens` 语义 Token。
- **图标规范（Google Material Symbols）**：所有图标**必须**使用 `python3 scripts/add_material_icon.py <symbol_name>` 从 Google Material Symbols Rounded（`style=rounded, fill=1, wght=500, grad=0, opsz=24`，下载模板 `https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<name>/wght500fill1/24px.svg`）拉取并转为 `res/drawable/ic_*.xml` 注册到 `GyroIcons`，**严禁手写编造 `pathData`**。
- **Expressive 物理动效（`expressivePress` & `GyroMotion`）**：交互按压优先使用 `expressivePress`（物理微缩放 + 弹簧回弹）与 `GyroMotion.defaultSpatialSpec()` 替代全屏黑斑涟漪。

---

## 2. 配置项交互映射规范（Configuration-to-Control Matrix）

任何设置项或播放调节项均按其**数据语义与选项基数**唯一映射到对应控件，禁止同类配置混用弹窗、单选列表或折叠：

| 配置类型 | 指定交互控件 | 配合规范 | 典型适用项 |
|---|---|---|---|
| **1. 二元开关 & 父子依赖** | `GyroSwitchRow` + `AnimatedVisibility` | 关闭父开关时平滑收起子项，避免满屏置灰无效行 | 跟随系统 → 深色模式、动态取色、手势总开关、自动续播/画中画/后台播放、响度均衡/下混/透传 |
| **2. 2~4 项互斥短选项** | `GyroSegmentedControl` | **就地平铺切换，淘汰底部弹窗与多行 `GyroRadioRow`**；复杂技术项可在下方配 1 行随选中项动态变化的说明 | 解码模式、HDR 输出、去色带强度、缩放算法、Tone Mapping、ASS 样式覆盖、竖向滑动模式、快进步长、长按倍速 |
| **3. 正负双向连续值** | `GyroFineTuneSliderRow(centeredZero = true)` | 激活轨道从中心 `0` 点向左右两侧亮起，带零点磁吸震动与恒定占位「重置」按钮 | 亮度 / 对比度 / 饱和度、音频延迟（`±s`）、字幕延迟（`±s`） |
| **4. 单向倍率 / 百分比** | 快捷预设芯片 + `GyroFineTuneSliderRow` | 高频档位平铺直选，精细调节提供带 `snapValue` 默认刻度的滑块 | 播放倍速、音量软增益、字幕缩放与位置、手势灵敏度 |
| **5. >5 项或动态增删** | `GyroNavigationRow` → `GyroOptionBottomSheet` / 二级页 | 行右侧只展示精简当前状态，非默认值时以 `PrimaryLight` 高亮 | 首选音频/字幕语言、字幕编码、本地文件夹、字体库、在线字幕源、`mpv.conf` |
| **6. 空间 / 视觉强相关** | 顶部 Live Preview 实时示意卡 | 下方任意参数改动时，顶部示意图实时联动反馈 | 字幕样式预览（`SubtitlePreviewCard`）、手势分区示意图 |

---

## 3. 设置页 ↔ 播放页共享复用原则

1. **重叠领域沉淀至 `core/designsystem`**：
   - 凡是「全局设置」与「播放页抽屉」同时存在的配置块（如 `SubtitleStyleForm`、`HwdecSelectorControl`、`DebandSelectorControl` 等），统一抽离为无状态共享组件。
   - 共享组件只依赖 `GyroColors` / `GyroDimens` / `GyroShapes`，通过 `LocalGyroColorScheme` 自动在设置页呈现品牌/动态色、在播放页呈现纯黑白灰。
2. **动作行统一使用 `GyroActionRow`**：
   - 抽屉与设置页内的主强调动作（如导入滤镜、添加外挂字幕、清理缓存）统一使用 `GyroActionRow`，保持一致的 `RowMinHeight` 与左侧对齐。

---

## 4. 信息架构边界

- **全局设置（`feature/settings`）**：只承载「默认行为」与「应用级管理」（权限、文件夹、字体、在线源、主题、历史/缓存）。
- **播放页抽屉（`feature/player`）**：只承载「当前播放实时调节」，控制每面板最多 1 个主直控区 + 1 个折叠高级区，避免多层折叠套娃。
- **极客底层参数**：毫秒级防误触阈值、底层缓冲与滤镜链保留在 `mpv.conf` 或手势页底部高级折叠区，不污染主设置流。

---

## 5. 文案极简与去重规范

- **可省略副标题（`subtitle`）的场景**：当标题已清晰表达开关/入口含义（如「自动小窗播放」「双击播放/暂停」「双指缩放画面」），直接省略 `subtitle`，不在下方重复同义句。
- **保留 `subtitle` 的 4 类例外**：仅在补充「技术边界 / 副作用」（如渲染器发热与画质取舍）、「格式/协议支持」（如支持的字体后缀或播放协议）、「前置条件」或「动态状态摘要」（当前已选项、数量、版本或权限状态）时保留。
- **长度红线**：
  - 列表项 `*_desc`：中文不超过 **18 字**（英文保持单行可读），只讲结果或差异，不写概念定义。
  - 确认弹窗正文：中文不超过 **24 字**，直接说明操作影响范围（如删除哪些数据、是否影响源文件），**禁止重复标题里的「确定要……吗？」**。
  - 输入框提示（`*_hint` / helper）：展示格式示例或占位符说明，不写多段说明文或功能教学。
- **邻近页面去重**：同一模块连续页面或同一状态卡片的共用说明（如 `.nomedia` 隐藏目录与同目录外挂字幕说明、源文件不受影响提示）统一口径，避免同页或相邻页面换词复述。
- **中英文同步与资源清理**：`values/strings.xml` 与 `values-en/strings.xml` 保持语义、占位符与精简度一致；删除调用处不再使用的副标题时同步清理双语 XML 中的孤立 `<string>`，保证 `lintDebug` 无 `UnusedResources`。
