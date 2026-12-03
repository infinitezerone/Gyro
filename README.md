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

- **Smooth Playback & Gestures**
  - Pinch to zoom, pan, and freely rotate the video directly inside the player.
  - Smooth high-refresh-rate playback and stable A/V sync when toggling speed (including over Bluetooth headphones).
  - Customizable swipe gestures for brightness, volume, seeking, and hold-to-speed.
- **HDR & Visual Tuning**
  - HDR10 / HLG playback with automatic tone mapping on standard screens.
  - Built-in **Anime4K** and **AMD CAS** shaders, plus custom `.glsl` shader import and live switching.
  - Debanding, brightness/contrast/saturation controls, and a built-in `mpv.conf` editor for advanced tuning.
- **Audio & Subtitles**
  - Multi-band equalizer, Night Mode dialogue clarity, stereo downmixing, and up to 200% volume boost with clipping protection.
  - Primary and secondary dual subtitles, customizable styles & presets, and automatic local subtitle matching.
  - One-tap frame screenshots with an option to include or hide subtitles.
- **Library & Playback Continuity**
  - Local video library, custom folder access, M3U playlist import, and SMB network share browsing.
  - Background playback with lock-screen & headset media controls, chapter navigation, and playback history.
  - Native English and Simplified Chinese interface.

## Building from Source

<details>
<summary>Expand build instructions (for developers)</summary>

> Looking for module boundaries and architecture notes? See [PROJECT.md](PROJECT.md) and [docs/](docs/).

1. Prepare Android SDK/NDK, JDK, Rust (`rustup`), and `cargo-ndk`.
2. Download the prebuilt native `mpv` libraries:
   ```bash
   ./scripts/fetch_mpv_libs.sh
   ```
3. Build the debug APK:
   ```bash
   ./gradlew assembleDebug
   ```

</details>

## Acknowledgments

- [mpv](https://mpv.io/) & [FFmpeg](https://ffmpeg.org/)
- [mpv-android](https://github.com/mpv-android/mpv-android) buildscripts

## License

Copyright © 2026 Infinite Zerone

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
