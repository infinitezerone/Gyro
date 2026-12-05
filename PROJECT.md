# Project: Gyro Android Player Core Features & Audiovisual Upgrade

## Architecture
Gyro is a modern Jetpack Compose Android video player powered by a native Rust/mpv engine (`libgyro_engine.so`).
The codebase is structured into modular layers:
- `:core:model`: Pure Kotlin data models (`UserSettings`, `HwdecMode`, `HdrOutputMode`, `ToneMappingAlgorithm`, `VideoScale`, `PlayerGestureConfig`, `MpvConfig`, `ChapterInfo`, `MediaInfo`, `PlaybackProgress`, `VideoMediaItem`, `GlslShader`).
- `:core:common`: Coroutine dispatcher qualifiers and the `@ApplicationScope` application `CoroutineScope`.
- `:core:database`: Room playback-history persistence (`GyroDatabase`, `PlaybackHistoryDao`, `PlaybackHistoryEntity`).
- `:core:datastore`: DataStore factories and serializers for `UserSettings` and granted SAF folder URIs, with corruption recovery.
- `:core:data`: Repositories (`SettingsRepository`, `MpvConfigRepository`, `PlaybackHistoryRepository`, `MediaRepository`, `SubtitleRepository`, `CustomFolderRepository`, `ThumbnailRepository`), each cleanly separated into interface and `Default*Repository` implementation.
- `:core:designsystem`: Design tokens, Compose themes, icons, and centralized localized string resources (`values/strings.xml`, `values-en/strings.xml`).
- `:core:navigation`: Type-safe Navigation 3 route definitions (`Screen`).
- `:core:engine-api`: Pure single-stream playback contract (`PlayerEngine`, `RenderController`, sub-controllers `AudioController`, `VideoController`, `GeometryController`, `SyncController`, `TrackController`, `ShaderExtension`, `PlaybackSnapshot`, `PlaybackDiagnostics`, `SessionPhase`, `TrackType`, `SwitchTrace`, `MediaItem`). Free of playlist/queue state and Media3 types; decoder, HDR, tone-mapping, scale, and track types use strongly typed enums.
- `:core:domain`: Authoritative application-scoped `PlaybackSession` (`@Singleton DefaultPlaybackSession` aggregate root owning media loading, playlist stepping, background/PiP transitions, session teardown, warm-up, and eager fact/state/checkpoint/auto-advance monitoring), domain-owned queue (`Playlist` interface / `internal` `PlaylistStateHolder`), `internal` `PlaybackSessionStateHolder` (in-flight load generation, hwdec auto-fallback via `PlaybackRecoveryPolicy`, failure state, and `@ApplicationScope` sleep timer), remaining multi-repository/boundary UseCases (`SavePlaybackProgressUseCase`, `ObserveMediaFeedUseCase`, `ImportM3uPlaylistUseCase`, `BrowseRemoteDirectoryUseCase`, `SaveRemoteSourceUseCase`, `DeleteRemoteSourceUseCase`, `TestRemoteSourceUseCase`, `DiscoverSmbHostsUseCase`), and the `PlaybackServiceLauncher` port.
- `:core:engine`: Headless native JNI bridge (`GyroNative`), `MpvNativeBridge`, `GyroPlayerEngine` facade and single-stream controllers (`PlaybackStore`, `PlaybackLifecycleController`, `PlaybackTimelineController`, `MediaLoadCoordinator`), translating typed contracts to mpv dialect with zero Compose, queue, or Media3 dependencies.
- `:core:testing`: Test fakes, rules, and mock bridges (`FakeMpvNativeBridge`, `FakeContext`, `MockUriRule`, `MainDispatcherRule`, `TestUri`), keeping `:core:engine` and `:core:database` `compileOnly` for downstream main sources.
- `:feature:home`: Media library browser (`HomeScreen`, `HomeViewModel`, video thumbnails).
- `:feature:settings`: Preference screens (`SettingsScreen`, `MpvConfigEditorScreen`, `GestureSettingsScreen`, `FolderManagementScreen`).
- `:feature:player`: Player screen, gestures, controls, and the Compose surface host (`dev.gyro.feature.player.surface`: `GyroPlayerSurface`, `GyroSurfaceView`). `PlayerViewModel` consumes `:core:domain` (`PlaybackSession`) and repositories; UI/surface layers drive playback through `PlaybackSession` and its exposed sub-controllers (`render`, `video`, `audio`, `tuning`), plus immutable `dev.gyro.engine.model.*` and `SwitchTrace` (never `PlayerEngine` or concrete `:core:engine`).
- `:app`: Application entry (`GyroApplication`), DI assembly (`PlayerModule` — the sole `:app` site allowed to reference `GyroPlayerEngine`/`PlayerEngine`), `MainActivity` (Navigation 3 host), `PlaybackService` (Media3 `MediaSessionService`), and `SessionPlayerAdapter` (Media3 `SimpleBasePlayer` over `PlaybackSession`).

Native Engine Build:
- `crates/gyro-engine` is compiled by `:core:engine:cargoNdkBuild` (cargo-ndk) into `core/engine/build/rustJniLibs/<abi>/libgyro_engine.so`, which is registered as the module's generated jniLibs source.
- No `.so` is tracked in git: `core/engine/src/main/jniLibs/` is ignored, so the Rust source is the only truth and a stale binary cannot ship.
- ABIs come from `gyro.nativeAbis` in `gradle.properties`; that single value drives both the cargo-ndk targets and the `abiFilters` in `:app`.
- Prerequisites: Rust (the android targets in `rust-toolchain.toml` are installed by rustup on demand), `cargo-ndk`, and an Android NDK. The task skips itself when the crate, `Cargo.lock`, and the toolchain file are unchanged.

Data Flow:
- User Preferences & Configurations: `SettingsRepository` (DataStore) & `MpvConfigRepository` (file-backed) -> `UserSettings` / `MpvConfig` -> synchronized into `PlayerEngine.configure` via `DefaultPlaybackSession` (preserving active hwdec auto-fallback overrides) and observed by Feature ViewModels.
- Playback & Audio Pipeline: domain controllers subscribe to `MpvNativeBridge.events` and own their mpv properties (`engine.audio` → `alimiter`/`dynaudnorm`/downmix, `engine.video` → color & deband, `engine.shaders` → `glsl-shaders`, `engine.trackManager` → tracks & chapters, `engine.tuning` → A/V delay & subtitle scale/position); `GyroPlayerEngine` keeps session lifecycle and core playback state only.
- Playback Domain: `@Singleton DefaultPlaybackSession` in `:core:domain` (with `internal` `PlaybackSessionStateHolder` and `PlaylistStateHolder`) owns queue seeding, playlist traversal, pause/10s progress checkpoints, auto-advance, hwdec fallback recovery, and session lifecycle, alongside cross-repository/boundary UseCases (`SavePlaybackProgressUseCase`, `ObserveMediaFeedUseCase`, `ImportM3uPlaylistUseCase`, and remote-source UseCases); ViewModels hold only screen-scoped UI state.
- Volume Gesture & Software Gain: vertical swipe maps 0~100% to Android `AudioManager.STREAM_MUSIC` only; software 101~200% gain is adjusted from the audio sheet with dynamic `alimiter` anti-clipping filter. Software gain auto-resets to 100% on track change/exit.

## Feature Inventory
| # | Feature | Description | Milestone | Source |
|---|---------|-------------|-----------|--------|
| 1 | Built-in GLSL Shaders | Asset packaging & extraction of AMD CAS and Anime4K Lite shaders | M2 | R1 |
| 2 | Custom Shader SAF Import | SAF file picker integration and internal cache for local `.glsl` files | M2, M4 | R1 |
| 3 | Shader Hot-swapping | Runtime hot-swapping via `change-list glsl-shaders set/clr` | M2 | R1 |
| 4 | Shaders Selection Tab | Bottom sheet tab in `PlayerTrackSelectionSheet` for shader switching | M4 | R1 |
| 5 | MpvConfigRepository | File-backed repository persisting custom `mpv.conf` text | M1 | R2 |
| 6 | MpvConfigEditorScreen | Monospace editor in Settings for `mpv.conf` with guidance and presets | M3 | R2 |
| 7 | mpv.conf Injection | Injection of custom options into `GyroPlayerEngine` during init | M2 | R2 |
| 8 | GUI Override Precedence | Guarantee GUI explicit settings override `mpv.conf` pre-init & runtime | M2 | R2 |
| 9 | Chapter List Parsing | Observe `chapter-list` and parse into `ChapterInfo` models in engine | M2 | R3 |
| 10 | Glowing Chapter Markers | Render micro-glow tick marks at chapter fractions on `PlayerScrubBar` | M4 | R3 |
| 11 | Chapter Selection Drawer | List chapters in bottom sheet with formatted time and click-to-seek | M4 | R3 |
| 12 | System Volume Gesture | Vertical swipe adjusts 0-100% system volume only; software gain is not reachable from gestures | M2, M4 | R4 |
| 13 | Volume HUD | Top capsule HUD reflects the current system stream volume | M4 | R4 |
| 14 | Software Gain Safety Reset | Auto-reset software gain to 100% (0dB) on video switch or player exit | M2, M4 | R4 |
| 15 | Audio Limiter Protection | Dynamic `alimiter` filter in `af` to eliminate clipping at 200% volume | M2 | R4 |
| 16 | Deband Filter Toggle | One-click deband filter toggle (`deband=yes`) | M2, M4 | R4 |
| 17 | Color Adjustments | Sliders for brightness, contrast, and saturation (-100 to 100) | M2, M4 | R4 |
| 18 | Night Mode Dialogue | Dynamic Audio Normalizer filter (`dynaudnorm`) for clear dialogue | M2, M4 | R4 |
| 19 | Stereo Downmixing | Downmix multi-channel audio to 2.0 stereo via `pan` audio filter | M2, M4 | R4 |
| 20 | Background Playback Service | Foreground `PlaybackService` with `mediaPlayback` type | M5 | R5 |
| 21 | MediaSession & Notification | `MediaSessionCompat` and `MediaStyle` notification with lock screen card | M5 | R5 |
| 22 | Headset Controls | Wire and bluetooth headset media button handling | M5 | R5 |
| 23 | Surface Detachment | Headless background playback with `EGL_NO_SURFACE` | M5 | R5 |
| 24 | Strings Centralization | All UI strings centralized in `:core:designsystem` | M1, M4 | R6 |
| 25 | Full Bilingual i18n | Complete paired `values-en/strings.xml` eliminating hardcoded strings | M1, M4 | R6 |
| 26 | Pure Floating UI Style | Floating controls with 16dp interaction margins, no solid card blocks | M3, M4 | R6 |
| 27 | Model & Data Gesture Config | Move `PlayerGestureConfig` to `:core:model` & persist in `SettingsRepository` | M1 | R7 |
| 28 | Gestures Settings Screen | MX Player style graphical switches for gestures and sensitivities | M3 | R7 |
| 29 | Player Gesture Dynamic Binding | Wire custom gesture config in `PlayerScreen` & restore speed on release | M4 | R7 |
| 30 | JVM Unit Test Infrastructure | Decoupled `MpvNativeBridge` and `FakeMpvNativeBridge` in `:core:testing` | M2 | AC |

## Milestones
| # | Name | Scope | Dependencies | Status |
|---|------|-------|-------------|--------|
| M1 | Core Foundation: Models, Data, Settings & i18n Strings | `:core:model`, `:core:data`, `:core:navigation`, `:core:designsystem` (strings.xml & values-en) | none | DONE |
| M2 | Engine Core & Audiovisual Infrastructure | `:core:engine`, `:core:testing` (`MpvNativeBridge`, shaders, mpv.conf injection & overrides, chapters, volume overdrive & limiter, deband, colors, audio filters) | M1 | DONE |
| M3 | Settings & Configuration UI | `:feature:settings` (`MpvConfigEditorScreen`, `GestureSettingsScreen`, Navigation 3 wiring) | M1, M2 | DONE |
| M4 | Player UI, Gestures & Audiovisual Controls | `:feature:player` (`PlayerTrackSelectionSheet` shaders/chapters/effects tabs, `PlayerScrubBar` chapter ticks, volume HUD, dynamic gestures, 16dp floating styling) | M1, M2, M3 | DONE |
| M5 | System Integration: Background Playback & MediaSession | `:app`, `:feature:player` (Manifest permissions, `PlaybackService`, `MediaSessionCompat`, notification card, headset controls, headless surface detachment, MainActivity navigation) | M2, M3, M4 | DONE |
| M6 | Final Milestone: 100% E2E Test Pass & Adversarial Hardening | Phase 1: Pass 100% of E2E test suite (Tiers 1-4). Phase 2: Adversarial coverage hardening (Tier 5). | M1, M2, M3, M4, M5, TEST_READY | PLANNED |

## Interface Contracts

### `:core:model` ↔ `:core:data` & `:core:engine`
- `MpvConfig`: `data class MpvConfig(val rawText: String, val options: Map<String, String>)` with `parse(text: String): Map<String, String>` companion method.
- `ChapterInfo`: `data class ChapterInfo(val index: Int, val title: String, val timeMs: Long)`.
- `PlayerGestureConfig`: Migrated from `:feature:player` to `dev.gyro.core.model.PlayerGestureConfig`.
- `UserSettings`: Embeds `val gestureConfig: PlayerGestureConfig = PlayerGestureConfig()`.

### `:core:data` ↔ `:core:domain`, `:feature:*` & `:app`
- All 8 repositories follow strict `XxxRepository` interface + `@Singleton DefaultXxxRepository` implementation bound in `DataModule`, guaranteeing main-safety internally via injected `@Dispatcher(GyroDispatchers.*)` (`IO` / `Default`):
  - `MpvConfigRepository`: `loadConfig`, `saveConfig`, `resetToDefault`, `getParsedOptions` (serialized via singleton `Mutex`).
  - `SettingsRepository`: `settings: Flow<UserSettings>` + granular/bulk updates.
  - `MediaRepository` & `CustomFolderRepository`: MediaStore + SAF BFS video scanning and display name resolution.
  - `PlaybackHistoryRepository`: Room-backed progress checkpoints with periodic `trimOldHistory(500)`.
  - `ThumbnailRepository`: filmstrip frames (`getThumbnail`) and poster/notification artwork (`getArtwork`).
  - `SubtitleRepository`: companion subtitle discovery (`findCompanionSubtitles`) and cancellation-safe descriptor ownership handoff (`openSubtitle`).
  - `ScreenshotRepository`: MediaStore + app-storage JPEG persistence (`saveScreenshot`).

### `:core:engine-api` & `:core:engine` ↔ `:core:domain`, `:feature:player` & `:app` (DI only)
- `MpvNativeBridge`: Interface abstracting all `GyroNative` calls (`command`, `setOptionString`, `getProperty*`, `setProperty*`, `observeProperty`) plus the typed native event stream `events: SharedFlow<MpvEvent>`.
- `GyroPlayerEngine` (single-stream decoding & rendering facade — consumed by `:core:domain` via `PlayerEngine` and wired only in `:app` `di/PlayerModule`):
  - Core commands: `configure(userOptions, settings)`, `updateSettings(settings, userOptions)`, `load(uri, startPositionMs, displayTitle)`, `load(item: MediaItem)`, `play()`, `pause()`, `togglePlayPause()`, `seekTo(ms)`, `seekRelative(ms)`, `stop()`, `release()`, `setBackgroundPlaybackAllowed(Boolean)`, `suspend fun queryMediaInfo(...)`.
  - Core state: `playbackState`, `isPlaying`, `timePosMs`, `bufferedPosMs`, `currentUri`, `isBackgroundPlaybackAllowed`.
  - State: `val state: StateFlow<PlaybackSnapshot>` — the one and only playback state container, owned by `PlaybackStore` (`:core:engine.state`). Every controller writes through `store.update { }` and exposes read-only projections, so there is no second source of truth.
  - Telemetry: `val diagnostics: StateFlow<PlaybackDiagnostics>` (fps, dropped frames, vsync ratio, bitrates via native property observation) is deliberately **outside** `PlaybackSnapshot` so high-frequency ticks never recompose non-diagnostic UI.
  - `SessionPhase` (`Idle / Resolving / AwaitingSurface / Submitting / Loaded / Failed`, with `isSwitching`) publishes the engine's single-stream load phase; `error` carries the failure cause.
  - Surface: `engine.render` (`RenderController`: `attachSurface(surface)`, `detachSurface(surface?)`, `redraw()`, `requestSurfaceRebuild()`, `isSurfaceAttached`, `isFirstFrameRendered`, `updateDisplayRefreshRate(Float)`, `setDisplayHdrCapable(Boolean)`) — the sole controller exposed to `GyroSurfaceView` / `GyroPlayerSurface` in `:feature:player`.
  - Sub-controllers owned on `PlayerEngine` and accessed only by `:core:domain`: `audio`, `video`, `geometry`, `trackManager`, `shaders`, `tuning`.
- `AudioEffectsController` (`engine.audio`): `nightMode`, `stereoDownmix`, `softwareVolume`, `equalizerGains`; setters + `resetSoftwareGain`, `setAudioPassthrough`, `setEqualizerGains`. Shared equalizer bounds (`EQUALIZER_BANDS`, `EQUALIZER_GAIN_LIMIT_DB`) live in `:core:model`.
- `VideoEffectsController` (`engine.video`): `deband`, `brightness`, `contrast`, `saturation`; setters + `resetColors`.
- `VideoGeometryCoordinator` (`engine.geometry`): `videoDimensions`, `videoAspect`, `videoFrameRate`, `displayRefreshRate`, `resizeMode`, `geometryReady`, `firstFrameRendered`; `setResizeMode`, `setZoomAndPan`, `resetZoomAndPan`, `setHdrOutputMode`, `setToneMappingAlgorithm`, `setVideoScale`, `setInterpolation`.
- `TrackAndChapterManager` (`engine.trackManager`): `tracks`, `chapters`, `currentChapter`; `selectTrack`, `selectSecondarySubtitle`, `addSubtitle`, `refreshTracks`, `seekToChapter` via `engine.seekToChapter`.
- `ShaderController` (`engine.shaders`): `shaderState`; `setShader`, `clearShader`, `importAndSetCustomShader`, `suspend fun listCustomShaders()`.
- `SyncTuningController` (`engine.tuning`): `subtitleDelaySec`, `audioDelaySec`, `subtitleScale`, `subtitlePositionPercent`, `subAssOverride`; corresponding setters with controller-owned clamping.
- `MpvOptionConfigurator` (`:core:engine.config`): applies user `mpv.conf` entries, then GUI settings, then defaults, all before `mpv_init()`; protected keys (`vo`, `wid`, `idle`, `keep-open`, `gpu-context`) are dropped and the engine lifecycle invariants are re-applied.
- `MediaResourceResolver` (`:core:engine.media`): `suspend fun resolve(item: MediaItem): ResolvedMediaSource`. Opens content descriptors off the main thread and hands ownership over in `ResolvedMediaSource.takeTargetUrl()`; a request that is cancelled or replaced before `loadfile` is closed instead of leaking the fd. Resolution failure surfaces as `PlaybackState.ERROR`.
- Event stream: `MpvEventPipeline` (owned by `GyroNative`, surfaced as `MpvNativeBridge.events`) publishes `MpvEvent` to the engine's single dispatcher. No replay; `publish` never blocks the JNI thread — lifecycle events go through a bounded FIFO (64) and property events coalesce per key, so only the latest value of each property survives.
- Event gap recovery: if the lifecycle FIFO overflows, the transition is gone, so the pump arms an `MpvEvent.Desync(droppedEvents)` marker and emits it once the backlog drains (never reordering past surviving events). `PlaybackLifecycleController` answers it by re-reading `eof-reached` / `idle-active` / `pause` from mpv and moving the state machine to match, instead of leaving playback silently stuck in its previous state.
- `PlaybackTimelineController` is intentionally not a public namespace: it is the engine's own time/seek implementation.

### `:core:domain` ↔ `:feature:*` & `:app`
- Authoritative Session: `@Singleton PlaybackSession` (`DefaultPlaybackSession` aggregate root bound in `DomainModule`) unifies foreground UI (`PlayerViewModel`, `MainActivityViewModel`) and background service (`PlaybackService`, `SessionPlayerAdapter`) over one state machine, owning `load`, `warmUp`, `navigate`, `handleAppBackground`/`handleAppForeground`, `handlePipDismissed`, `endSession`, and eager fact/state/checkpoint/auto-advance collection.
- `internal` Collaborators: `Playlist` (read-only interface) is implemented by `internal` `PlaylistStateHolder`, and session load-generation / recovery / sleep-timer state lives in `internal` `PlaybackSessionStateHolder` (both owned by `DefaultPlaybackSession`).
- Remaining UseCases (cross-repository coordination, shared invariants, or module boundaries): `SavePlaybackProgressUseCase`, `ObserveMediaFeedUseCase`, `ImportM3uPlaylistUseCase`, `BrowseRemoteDirectoryUseCase`, `SaveRemoteSourceUseCase`, `DeleteRemoteSourceUseCase`, `TestRemoteSourceUseCase`, `DiscoverSmbHostsUseCase`.
- `PlaybackServiceLauncher` port (`start`/`stop`, `NoOp` for tests): implemented in `:app` by `PlaybackServiceLauncherImpl`; keeps `:core:domain` free of Service lifecycle knowledge.

### `:core:navigation` ↔ `:feature:settings` & `:app`
- `Screen.MpvConfigEditor : Screen`
- `Screen.GestureSettings : Screen`

## Code Layout
- Existing conventions across Android Gradle modular structure:
  - Model definitions: `core/model/src/main/kotlin/dev/gyro/core/model/`
  - Repositories: `core/data/src/main/kotlin/dev/gyro/core/data/repository/`
  - Domain Layer: `core/domain/src/main/kotlin/dev/gyro/core/domain/`
  - Engine & Bridges: `core/engine/src/main/kotlin/dev/gyro/engine/`
  - Test Fakes & Mocks: `core/testing/src/main/kotlin/dev/gyro/core/testing/`
  - Strings & Design System: `core/designsystem/src/main/res/values/strings.xml`, `values-en/strings.xml`
  - Navigation Routes: `core/navigation/src/main/kotlin/dev/gyro/core/navigation/`
  - Settings UI: `feature/settings/src/main/kotlin/dev/gyro/feature/settings/`
  - Player UI & Gestures: `feature/player/src/main/kotlin/dev/gyro/feature/player/`
  - Service & App Entry: `app/src/main/kotlin/dev/gyro/player/`

### Module boundary & main-safety enforcement
`gyro.verify.boundaries` (build-logic) registers `verifyModuleBoundaries`, which strips comments and string literals from every module's `src/main/kotlin` and fails the build when any `import` or inline FQN reference crosses a forbidden layer:
- `:app` and `:feature:*` cannot touch `dev.gyro.core.database` or `dev.gyro.core.datastore`.
- `:core:domain` may use only `dev.gyro.engine.api.*` and `dev.gyro.engine.model.*`.
- `:feature:player` may use only `RenderController`, `VideoController`, `AudioController`, `TuningController` (the last three reached through `PlaybackSession`, never from `PlayerEngine`), `dev.gyro.engine.model.*`, and `dev.gyro.engine.trace.*` (no `PlayerEngine`).
- `:app` may use `dev.gyro.engine.model.*`, and may reference `GyroPlayerEngine` / `PlayerEngine` only inside `di/` (`PlayerModule`).
- `:core:datastore`, `:core:data`, `:core:engine-api`, `:core:domain`, `:feature:*`, and `:app` cannot import or reference `kotlinx.coroutines.Dispatchers`, relying instead on main-safe repositories and injected `@Dispatcher(GyroDispatchers.*)`.
It is wired into the root `check` task and `:app:preBuild`, so it runs on `assembleDebug`/`build`. Test sources are out of scope on purpose. The rules live in `build-logic/convention/.../ModuleBoundaryPlugin.kt`.

## Release Gates
Pre-release decisions that must be revisited before the first public release. This section records the decision, not a migration plan.

| Gate | Current decision | Re-evaluate before |
|---|---|---|
| Room schema versioning | Pre-release builds keep `fallbackToDestructiveMigration`: no migrations are written, and any schema change may drop local playback history, progress, favorites and remote sources. | The first public release: enable `exportSchema`, add `v1 -> v2` migration coverage, or explicitly record that wiping data on the first public version is acceptable. |

## Known Issues / TODO

### High-frame-rate sources judder

Status: resolved. A 93fps clip kept juddering until two things were corrected; both were measured on
device (PLK110, Adreno 840, Android 17).

Root causes:
- The platform reports 120Hz - `Display.mode.refreshRate` and `Display.refreshRate` agree - while
  SurfaceFlinger composites this window at 90. mpv was given 120 and scheduled every frame for a grid
  the panel never produces.
- `eglSwapBuffers` does not wait for vsync on Android; it only blocks when the buffer queue is full,
  so frames reached the compositor at an arbitrary phase and were sampled by whichever refresh came
  next. mpv-android gets the equivalent pacing from vo_gpu's own swapchain.

The fix (commit 5da826b):
- `GyroSurfaceView.measureDisplayRate` samples Choreographer frame callbacks and reports the median
  interval to `GyroPlayerEngine.onDisplayRefreshRateMeasured`, which sets mpv's `display-fps`
  property at runtime. The median matters: one lost frame would otherwise skew the rate, which is
  the very failure being fixed.
- The render loop passes `MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME` and forwards mpv's `target_time` to
  `eglPresentationTimeANDROID` before each swap. The symbol is resolved lazily, so devices without
  `EGL_ANDROID_presentation_time` keep the previous behaviour.
- `framedrop=vo`, mpv's recommended mode, instead of `decoder+vo`.

Measured after the fix: video-output drops 0 across a 14s run of the 93fps clip (was ~28/s), and the
presented rate aligned with the measured 90Hz rather than the reported 120.

Notes for later:
- `dumpsys SurfaceFlinger`'s `vsyncRate` and the platform refresh-rate APIs are both unreliable on
  this device; measure with Choreographer instead.
- If judder returns, log `frame-drop-count` while playing: a growing count means mpv is dropping, a
  static count with visible judder means the compositor is discarding frames we still submit.

### HDR output (gpu-next is unreachable)

Status: HDR10/HLG lighting is wired end to end. gpu-next — and therefore Dolby Vision — cannot be
enabled with the shipped dependency at all, so the code carries no switch for it.

- `dev.jdtech.mpv:libmpv:1.0.0` bundles **mpv v0.41.0**, whose render API only exposes
  `libmpv_gpu` (`video/out/gpu/libmpv_gpu.c`). `MPV_RENDER_PARAM_BACKEND` does not exist in
  `render.h` (the enum ends at `SW_POINTER = 20`), and unknown render params are skipped silently,
  so `vo-backend=gpu-next` returns success while the session keeps running `vo_gpu`. Upstream
  support is still an open draft (mpv-player/mpv#16818), absent from v0.42.0 as well.
- Because the render path pins `vo=libmpv` with `gpu-api=opengl`, `vo` is a protected mpv.conf key
  and the engine never reads a renderer choice from settings. There is no `voRenderer` field, no
  `gpu-next` preset and no `GPU_NEXT_RENDER_API_SUPPORTED` flag to keep in sync — adding the
  backend later means changing the render path itself, not flipping a constant.
- Dolby Vision sources are still detected: `VideoGeometryCoordinator` skips PQ hardware lighting
  for Profile 5 (ICtCp), which vo_gpu would otherwise render with a strong purple/green tint. They
  play as tone-mapped SDR, not as DV.
- HDR path: `hdr-capable` (a fake option intercepted in `jni.rs`) tells the EGL layer to pick a
  10-bit config before the first surface exists; `hdr-output` still drives the per-file decision.
  `EGL_GL_COLORSPACE_BT2020_PQ` is requested in `SurfaceSlot::create_window_surface` for every
  creation path (attach, format-change rebuild, recovery).
- The window surface carries its colourspace, so `GyroSurfaceView.surfaceChanged` asks for a
  rebuild (`RenderCommand::RebuildSurface`) when the buffer format flips between 8-bit and 10-bit.
- `displayHdrCapable` (`VideoGeometryCoordinator.setDisplayHdrCapable`, fed by `Display.isHdr`)
  gates PQ output itself, not just the window colour mode: on an SDR panel mpv must tone-map
  instead of being told `target-trc=pq`.
- Switching the renderer or the HDR mode at runtime cannot re-pick the EGL config; it is chosen
  once per render thread, so a mode change that needs 10 extra bits takes effect on next start.
