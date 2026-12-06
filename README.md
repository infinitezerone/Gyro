<p align="center">
  <b>English</b> · <a href="README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  <img src="docs/assets/icon.svg" width="84" height="84" alt="Gyro" />
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  A clean, modern Android video player powered by <strong>mpv</strong> and <strong>Jetpack Compose</strong>.
</p>

<p align="center">
  <a href="https://github.com/infinitezerone/Gyro/releases/latest"><img alt="Latest Release" height="20" src="https://img.shields.io/github/v/release/infinitezerone/Gyro?style=flat-square&label=Release&color=2563EB" /></a>
  <img alt="Android 10+" height="20" src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" />
  <a href="LICENSE"><img alt="License GPL-3.0" height="20" src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square" /></a>
  <img alt="Powered by mpv" height="20" src="https://img.shields.io/badge/Powered%20by-mpv-6F42C1?style=flat-square" />
</p>

<!-- Screenshots: add compressed .webp images under docs/assets/ and uncomment below
<p align="center">
  <img src="docs/assets/player.webp" width="100%" alt="Gyro Player" />
</p>
-->

---

## Download

<p>
  <a href="https://github.com/infinitezerone/Gyro/releases/latest">
    <img alt="Download APK from GitHub Releases" height="28" src="https://img.shields.io/badge/GitHub%20Releases-Download%20APK-2563EB?style=for-the-badge&logo=github&logoColor=white" />
  </a>
</p>

- **Requirements**: Android 10 (API 29) or higher
- **Which APK to pick**:
  - **`arm64-v8a`** — recommended for most modern Android phones
  - **`universal`** — choose this if you are unsure about your device architecture
  - **`x86_64`** — for x86_64 emulators or compatible devices

## Features

- **Smooth Playback & Precision Controls**
  - **Free Transform**: Pinch to zoom, pan, and freely rotate the video directly inside the player.
  - **Adaptive Sync**: High-refresh-rate playback, configurable orientation policy (system, match video, auto landscape), and Bluetooth-friendly A/V sync across speed changes.
  - **Custom Gestures**: Configurable swipe gestures for brightness, volume, seeking, and hold-to-speed.
  - **A-B Loop**: Draggable full-timeline calibration bar with filmstrip frame-by-frame marking.
  - **Skip Intro & Outro**: Scoped per folder or collection, with auto-pause and release-to-seek calibration.
  - **Sleep Timer**: Dual-column wheel duration picker for hands-off bedtime playback.
- **HDR & Visual Tuning**
  - **HDR Tone Mapping**: HDR10 / HLG playback with automatic tone mapping on standard SDR displays.
  - **Render Pipeline**: Switchable `gpu-next` (`libplacebo`) and `gpu` backends, deinterlacing, debanding, and color calibration.
  - **Shaders & Config**: Built-in **Anime4K** and **AMD CAS** shaders, custom `.glsl` shader hot-switching, and a built-in `mpv.conf` editor.
- **Audio & Subtitles**
  - **Audio Processing**: Multi-band equalizer, Night Mode dialogue clarity, stereo downmixing, audio passthrough, and up to 200% volume boost with clipping protection.
  - **Dual Subtitles**: Primary and secondary subtitles, customizable styles & presets, online search, and automatic local subtitle matching.
  - **Frame Capture**: One-tap screenshots with an option to include or hide subtitles.
- **Library & Network Streaming**
  - **Local Library**: Granted custom folders, folder exclusion, M3U playlists, and one-tap cache cleanup.
  - **Network Protocols**: **SMB**, **WebDAV**, **OpenList**, and direct URL streaming with remote thumbnails and buffered speed readout.
  - **System Integration**: PiP, background playback with lock-screen & headset controls, chapter navigation, playback history, and English / Simplified Chinese UI.

## Building from Source

<details>
<summary>Expand build instructions (for developers)</summary>

> Looking for module boundaries, design evolution notes, and architecture constraints? See [PROJECT.md](PROJECT.md) and [docs/](docs/).

1. Prepare Android SDK/NDK, JDK, Rust (`rustup`), and `cargo-ndk`.
2. Download the prebuilt native `mpv` libraries:
   ```bash
   ./scripts/fetch_mpv_libs.sh
   ```
3. Build the debug APK:
   ```bash
   ./gradlew assembleDebug
   ```
4. **Release Signing** (`app/build.gradle.kts` & `.github/workflows/release.yml`):
   - Local release builds read `GYRO_KEYSTORE_PATH`, `GYRO_KEYSTORE_PASSWORD`, `GYRO_KEY_ALIAS`, and `GYRO_KEY_PASSWORD` from environment variables (falling back to debug signing if unset).
   - GitHub Actions release builds triggered by `v*` tags read `GYRO_KEYSTORE_BASE64`, `GYRO_KEYSTORE_PASSWORD`, `GYRO_KEY_ALIAS`, and `GYRO_KEY_PASSWORD` from repository secrets.

</details>

## Feedback & Issues

Found a bug or have a feature request? Open an issue on [GitHub Issues](https://github.com/infinitezerone/Gyro/issues).  
When reporting playback issues, please include your Android version, selected render backend (`gpu` / `gpu-next`), and steps to reproduce.

## Acknowledgments

- [mpv](https://mpv.io/) & [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) buildscripts

## License

Copyright © 2026 Infinite Zerone

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
