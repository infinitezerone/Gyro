# Gyro — Constraints, Release Gates & Failure History

Code is the single source of truth. This file records only what code cannot express:
the prohibitions a type system cannot enforce, the gates that must be re-evaluated
before a public release, and the failure analyses that would be expensive to rebuild
from scratch if the symptom returned.

Module inventories, feature lists, milestone tables, and directory conventions are
deliberately absent — they are derivable from `settings.gradle.kts`, the per-module
build scripts, and git history. Anything restated here would drift.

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

## Module Boundary & Main-Safety Enforcement

`gyro.verify.boundaries` (build-logic) registers `verifyModuleBoundaries`, which strips comments and string literals from every module's `src/main/kotlin` and fails the build when any `import` or inline FQN reference crosses a forbidden layer:
- `:app` and `:feature:*` cannot touch `dev.gyro.core.database` or `dev.gyro.core.datastore`.
- `:core:designsystem` stays business-free: it cannot see `dev.gyro.core.data`, `dev.gyro.core.domain`, or `dev.gyro.core.ui`. Shared *business* UI (thumbnails, media/folder cards, action-result feedback) lives in `:core:ui`, which may see `designsystem`/`model`/`data`/`domain` but not persistence, the engine, or any feature.
- Leaf features (`:feature:library`, `:feature:remote`, `:feature:playlist`, `:feature:history`, `:feature:search`) must not reference each other; anything two of them need moves down into `:core:ui` (UI) or `:core:domain`/`:core:model` (logic).
- `:feature:home` is a pure 3-Tab shell: it may compose `:feature:library`, `:feature:remote`, and `:feature:playlist`, and may not reference `:feature:history`, `:feature:search`, `:feature:player`, or `:feature:settings`.
- `:core:domain` may use only `dev.gyro.engine.api.*` and `dev.gyro.engine.model.*`.
- `:feature:player` may use only `RenderController`, `VideoController`, `AudioController`, `TuningController` (the last three reached through `PlaybackSession`, never from `PlayerEngine`), `dev.gyro.engine.model.*`, and `dev.gyro.engine.trace.*` (no `PlayerEngine`).
- `:app` may use `dev.gyro.engine.model.*`, and may reference `GyroPlayerEngine` / `PlayerEngine` only inside `di/` (`PlayerModule`).
- `:core:datastore`, `:core:data`, `:core:engine-api`, `:core:domain`, `:feature:*`, and `:app` cannot import or reference `kotlinx.coroutines.Dispatchers`, relying instead on main-safe repositories and injected `@Dispatcher(GyroDispatchers.*)`.

It is wired into the root `check` task and `:app:preBuild`, so it runs on `assembleDebug`/`build`. Test sources are out of scope on purpose. The rules live in `build-logic/convention/.../ModuleBoundaryPlugin.kt`.

## Release Gates

Production invariants and schema rules enforced on public builds (`v1.0.0+`).

| Gate | Current invariant | Verified by |
|---|---|---|
| Room schema migrations | Shipped builds start at schema `v3` (`exportSchema = true`). Destructive fallback applies only to pre-release `v1`/`v2` schemas and explicit downgrades; every `v3+` upgrade requires an explicit `Migration` and matching exported JSON under `core/database/schemas/`. | `GyroDatabaseMigrationTest` |

## Resolved Failures & Their Diagnostics

Both entries below are closed. They stay because the symptom, the root cause, and the
way to tell the two failure modes apart are not recoverable from the fix itself.

### High-frame-rate sources judder

Status: resolved. A 93fps clip kept juddering until two things were corrected; both were measured on
reference test device (Adreno 840, Android 17).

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

### HDR output and renderer backends

Status: HDR10/HLG lighting is wired end to end, and `gpu-next` (libplacebo) is the preferred
renderer.

This section replaces an earlier note that concluded `gpu-next` was unreachable. That held only for
the prebuilt `dev.jdtech.mpv:libmpv:1.0.0` AAR, which bundled mpv v0.41.0. The shipped `libmpv.so`
is built by this repo's `build-mpv-libs` workflow from mpv master plus `patches/mpv/*.patch`
(v0.42.0 at the time of writing) and does contain libplacebo.

Worth keeping from the old note is the failure mode, not the conclusion: the renderer is selected
with `MPV_RENDER_PARAM_RENDERER` carrying a `"gpu"` / `"gpu-next"` string.
`MPV_RENDER_PARAM_BACKEND` does not exist in `render.h`, and unknown render params are skipped
silently, so asking for `vo-backend=gpu-next` returns success while the session keeps running
`vo_gpu`. Silent success on a wrong param is what to look for when a backend "seems enabled but
isn't".

Backend selection (`render/frame.rs`):

- The selected backend (`gpu` by default, or `gpu-next`) is the only one tried; neither falls back
  automatically. The backend snapshot carries the mpv error and attempted tier so the UI can
  surface a failure and offer a switch to `gpu` after a `gpu-next` failure — the only case where
  "switch to gpu" means anything.
- `native_set_render_backend` only records the desired backend. It takes effect the next time a
  render context is created; a running session does not re-pick its EGL config, so a change that
  needs 10 extra bits applies on the next surface attach, not immediately.

Hybrid transform: when `gpu-next` is active and the transform is non-identity, `render/blit.rs`
renders offscreen into an FBO and blits with a 2D matrix quad, keeping scale / rotation / pan /
hFlip exact without a black flash.

HDR path:

- `hdr-capable` (a fake option intercepted in `jni.rs`) drives `prefer_10bit`, which picks the EGL
  config before any surface exists. The config is chosen once per render thread, so it cannot be
  re-picked mid-session.
- `EGL_GL_COLORSPACE_BT2020_PQ` is requested for PQ output on every window-surface creation path
  (attach, format-change rebuild, recovery).
- The window surface carries its colourspace, so a buffer-format flip between 8-bit and 10-bit asks
  for `RenderCommand::RebuildSurface` through `requestSurfaceRebuild()`.
- Dolby Vision is never passed through: Profile 5 is ICtCp, which `vo_gpu` cannot convert cleanly
  (it would render with a strong purple/green tint), so DV sources play as tone-mapped SDR. That
  decision lives in `HdrOutputPlanner`, not in the geometry coordinator.

### Direct-link video playback OOM via Coil network fetcher

Status: resolved. Opening a direct `http(s)` video link (network link dialog, saved link, M3U entry)
could exhaust the 256 MB Java heap within seconds; the crash surfaced on arbitrary threads
(`Choreographer.onVsync`, `DefaultDispatcher-worker`) and repeated on every player/history visit.

Root cause: `coil-network-okhttp` was added for OpenList `thumb` image URLs, and Coil 3's
ServiceLoader registered its `NetworkFetcher` into every `ImageLoader` in the process. The local
video thumbnail loader (`VideoThumbnailLoader`) and poster path (`DefaultThumbnailRepository.getArtwork`)
were then handed the playing media's own URI; for a direct `http(s)` video that URL is the video
stream, so Coil downloaded the whole body while looking for an image. HPROF dumps of the crash
showed ~6,800 live 8 KB Okio segments and `coil3.network.NetworkFetcher` requests against the video
URL.

The fix:
- `coil-network-okhttp` is gone; remote image thumbnails go through an explicit `RemoteThumbnailLoader`
  whose `BoundedOkHttpNetworkClient` rejects non-image responses and caps bodies at 8 MB.
- `VideoThumbnailLoader` has no network fetcher and allowlists only local media schemes
  (`content`, `file`, `android.resource`, `asset`); `DefaultThumbnailRepository` refuses non-local
  URIs for both frames and artwork.

Notes for later:
- `android.net.Uri` carries no notion of "local video frame" vs "remote image" vs "video stream";
  any new thumbnail/poster path must go through one of the two loaders above instead of building
  its own `ImageRequest`/`AsyncImage` with a media URI.
- A direct `http(s)` video no longer gets a poster/notification artwork (placeholder only); if that
  is ever wanted, use bounded range extraction or the first rendered frame, never Coil's generic
  fetch.

