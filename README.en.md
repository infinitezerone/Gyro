<p align="center">
  <b>English</b> · <a href="README.md">简体中文</a>
</p>

<p align="center">
  <img src="docs/assets/icon.svg" width="84" height="84" alt="Gyro" />
</p>

<h1 align="center">Gyro</h1>

<p align="center">
  An Android video player built on <strong>mpv</strong>, <strong>libplacebo</strong>, and <strong>Jetpack Compose</strong>, supporting local and network streaming, dual subtitles, danmaku, casting, and live AI subtitles.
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

## Features

| Area | Details |
| :--- | :--- |
| **Rendering & Decoding** | Switchable `gpu-next` (`libplacebo`) and `gpu` backends; zero-copy hardware, copy-back, and software decoding; HDR10 / HLG tone mapping (`Spline`, `BT.2390`, `BT.2446a`) and inverse tone mapping; frame interpolation, 4-level debanding, deinterlacing, ordered `.glsl` shader stacking with live hot-switching, and a built-in `mpv.conf` editor that highlights overridden UI options; Android 11+ content refresh-rate matching, horizontal flip, and multi-edition switching. |
| **Network & Library** | SMB2/3 (with LAN auto-discovery), WebDAV (HTTPS, self-signed TLS, custom headers), OpenList / Alist v3, and direct URLs; remote video thumbnails, live buffering speed, and Android Keystore credential encryption; offline download manager, DLNA / wireless casting, local folder grants and hiding, favorites & collections, M3U import, search, and playback history. |
| **Playback & Gestures** | Two-finger zoom/pan with 90°-snap rotation, brightness/volume and vertical video-switch gestures, customizable double-tap seek, hold-to-speed, and edge exclusion; swipe up on the scrub bar for a full-screen thumbnail gallery with in-gallery preview and range calibration; per-folder Skip Intro/Outro, A-B loop (prioritized over intro/outro skip), PiP, background playback, sleep timer, chapters, stats overlay, and screenshots (with or without subtitles). |
| **Subtitles & Danmaku** | Primary/secondary dual subtitles (independent position and delay), ASS/SSA style overrides and presets, custom `.ttf`/`.otf` fonts, and encoding selection; automatic local subtitle matching plus Thunder, OpenSubtitles, ASSRT, and custom JSON online search; danmaku loading and display controls. |
| **Live AI Subtitles** | Real-time bilingual subtitle generation via on-device offline (`sherpa-onnx` + local translation model), hybrid, or cloud API modes, with no Google Play Services (GMS) dependency. |
| **Audio** | External audio tracks, 10-band graphical equalizer (31 Hz – 16 kHz), Night Mode loudness leveling, stereo downmix and normalization, audio passthrough, A/V delay calibration, and up to 200% software volume boost. |

> See [docs/benchmarks.md](docs/benchmarks.md) for on-device power and 4K decoding benchmarks (single-device measurements, for reference only).

## Download

<p>
  <a href="https://github.com/infinitezerone/Gyro/releases/latest">
    <img alt="Download APK from GitHub Releases" height="28" src="https://img.shields.io/badge/GitHub%20Releases-Download%20APK-2563EB?style=for-the-badge&logo=github&logoColor=white" />
  </a>
</p>

- **Editions**:
  - **`standard` (Lightweight)**: Core playback, rendering, and subtitle features only—no on-device AI speech recognition or translation runtimes, resulting in a much smaller APK.
  - **`ai` (Full AI)**: Bundles `sherpa-onnx` and `llama.cpp` on-device AI runtimes for offline live subtitle transcription and translation, with a larger APK footprint.
- **Requirements**: Android 10 (API 29) or higher. Pick **`arm64-v8a`** for most modern Android phones.
- **Notes**:
  - Gyro is a player for local and personal media sources; no built-in media content is included.
  - If `gpu-next` has compatibility issues on a specific device, switch to `gpu` in **Settings → Rendering & Decoding**.

## Building from Source

<details>
<summary>Expand build instructions (for developers)</summary>

> Looking for module boundaries, design evolution notes, and architecture constraints? See [docs/architecture/](docs/architecture/README.md), [PROJECT.md](PROJECT.md), and [docs/](docs/).

1. Prepare Android SDK/NDK, JDK, Rust (`rustup`), and `cargo-ndk`.
2. Download the prebuilt native `mpv` libraries (and `sherpa-onnx` if building the **`ai`** edition):
   ```bash
   ./scripts/fetch_mpv_libs.sh
   python scripts/fetch_sherpa_onnx.py
   ```
3. Build the debug APK for the desired edition (`Standard` or `Ai`):
   ```bash
   ./gradlew :app:assembleStandardDebug
   # Or build the full edition with on-device AI runtimes
   ./gradlew :app:assembleAiDebug
   ```
4. **Release Signing** (`app/build.gradle.kts` & `.github/workflows/release.yml`):
   - Local release builds read `GYRO_KEYSTORE_PATH`, `GYRO_KEYSTORE_PASSWORD`, `GYRO_KEY_ALIAS`, and `GYRO_KEY_PASSWORD` from environment variables (falling back to debug signing if unset).
   - GitHub Actions release builds triggered by `v*` tags read `GYRO_KEYSTORE_BASE64`, `GYRO_KEYSTORE_PASSWORD`, `GYRO_KEY_ALIAS`, and `GYRO_KEY_PASSWORD` from repository secrets.

</details>

## Feedback & Issues

Found a bug or have a feature request? Open an issue on [GitHub Issues](https://github.com/infinitezerone/Gyro/issues).  
When reporting playback issues, please include your Android version, selected render backend (`gpu` / `gpu-next`), and steps to reproduce.

## Acknowledgments

- [mpv](https://mpv.io/), [FFmpeg](https://ffmpeg.org/), and [libplacebo](https://code.videolan.org/videolan/libplacebo)
- [mpv-android](https://github.com/mpv-android/mpv-android) buildscripts
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) and [llama.cpp](https://github.com/ggml-org/llama.cpp)

## License

Copyright © 2026 Infinite Zerone

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
