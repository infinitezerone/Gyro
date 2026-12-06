<p align="center">
  <a href="README.md">English</a> · <b>简体中文</b>
</p>

<p align="center">
  <img src="docs/assets/icon.svg" width="84" height="84" alt="Gyro" />
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  一款界面简洁、基于 <strong>mpv</strong> 与 <strong>Jetpack Compose</strong> 打造的现代 Android 视频播放器。
</p>

<p align="center">
  <a href="https://github.com/infinitezerone/Gyro/releases/latest"><img alt="最新版本" height="20" src="https://img.shields.io/github/v/release/infinitezerone/Gyro?style=flat-square&label=Release&color=2563EB" /></a>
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
  - **自由变换**：播放画面内直接双指缩放、拖动与任意角度旋转。
  - **高刷与同步**：高刷屏幕丝滑同步，支持跟随系统 / 匹配视频 / 自动横屏策略，蓝牙耳机下切换倍速依然音画同步。
  - **自定义手势**：亮度、音量、进度调节及长按倍速等手势均可按习惯配置。
  - **A-B 循环**：全片可拖动时间条搭配缩略图逐帧标注区间。
  - **跳过片头尾**：按目录/剧集隔离配置，支持进入自动暂停与松手对帧校准。
  - **定时关闭**：双列滚轮时间选择器，睡前观影自动停播。
- **HDR 与画质增强**
  - **HDR 色调映射**：支持 HDR10 / HLG 播放，并在普通 SDR 屏幕上自动色调映射。
  - **渲染管线**：支持 `gpu-next`（`libplacebo`）与 `gpu` 后端切换、去隔行、去色带及色彩校准。
  - **着色器与配置**：内置 **Anime4K**、**AMD CAS**，支持导入自定义 `.glsl` 着色器实时热切换与 `mpv.conf` 编辑。
- **音频与字幕**
  - **音频处理**：多段均衡器、夜间响度均衡、立体声混缩、音频直通，以及带防爆音保护的最高 200% 音量增强。
  - **双语字幕**：主/次双字幕、样式调节与预设保存、在线搜索字幕及同目录外挂字幕自动匹配。
  - **画面截图**：一键截屏，支持选择是否保留当前字幕。
- **媒体库与网络串流**
  - **本地媒体库**：自定义文件夹授权、批量排除目录、M3U 播放列表导入与一键缓存清理。
  - **网络协议**：支持 **SMB**、**WebDAV**、**OpenList** 浏览与直链播放，支持远端视频缩略图与实时缓冲速率提示。
  - **系统体验**：画中画、后台播放与锁屏/耳机线控、章节跳转、播放历史记录，原生支持简体中文与英文。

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

## 问题反馈

遇到问题或有功能建议，欢迎前往 [GitHub Issues](https://github.com/infinitezerone/Gyro/issues) 提交反馈。  
反馈播放异常时，建议附上 Android 版本、当前渲染后端（`gpu` / `gpu-next`）以及复现步骤。

## 致谢

- [mpv](https://mpv.io/) 与 [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) 构建脚本

## 开源协议

Copyright © 2026 Infinite Zerone

本项目采用 **GNU General Public License v3.0（GPL-3.0）** 开源协议，完整内容见 [LICENSE](LICENSE)。
