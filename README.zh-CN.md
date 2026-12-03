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

- **流畅播放与操控体验**
  - 支持在播放画面内自由双指缩放、拖动与任意角度旋转。
  - 高刷屏幕丝滑同步，长按/切换倍速时音画同步稳定（蓝牙耳机下同样跟手不卡顿）。
  - 亮度、音量、进度调节及长按倍速等手势均可按习惯自定义。
- **HDR 与画质增强**
  - 支持 HDR10 / HLG 播放，并在普通 SDR 屏幕上自动进行色调映射。
  - 内置 **Anime4K**、**AMD CAS** 等画质着色器，支持导入自定义 `.glsl` 着色器并实时热切换。
  - 提供去色带、亮度/对比度/饱和度调节，同时为进阶玩家保留 `mpv.conf` 自定义配置入口。
- **音频与字幕**
  - 内置多段均衡器、夜间人声增强、立体声混缩，以及带防爆音保护的最高 200% 软件音量增强。
  - 支持主/次双字幕显示、字幕样式调节与预设保存，以及同目录外挂字幕自动匹配。
  - 支持一键截图，并可选择截图时保留或隐藏字幕。
- **媒体库与无缝续播**
  - 支持本地视频库、自定义文件夹授权、M3U 播放列表导入以及 SMB 局域网共享浏览。
  - 支持后台播放与锁屏/耳机线控、章节快速跳转与播放历史记录。
  - 原生支持简体中文与英文界面。

## 自行编译

<details>
<summary>展开源码构建步骤（面向开发者）</summary>

> 如需了解工程模块划分与内部设计，可参阅 [PROJECT.md](PROJECT.md) 和 [docs/](docs/)。

1. 准备 Android SDK / NDK、JDK、Rust（`rustup`）与 `cargo-ndk`。
2. 拉取预编译的 `mpv` 原生库：
   ```bash
   ./scripts/fetch_mpv_libs.sh
   ```
3. 构建 Debug 安装包：
   ```bash
   ./gradlew assembleDebug
   ```

</details>

## 致谢

- [mpv](https://mpv.io/) 与 [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) 构建脚本

## 开源协议

Copyright © 2026 Infinite Zerone

本项目采用 **GNU General Public License v3.0（GPL-3.0）** 开源协议，完整内容见 [LICENSE](LICENSE)。
