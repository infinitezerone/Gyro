<p align="center">
  <b>English</b> · <a href="README.zh-CN.md">简体中文</a>
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  A clean, modern Android video player powered by <strong>mpv</strong> and <strong>Jetpack Compose</strong>.
</p>

<p align="center">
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
  - Pinch to zoom, pan, and freely rotate the video directly inside the player.
  - High-refresh-rate playback, configurable orientation policy (system, match video, auto landscape), and Bluetooth-friendly A/V sync across speed changes.
  - Customizable swipe gestures for brightness, volume, seeking, and hold-to-speed.
  - **A-B Loop** with draggable timeline & filmstrip frame-by-frame marking, **Skip Intro & Outro** scoped per folder/collection (auto-pause & release-to-seek calibration), and a **Sleep Timer** with a wheel duration picker.
- **HDR & Visual Tuning**
  - HDR10 / HLG playback with automatic tone mapping on standard displays.
  - Switchable `gpu-next` (`libplacebo`) and `gpu` render backends, deinterlacing, debanding, and color calibration.
  - Built-in **Anime4K** and **AMD CAS** shaders, custom `.glsl` shader import with live hot-switching, and a built-in `mpv.conf` editor.
- **Audio & Subtitles**
  - Multi-band equalizer, Night Mode dialogue clarity, stereo downmixing, audio passthrough, and up to 200% volume boost with clipping protection.
  - Primary and secondary dual subtitles, customizable styles & presets, online subtitle search, and automatic local subtitle matching.
  - One-tap frame screenshots with an option to include or hide subtitles.
- **Library & Network Streaming**
  - Local video library, granted custom folders, folder exclusion, M3U playlists, and one-tap cache cleanup.
  - **SMB**, **WebDAV**, **OpenList**, and direct network stream playback with remote video thumbnails and buffered speed readout.
  - PiP, background playback with lock-screen & headset controls, chapter navigation, and playback history.
  - Native English and Simplified Chinese interface.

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

## Acknowledgments

- [mpv](https://mpv.io/) & [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) buildscripts

## License

Copyright © 2026 Infinite Zerone

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
