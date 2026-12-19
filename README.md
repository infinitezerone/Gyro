<p align="center">
  <a href="README.en.md">English</a> · <b>简体中文</b>
</p>

<p align="center">
  <img src="docs/assets/icon.svg" width="84" height="84" alt="Gyro" />
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  一款界面简洁、基于 <strong>mpv</strong> 与 <strong>Jetpack Compose</strong> 打造的现代 Android 视频播放器，支持 <code>libplacebo</code> 渲染、SMB / WebDAV / OpenList 串流与精细化手势操控。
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

## 下载安装

<p>
  <a href="https://github.com/infinitezerone/Gyro/releases/latest">
    <img alt="从 GitHub Releases 下载 APK" height="28" src="https://img.shields.io/badge/GitHub%20Releases-%E4%B8%8B%E8%BD%BD%20APK-2563EB?style=for-the-badge&logo=github&logoColor=white" />
  </a>
</p>

- **系统要求**：Android 10（API 29）及以上
- **安装包怎么选**：**`arm64-v8a`**，绝大多数主流 Android 手机都是这个架构

## 主要特性

- **画质与渲染引擎**：基于 `mpv` 与 `libplacebo`（`gpu-next`），支持 HDR10 / HLG 色调映射与自定义 GLSL 着色器热切换。
- **网络串流与媒体库**：原生支持 SMB、WebDAV 与 OpenList / Alist，提供局域网自动发现、远端缩略图与 Keystore 凭据加密。
- **精细操控与观影工具**：双指缩放旋转、上滑进度条进入全屏缩略图画廊、A-B 循环与按目录自动跳过片头尾。
- **双字幕与音频增强**：主副双字幕与自定义字体导入、多源在线字幕搜索，内置 10 段图形均衡器与夜间音量均衡。

<details>
<summary>展开完整功能列表</summary>

- **画质与渲染引擎**
  - **双渲染后端**：支持 `gpu-next`（`libplacebo`）与经典 `gpu`，可显式切换，搭配零拷贝硬解、Copy-back 硬解与纯软解。
  - **HDR 与色彩管线**：支持 HDR10 / HLG 播放、色调映射曲线（`Spline`、`BT.2390`、`BT.2446a`）、逆向色调映射（`gpu-next`）、动态插帧、四档去色带、去隔行与亮度/对比度/饱和度校准。
  - **自定义着色器与 `mpv.conf`**：支持导入多个 `.glsl` 着色器按序叠加并实时热切换（自动处理 Copy-back），内置 `mpv.conf` 编辑器并高亮被配置覆盖的选项。
  - **显示与几何变换**：支持内容帧率无缝匹配（Android 11+）、画面水平镜像、5 种比例模式（适应 / 裁剪 / 拉伸 / 16:9 / 4:3）与多版本节目流切换。
- **网络串流与媒体库**
  - **SMB / WebDAV / OpenList**：支持 SMB2/3（含局域网自动发现）、WebDAV（HTTPS、自签名证书、自定义请求头）、OpenList / Alist v3 与直链播放，支持远端视频缩略图、实时缓冲速率提示与 Keystore 凭据加密存储。
  - **本地媒体库与合集**：支持文件夹浏览、自定义目录授权、隐藏目录、收藏夹与合集、M3U 播放列表导入、本地搜索、播放历史记录与一键缓存清理。
- **操控与播放效率**
  - **高度可定制手势**：双指缩放、拖动与 90° 吸附旋转；垂直滑动模式可切换调节亮度/音量或上下滑切换视频；支持自定义双击快进、长按倍速、灵敏度与边缘防误触。
  - **专属画廊模式与 A-B 循环**：进度条上滑进入全屏缩略图胶片画廊，支持时间轴粗调 + 胶卷精调、画廊内流畅播放试听、A-B 循环标记与一键关闭胶囊（循环生效时自动优先于跳过片头尾）。
  - **跳过片头尾**：按文件夹/合集独立记忆，支持冷开场片头与片尾彩蛋前后区间，可在画廊模式内直接标定起止点。
  - **实用工具集**：定时关闭（预设 + 滚轮选择器）、章节跳转、画中画、后台播放与锁屏/耳机线控、实时性能浮层与媒体信息、截屏（可选是否含字幕），原生支持简体中文与英文。
- **字幕与音频**
  - **双语字幕与深度样式**：主/次双字幕（独立位置与延迟调节）、ASS/SSA 样式覆盖模式、样式预设保存、自定义 `.ttf`/`.otf` 字体导入与字符编码选择。
  - **多源字幕获取**：同目录外挂字幕自动匹配、手动加载本地字幕，支持迅雷、OpenSubtitles、ASSRT 与自定义 JSON 在线搜索源。
  - **音频增强**：外挂音轨加载、10 段图形均衡器（31 Hz – 16 kHz）、夜间响度均衡、立体声混缩与标准化、音频直通、音画延迟校准及最高 200% 软件音量增强。

</details>

## 自行编译

<details>
<summary>展开源码构建步骤（面向开发者）</summary>

> 如需了解工程模块划分、演进记录与架构约束，可参阅 [架构文档](docs/architecture/README.md)、[PROJECT.md](PROJECT.md) 和 [docs/](docs/)。

1. 准备 Android SDK / NDK、JDK、Rust（`rustup`）与 `cargo-ndk`。
2. 拉取预编译的 `mpv` 原生库：
   ```bash
   ./scripts/fetch_mpv_libs.sh
   ```
3. 构建 Debug 安装包：
   ```bash
   ./gradlew assembleDebug
   ```
4. **Release 签名配置**（[app/build.gradle.kts](app/build.gradle.kts) 与 [.github/workflows/release.yml](.github/workflows/release.yml)）：
   - 本地打 Release 包可通过环境变量提供 `GYRO_KEYSTORE_PATH`、`GYRO_KEYSTORE_PASSWORD`、`GYRO_KEY_ALIAS`、`GYRO_KEY_PASSWORD`（未配置时自动回退调试签名）。
   - GitHub Actions 推送 `v*` 标签自动发布时，从仓库 Secrets 读取 `GYRO_KEYSTORE_BASE64`、`GYRO_KEYSTORE_PASSWORD`、`GYRO_KEY_ALIAS`、`GYRO_KEY_PASSWORD`。

</details>

## 问题反馈

遇到问题或有功能建议，欢迎前往 [GitHub Issues](https://github.com/infinitezerone/Gyro/issues) 提交反馈。  
反馈播放异常时，建议附上 Android 版本、当前渲染后端（`gpu` / `gpu-next`）以及复现步骤。

## 致谢

- [mpv](https://mpv.io/) 与 [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) 构建脚本

## 开源协议

Copyright © 2026 Infinite Zerone

本项目采用 **GNU General Public License v3.0（GPL-3.0）** 开源协议，完整内容见 [LICENSE](LICENSE)。
