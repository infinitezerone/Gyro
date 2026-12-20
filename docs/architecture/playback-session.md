# Playback Session, Recovery & Queue

## Module Ego Graph

<!-- GENERATED:EGO_SESSION:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the layer overview and the per-feature dependency matrix._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
    mod_core_ui[":core:ui"]
    mod_feature_history[":feature:history"]
    mod_feature_home[":feature:home"]
    mod_feature_library[":feature:library"]
    mod_feature_player[":feature:player"]
    mod_feature_remote[":feature:remote"]
    mod_feature_search[":feature:search"]
    mod_feature_settings[":feature:settings"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_core_domain[":core:domain"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_common[":core:common"]
    mod_core_data[":core:data"]
    mod_core_engine_api[":core:engine-api"]
    mod_core_network[":core:network"]
  end
  mod_app --> mod_core_domain
  mod_core_domain --> mod_core_common
  mod_core_domain --> mod_core_data
  mod_core_domain -. api .-> mod_core_engine_api
  mod_core_domain --> mod_core_network
  mod_core_ui --> mod_core_domain
  mod_feature_history --> mod_core_domain
  mod_feature_home --> mod_core_domain
  mod_feature_library --> mod_core_domain
  mod_feature_player --> mod_core_domain
  mod_feature_remote --> mod_core_domain
  mod_feature_search --> mod_core_domain
  mod_feature_settings --> mod_core_domain
```
<!-- GENERATED:EGO_SESSION:END -->

## `SessionPhase` State Machine

<!-- GENERATED:SESSION_PHASES:START -->
```mermaid
stateDiagram-v2
  [*] --> Idle
  Idle --> Resolving: MediaLoadOrchestrator.load()
  Resolving --> AwaitingSurface: resolved URI + options
  AwaitingSurface --> Submitting: Surface attached
  Submitting --> Loaded: FILE_LOADED event (matching epoch)
  Resolving --> Failed: source / IO error
  Submitting --> Failed: mpv load error
  Failed --> Resolving: PlaybackRecoveryPolicy retry
  Loaded --> Idle: stop / release
```
<!-- GENERATED:SESSION_PHASES:END -->

## Session Orchestration & Recovery Flow

<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/DefaultPlaybackSession.kt::DefaultPlaybackSession -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/MediaLoadOrchestrator.kt::MediaLoadOrchestrator,load -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/PlaybackRecoveryPolicy.kt::PlaybackRecoveryPolicy,decide,RetryAfterDelay -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/PlaylistStateHolder.kt::PlaylistStateHolder -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/SessionSkipCoordinator.kt::SessionSkipCoordinator -->
```mermaid
sequenceDiagram
  participant Caller as PlayerViewModel / UI
  participant Session as DefaultPlaybackSession
  participant Load as MediaLoadOrchestrator
  participant Queue as PlaylistStateHolder
  participant Recovery as PlaybackRecoveryPolicy
  participant Skip as SessionSkipCoordinator
  participant Engine as PlayerEngine (:core:engine-api)

  Caller->>Session: play(PlaybackSource)
  Session->>Queue: resolve active playlist & item
  Session->>Load: load(PlaybackSource)
  Load->>Engine: prepare / load(MediaItem, startPositionMs)
  Engine-->>Session: PlaybackFact (EndFileError / SourceUnavailable)
  Session->>Recovery: decide(fact, budget, isNetworkSource)
  alt RetryAfterDelay (transient mid-stream network error)
    Recovery-->>Session: RetryAfterDelay(delayMs)
    Session->>Load: reload at last known position
  else Playback active
    Engine-->>Session: position & chapter updates
    Session->>Skip: evaluate intro / outro auto-skip
  end
```

## DLNA Casting & Local/Remote Handover

`CastController` is owned by `PlaybackSession` as its `cast` sub-facade (matching `queue` and `skip`), keeping `PlayerViewModel` and `SessionPlayerAdapter` bound to a single `PlaybackSession` aggregate rather than branching on separate local vs. remote controllers.

<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/PlaybackSession.kt::PlaybackSession,cast -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/cast/CastController.kt::CastController,castCurrentMedia,disconnect -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/cast/DefaultCastController.kt::DefaultCastController,LocalPlaybackHost -->
<!-- SYMBOLS: core/domain/src/main/kotlin/dev/gyro/core/domain/session/DefaultPlaybackSession.kt::DefaultPlaybackSession,endSession -->
```mermaid
sequenceDiagram
  participant UI as PlayerViewModel / Media3 Adapter
  participant Session as DefaultPlaybackSession
  participant Cast as DefaultCastController
  participant Network as DlnaControlClient & CastMediaServer
  participant Service as PlaybackServiceLauncher

  UI->>Session: cast.castCurrentMedia(device)
  Session->>Cast: attachLocalHost(LocalPlaybackHost) at init
  Cast->>Session: snapshot() & pauseLocal()
  Cast->>Network: resolveForCast() & startServingSession()
  Cast->>Network: setMediaAndPlay(device, serveUrl, subtitleUrl)
  Cast->>Service: start() (keep LAN proxy alive in background)
  Cast->>Network: getSinkProtocolInfo(device) (best effort, non-blocking)
  Network-->>Cast: SinkProtocolInfo formats -> Connected.sinkProtocolInfo

  loop While casting active
    Network-->>Cast: poll transport state, position, volume
    Cast-->>Session: project state, isPlaying, playbackState, timePosMs
    UI->>Session: play() / pause() / seekTo()
    Session->>Cast: route transport actions to DLNA
  end

  alt Source switch (load) or session exit (endSession)
    Session->>Cast: disconnect(resumeLocal = false)
    Cast->>Network: stop(device) & stop media server
    Session->>Service: stop() if session ended
  else User taps resume on phone
    UI->>Session: cast.disconnect(resumeLocal = true)
    Cast-->>Session: onCastDisconnected(uri, positionMs, resumeLocal = true)
  end
```
