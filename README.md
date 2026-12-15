<p align="center">
  <b>English</b> · <a href="README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  <img src="docs/assets/icon.svg" width="84" height="84" alt="Gyro" />
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  A clean, modern Android video player powered by <strong>mpv</strong> and <strong>Jetpack Compose</strong> — with <code>libplacebo</code> rendering, SMB / WebDAV / OpenList streaming, and refined gesture controls.
</p>

<p align="center">
  <a href="https://github.com/infinitezerone/Gyro/releases/latest"><img alt="Latest Release" height="20" src="https://img.shields.io/github/v/release/infinitezerone/Gyro?style=flat-square&label=Release&color=2563EB" /></a>
  <img alt="Android 10+" height="20" src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" />
  <a href="LICENSE"><img alt="License GPL-3.0" height="20" src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square" /></a>
  <img alt="Powered by mpv" height="20" src="https://img.shields.io/badge/Powered%20by-mpv-6F42C1?style=flat-square" />
</p>

<p align="center">
  <img src="docs/assets/player.webp" width="100%" alt="Gyro Player" />
</p>

<details>
<summary>More screenshots (Controls, Local Library, Settings)</summary>

<p align="center">
  <img src="docs/assets/controls.webp" width="100%" alt="Player Controls & Settings" />
</p>

| Local Library | Settings |
| :---: | :---: |
| <img src="docs/assets/library.webp" width="260" alt="Local Library" /> | <img src="docs/assets/settings.webp" width="260" alt="Settings" /> |

</details>

---

## Download

<p>
  <a href="https://github.com/infinitezerone/Gyro/releases/latest">
    <img alt="Download APK from GitHub Releases" height="28" src="https://img.shields.io/badge/GitHub%20Releases-Download%20APK-2563EB?style=for-the-badge&logo=github&logoColor=white" />
  </a>
</p>

- **Requirements**: Android 10 (API 29) or higher
- **Which APK to pick**: **`arm64-v8a`** — for virtually all modern Android phones

## Features

- **Rendering & HDR**: Powered by `mpv` and `libplacebo` (`gpu-next`), with HDR10 / HLG tone mapping and live-switchable custom GLSL shaders.
- **Network Streaming & Library**: Stream directly from SMB, WebDAV, and OpenList / Alist with LAN discovery, remote thumbnails, and Keystore-encrypted credentials.
- **Gestures & Viewing Tools**: Two-finger zoom/pan/rotation, swipe-up full-screen thumbnail Gallery Mode, A-B loop, and per-folder intro/outro skipping.
- **Dual Subtitles & Audio**: Primary/secondary subtitles, custom font import, online subtitle search, plus a 10-band equalizer and Night Mode.

<details>
<summary>Full feature list</summary>

- **Rendering & Picture Quality**
  - **Dual Render Backends**: Switchable `gpu-next` (`libplacebo`), classic `gpu`, and Auto fallback, with zero-copy hardware, copy-back, and software decoding.
  - **HDR & Color Pipeline**: HDR10 / HLG playback, selectable tone-mapping curves (`Spline`, `BT.2390`, `BT.2446a`), inverse tone mapping (`gpu-next`), interpolation, 4-level debanding, deinterlacing, and brightness/contrast/saturation calibration.
  - **Custom Shaders & `mpv.conf`**: Import and stack custom `.glsl` shaders in order with live hot-switching (and automatic copy-back handling), plus a built-in `mpv.conf` editor that highlights UI keys overridden by your config.
  - **Display & Geometry**: Seamless content refresh-rate matching (Android 11+), horizontal mirror flip, 5 aspect modes (`Fit`, `Crop`, `Stretch`, `16:9`, `4:3`), and multi-edition / program switching.
- **Network Streaming & Media Library**
  - **SMB, WebDAV & OpenList**: Browse and stream over SMB2/3 (with LAN auto-discovery), WebDAV (HTTPS, self-signed TLS, custom headers), OpenList / Alist v3, and direct URLs — with remote video thumbnails, live buffering speed, and Keystore-encrypted credentials.
  - **Local Library & Collections**: Folder browsing, custom folder grants, folder hiding, favorites & collections, M3U playlist import, local search, playback history, and one-tap cache cleanup.
- **Playback Controls & Viewing Tools**
  - **Customizable Gestures**: Two-finger zoom, pan, and 90°-snap rotation; switchable vertical swipe mode (brightness/volume or swipe up/down to switch videos); configurable double-tap seek, hold-to-speed, sensitivity, and edge exclusion.
  - **Dedicated Gallery Mode & A-B Loop**: Swipe up on the scrub bar for a full-screen thumbnail filmstrip with coarse timeline scrubbing, smooth in-gallery playback preview, A-B loop marking with a one-tap clear pill, and automatic A-B priority over intro/outro skipping.
  - **Skip Intro & Outro**: Scoped per folder or collection, supporting cold-open intros and post-credits outros with gallery-based start/end calibration.
  - **Everyday Utilities**: Sleep timer (presets + wheel picker), chapters, PiP, background audio with lock-screen & headset controls, real-time stats overlay & media info, screenshots (with or without subtitles), and English / Simplified Chinese UI.
- **Subtitles & Audio**
  - **Dual Subtitles & Deep Styling**: Primary and secondary subtitles (with independent position & delay), ASS/SSA override modes, style presets, custom `.ttf`/`.otf` font import, and character encoding selection.
  - **Subtitle Discovery**: Automatic local subtitle matching, external subtitle loading, and online search via Thunder, OpenSubtitles, ASSRT, or custom JSON sources.
  - **Audio Enhancement**: External audio tracks, 10-band graphical equalizer (31 Hz – 16 kHz), Night Mode loudness leveling, stereo downmix with normalization, audio passthrough, delay calibration, and up to 200% software volume boost.

</details>

## Building from Source

<details>
<summary>Expand build instructions (for developers)</summary>

> Looking for module boundaries, design evolution notes, and architecture constraints? See [docs/architecture/](docs/architecture/README.md), [PROJECT.md](PROJECT.md), and [docs/](docs/).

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
