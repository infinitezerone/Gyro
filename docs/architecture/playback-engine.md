# Playback Engine & Native Bridge

## Module Ego Graph

<!-- GENERATED:EGO_ENGINE:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the layer overview and the per-feature dependency matrix._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
    mod_core_ai_runtime[":core:ai-runtime"]
    mod_core_aisubtitle[":core:aisubtitle"]
    mod_core_playback[":core:playback"]
    mod_feature_player[":feature:player"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_core_engine[":core:engine"]
    mod_core_engine_api[":core:engine-api"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_common[":core:common"]
    mod_core_model[":core:model"]
  end
  mod_app --> mod_core_engine
  mod_core_ai_runtime -. api .-> mod_core_engine_api
  mod_core_aisubtitle -. api .-> mod_core_engine_api
  mod_core_engine -. api .-> mod_core_engine_api
  mod_core_engine -. api .-> mod_core_model
  mod_core_engine_api --> mod_core_common
  mod_core_engine_api -. api .-> mod_core_model
  mod_core_playback -. api .-> mod_core_engine_api
  mod_feature_player --> mod_core_engine_api
```
<!-- GENERATED:EGO_ENGINE:END -->

## Kotlin ↔ Rust JNI Contract

<!-- GENERATED:JNI_CONTRACT:START -->
> Verified 1:1 JNI parity: **45** downcalls (`GyroNative` -> `jni.rs`) and **9** upcalls (`events.rs` -> `GyroNative`).

```mermaid
flowchart LR
  KT["GyroNative (Kotlin)"]
  RS["libgyro_engine.so (Rust JNI)"]
  jni_g0["MPV Commands, Properties & Epoch (28)\nnativeNextEpoch\nnativeCurrentEpoch\nsetAmbientMode\ncommand\nsetOptionString\ngetPropertyLong\ngetPropertyDouble\ngetPropertyBoolean\ngetPropertyString\nsetPropertyLong\nsetPropertyDouble\nsetPropertyBoolean\nsetPropertyString\nobserveProperty\nunobserveProperty\nisMpvAudioTapAvailable\nopenMpvAudioTap\nreadMpvAudioTap\ncancelMpvAudioTap\ncloseMpvAudioTap\nextractVideoFrameRgba\nextractVideoFrameAtRgba\nreleaseVideoFrameExtractor\nextractSubtitleTrackToSrt\nlistTextSubtitleTracks\ngetNativeLogs\nclearNativeLogs\nsetNativeLogLevel"]
  KT --> jni_g0 --> RS
  jni_g1["Lifecycle & Surface (7)\ncreate\ninit\ndestroy\nattachSurface\ndetachSurface\nredraw\nrebuildSurface"]
  KT --> jni_g1 --> RS
  jni_g2["Render & Diagnostics (10)\nsetRenderBackend\ngetActiveRenderBackend\nisRenderContextReady\ngetRenderBackendFailure\ngetRenderBackendSnapshot\ncaptureFrameIntoBitmap\nsetContentTransform\nhdrColorSpaceSupport\nisZeroCopySafe\ngetGpuRenderer"]
  KT --> jni_g2 --> RS
  cb_upcalls["MpvEventPipeline Upcalls (9)\nonEvent\nonEndFile\nonPropertyNone\nonPropertyFlag\nonPropertyLong\nonPropertyDouble\nonPropertyString\nonMissingSubtitleFont\nonStreamError"]
  RS --> cb_upcalls --> KT
```
<!-- GENERATED:JNI_CONTRACT:END -->

## Surface Lifecycle & Native Render Thread

<!-- SYMBOLS: core/engine/src/main/kotlin/dev/gyro/engine/GyroPlayerEngine.kt::GyroPlayerEngine -->
<!-- SYMBOLS: core/engine/src/main/kotlin/dev/gyro/engine/GyroNative.kt::attachSurface,detachSurface,nextEpoch,onEndFile,onEvent -->
<!-- SYMBOLS: core/engine/src/main/kotlin/dev/gyro/engine/MpvEventPipeline.kt::MpvEventPipeline -->
```mermaid
sequenceDiagram
  participant UI as PlayerScreen (SurfaceView)
  participant Engine as GyroPlayerEngine
  participant Native as GyroNative
  participant Rust as libgyro_engine (jni.rs / render)
  participant Pump as MpvEventPipeline

  UI->>Engine: attachSurface(surface)
  Engine->>Native: attachSurface(surface)
  Native->>Rust: ANativeWindow_fromSurface -> RenderCommand::AttachSurface
  Rust-->>Pump: JAVA_EVENT_RENDER_BACKEND (backendReady = true)
  Engine->>Native: nextEpoch() & command("loadfile")
  Rust-->>Pump: onEvent(FILE_LOADED, epoch)
  UI->>Engine: detachSurface() (PIP / background)
  Engine->>Native: detachSurface()
  Native->>Rust: swap to EGL_NO_SURFACE (EGLContext preserved)
  Rust-->>Pump: onEndFile(reason, error, epoch)
  Pump-->>Engine: drop stale events whose epoch != currentEpoch
```

## Managed `MpvOption` Inventory

<!-- GENERATED:MPV_OPTIONS_SUMMARY:START -->
> Extracted from `MpvOption` enum: **66** managed options (**29** hot-applied at runtime, **37** init/invariant).

| Category | Count | Keys |
|---|---:|---|
| Hot-applied (`isHotApply = true`) | 29 | `audio-normalize-downmix`, `alang`, `scale`, `cscale`, `dscale`, `correct-downscaling`, `linear-downscaling`, `sigmoid-upscaling`, `deband`, `deband-radius`, `deband-iterations`, `deband-threshold`, `deband-grain`, `deinterlace`, `tone-mapping`, `gamut-mapping-mode`, `inverse-tone-mapping`, `hwdec`, `sub-auto`, `slang`, `sub-scale`, `sub-pos`, `secondary-sub-pos`, `sub-font` (reset=`""`), `sub-ass-override`, `sub-codepage`, `sub-color`, `sub-border-size`, `sub-back-color` |
| Init / Pipeline Invariants | 37 | `vo`, `idle`, `wid`, `keep-open`, `gpu-context`, `tls-ca-file`, `ao`, `volume-max`, `gpu-api`, `ytdl`, `aaudio-performance-mode`, `audio-pitch-correction`, `audio-buffer`, `af`, `fbo-format`, `dither-depth`, `hdr-output`, `hdr-capable`, `hdr-compute-peak`, `gpu-shader-cache-dir`, `hwdec-codecs`, `hwdec-software-fallback`, `framedrop`, `sub-font-provider`, `sub-fonts-dir`, `blend-subtitles`, `video-sync`, `demuxer-max-bytes`, `demuxer-max-back-bytes`, `demuxer-readahead-secs`, `demuxer-seekable-cache`, `network-timeout`, `curl-max-retries`, `stream-lavf-o`, `cache-pause-wait`, `user-agent`, `reset-on-next-file` |
<!-- GENERATED:MPV_OPTIONS_SUMMARY:END -->

## See Also

- Deep design notes on option precedence (`user mpv.conf` vs UI preferences vs engine invariants): [`docs/mpv_configuration_architecture.md`](../mpv_configuration_architecture.md)
