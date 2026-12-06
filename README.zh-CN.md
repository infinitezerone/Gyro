<p align="center">
  <a href="README.md">English</a> · <b>简体中文</b>
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  一款界面简洁、基于 <strong>mpv</strong> 与 <strong>Jetpack Compose</strong> 打造的现代 Android 视频播放器。
</p>

<p align="center">
  <img alt="Android 10+" height="20" src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" />
  <a href="LICENSE"><img alt="GPL-3.0 协议" height="20" src="https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-GPL--3.0-blue?style=flat-square" /></a>
  <img alt="Powered by mpv" height="20" src="https://img.shields.io/badge/Powered%20by-mpv-6F42C1?style=flat-square" />
</p>

<!-- 截图展示位：将压缩后的 .webp 截图放入 docs/assets/ 后取消下方注释即可
<p align="center">
  <img src="docs/assets/player.webp" width="100%" alt="Gyro 播放界面" />
</p>
-->

---

## 下载安装

<p>
  <a href="https://github.com/infinitezerone/Gyro/releases/latest">
    <img alt="从 GitHub Releases 下载 APK" height="28" src="https://img.shields.io/badge/GitHub%20Releases-%E4%B8%8B%E8%BD%BD%20APK-2563EB?style=for-the-badge&logo=github&logoColor=white" />
  </a>
</p>

- **系统要求**：Android 10（API 29）及以上
- **安装包怎么选**：
  - **`arm64-v8a`**：绝大多数主流 Android 手机选这个
  - **`universal`**：不确定自己手机架构时直接选通用包
  - **`x86_64`**：适用于 x86_64 模拟器或对应架构设备

## 主要特性

- **流畅播放与精准操控**
  - 支持在播放画面内自由双指缩放、拖动与任意角度旋转。
  - 高刷屏幕丝滑同步，支持可配置播放方向策略（跟随系统 / 匹配视频 / 自动横屏），蓝牙耳机下切换倍速依然音画同步。
  - 亮度、音量、进度调节及长按倍速等手势均可按习惯自定义。
  - 支持 **A-B 循环**（全片可拖动时间条与缩略图逐帧标注）、按目录/剧集隔离的 **跳过片头尾**（支持冷开场、进入自动暂停、松手对帧），以及带双列滚轮时间选择器的 **定时关闭**。
- **HDR 与画质增强**
  - 支持 HDR10 / HLG 播放，并在普通 SDR 屏幕上自动进行色调映射。
  - 支持 `gpu-next`（`libplacebo`）与 `gpu` 渲染后端切换、去隔行（Deinterlace）、去色带及亮度/对比度/饱和度调节。
  - 内置 **Anime4K**、**AMD CAS** 等画质着色器，支持导入自定义 `.glsl` 着色器实时热切换，并为进阶玩家保留 `mpv.conf` 编辑器。
- **音频与字幕**
  - 内置多段均衡器、夜间响度均衡、立体声混缩、音频直通，以及带防爆音保护的最高 200% 软件音量增强。
  - 支持主/次双字幕显示、字幕样式调节与预设保存、在线搜索字幕，以及同目录外挂字幕自动匹配。
  - 支持一键截图，并可选择截图时保留或隐藏字幕。
- **媒体库与网络串流**
  - 支持本地视频库、自定义文件夹授权、批量排除目录、M3U 播放列表导入以及一键缓存测算与清理。
  - 支持 **SMB**、**WebDAV**、**OpenList** 协议浏览与直链播放，支持远端视频缩略图与实时缓冲速率提示。
  - 支持画中画、后台播放与锁屏/耳机线控、章节快速跳转与播放历史记录，原生支持简体中文与英文界面。

## 自行编译

<details>
<summary>展开源码构建步骤（面向开发者）</summary>

> 如需了解工程模块划分、演进记录与架构约束，可参阅 [PROJECT.md](PROJECT.md) 和 [docs/](docs/)。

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

## 致谢

- [mpv](https://mpv.io/) 与 [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) 构建脚本

## 开源协议

Copyright © 2026 Infinite Zerone

本项目采用 **GNU General Public License v3.0（GPL-3.0）** 开源协议，完整内容见 [LICENSE](LICENSE)。
