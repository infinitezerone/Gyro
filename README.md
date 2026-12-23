<p align="center">
  <a href="README.en.md">English</a> · <b>简体中文</b>
</p>

<p align="center">
  <img src="docs/assets/icon.svg" width="84" height="84" alt="Gyro" />
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  基于 <strong>mpv</strong>、<strong>libplacebo</strong> 与 <strong>Jetpack Compose</strong> 的 Android 视频播放器，支持本地与网络串流、双字幕与弹幕、投屏以及 AI 实时字幕。
</p>

<p align="center">
  <a href="https://github.com/infinitezerone/Gyro/releases/latest"><img alt="最新版本" height="20" src="https://img.shields.io/github/v/release/infinitezerone/Gyro?style=flat-square&label=Release&color=2563EB" /></a>
  <img alt="Android 10+" height="20" src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" />
  <a href="LICENSE"><img alt="GPL-3.0 协议" height="20" src="https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-GPL--3.0-blue?style=flat-square" /></a>
  <img alt="Powered by mpv" height="20" src="https://img.shields.io/badge/Powered%20by-mpv-6F42C1?style=flat-square" />
</p>

<p align="center">
  <img src="docs/assets/player.webp" width="100%" alt="Gyro 播放界面" />
</p>

<details>
<summary>更多界面截图（播放控制面板、本地媒体库、设置）</summary>

<p align="center">
  <img src="docs/assets/controls.webp" width="100%" alt="播放控制与设置面板" />
</p>

| 本地媒体库 | 设置 |
| :---: | :---: |
| <img src="docs/assets/library.webp" width="260" alt="本地媒体库" /> | <img src="docs/assets/settings.webp" width="260" alt="设置界面" /> |

</details>

---

## 功能特性

| 模块 | 说明 |
| :--- | :--- |
| **渲染与解码** | 支持 `gpu-next`（`libplacebo`）与 `gpu` 渲染后端切换；提供零拷贝硬解、Copy-back 与软解；支持 HDR10 / HLG 色调映射（`Spline`、`BT.2390`、`BT.2446a`）与逆向色调映射；支持动态插帧、四档去色带、去隔行、自定义 `.glsl` 着色器叠加与热切换，以及内置 `mpv.conf` 编辑器（高亮被覆盖的 UI 选项）；支持 Android 11+ 内容帧率匹配、水平镜像与多版本节目流切换。 |
| **网络与媒体库** | 支持 SMB2/3（含局域网自动发现）、WebDAV（HTTPS、自签名证书、自定义请求头）、OpenList / Alist v3 与直链播放；支持远端视频缩略图、实时缓冲速率提示与 Android Keystore 凭据加密；支持远端媒体离线下载、DLNA / 无线投屏、本地目录授权与隐藏、收藏夹与合集、M3U 导入、搜索及播放历史。 |
| **播放与手势** | 支持双指缩放平移与 90° 吸附旋转、亮度/音量与上下滑切集手势、自定义双击快进、长按倍速与边缘防误触；进度条上滑进入全屏缩略图画廊，支持画廊内试听与区间标定；支持按目录/合集记忆跳过片头尾、A-B 循环（优先于跳过片头尾）、画中画、后台播放、定时关闭、章节跳转、实时性能浮层与带/不带字幕截屏。 |
| **字幕与弹幕** | 支持主/副双字幕（独立位置与延迟）、ASS/SSA 样式覆盖与预设、自定义 `.ttf`/`.otf` 字体与编码选择；支持同目录外挂字幕自动匹配与迅雷、OpenSubtitles、ASSRT、自定义 JSON 在线搜索；支持弹幕加载与显示参数调节。 |
| **AI 实时字幕** | 支持端侧离线（`sherpa-onnx` + 本地翻译模型）、混合与云端 API 三种模式实时生成双语字幕，不依赖 Google Play Services（GMS）。 |
| **音频** | 支持外挂音轨加载、10 段图形均衡器（31 Hz – 16 kHz）、夜间响度均衡、立体声混缩与标准化、音频直通、音画延迟校准及最高 200% 软件音量增强。 |

> 实机功耗与 4K 解码参考数据见 [docs/benchmarks.md](docs/benchmarks.md)（单机实测，仅供参考）。

## 下载安装

<p>
  <a href="https://github.com/infinitezerone/Gyro/releases/latest">
    <img alt="从 GitHub Releases 下载 APK" height="28" src="https://img.shields.io/badge/GitHub%20Releases-%E4%B8%8B%E8%BD%BD%20APK-2563EB?style=for-the-badge&logo=github&logoColor=white" />
  </a>
</p>

- **版本选择**：
  - **`standard`（轻量标准版）**：仅包含核心播放、渲染与字幕能力，不包含端侧 AI 语音识别与翻译运行时，安装包体积更小。
  - **`ai`（AI 完整版）**：内置 `sherpa-onnx` 与 `llama.cpp` 端侧 AI 运行时，支持离线实时字幕识别与翻译，安装包体积相对较大。
- **系统要求**：Android 10（API 29）及以上，常规 Android 手机选择 **`arm64-v8a`** 安装包。
- **说明**：
  - 本应用仅用于播放本地或个人媒体源，不内置任何影视资源。
  - 若部分机型开启 `gpu-next` 存在兼容性问题，可在「设置 → 渲染与解码」中切换为 `gpu`。

## 自行编译

<details>
<summary>展开源码构建步骤（面向开发者）</summary>

> 如需了解工程模块划分、演进记录与架构约束，可参阅 [架构文档](docs/architecture/README.md)、[PROJECT.md](PROJECT.md) 和 [docs/](docs/)。

1. 准备 Android SDK / NDK、JDK、Rust（`rustup`）与 `cargo-ndk`。
2. 拉取预编译的 `mpv` 原生库（如需构建 **`ai`** 版本，还需拉取 `sherpa-onnx` 原生库）：
   ```bash
   ./scripts/fetch_mpv_libs.sh
   python scripts/fetch_sherpa_onnx.py
   ```
3. 构建 Debug 安装包（按需选择 `Standard` 或 `Ai` 变体）：
   ```bash
   ./gradlew :app:assembleStandardDebug
   # 或构建包含端侧 AI 运行时的完整版
   ./gradlew :app:assembleAiDebug
   ```
4. **Release 签名配置**（[app/build.gradle.kts](app/build.gradle.kts) 与 [.github/workflows/release.yml](.github/workflows/release.yml)）：
   - 本地打 Release 包可通过环境变量提供 `GYRO_KEYSTORE_PATH`、`GYRO_KEYSTORE_PASSWORD`、`GYRO_KEYSTORE_ALIAS` / `GYRO_KEY_ALIAS`、`GYRO_KEY_PASSWORD`（未配置时自动回退调试签名）。
   - GitHub Actions 推送 `v*` 标签自动发布时，从仓库 Secrets 读取 `GYRO_KEYSTORE_BASE64`、`GYRO_KEYSTORE_PASSWORD`、`GYRO_KEY_ALIAS`、`GYRO_KEY_PASSWORD`。

</details>

## 问题反馈

遇到问题或有功能建议，欢迎前往 [GitHub Issues](https://github.com/infinitezerone/Gyro/issues) 提交反馈。  
反馈播放异常时，建议附上 Android 版本、当前渲染后端（`gpu` / `gpu-next`）以及复现步骤。

## 致谢

- [mpv](https://mpv.io/)、[FFmpeg](https://ffmpeg.org/) 与 [libplacebo](https://code.videolan.org/videolan/libplacebo)
- [mpv-android](https://github.com/mpv-android/mpv-android) 构建脚本
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 与 [llama.cpp](https://github.com/ggml-org/llama.cpp)

## 开源协议

Copyright © 2026 Infinite Zerone

本项目采用 **GNU General Public License v3.0（GPL-3.0）** 开源协议，完整内容见 [LICENSE](LICENSE)。
