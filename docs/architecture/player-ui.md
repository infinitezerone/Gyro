# Player UI, Window Layout & Gestures

## Module Ego Graph

<!-- GENERATED:EGO_PLAYER_UI:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the layer overview and the per-feature dependency matrix._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_feature_player[":feature:player"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_aisubtitle[":core:aisubtitle"]
    mod_core_data[":core:data"]
    mod_core_designsystem[":core:designsystem"]
    mod_core_domain[":core:domain"]
    mod_core_engine_api[":core:engine-api"]
    mod_core_model[":core:model"]
    mod_core_playback[":core:playback"]
    mod_core_ui[":core:ui"]
  end
  mod_app --> mod_feature_player
  mod_feature_player --> mod_core_aisubtitle
  mod_feature_player --> mod_core_data
  mod_feature_player --> mod_core_designsystem
  mod_feature_player --> mod_core_domain
  mod_feature_player --> mod_core_engine_api
  mod_feature_player --> mod_core_model
  mod_feature_player --> mod_core_playback
  mod_feature_player --> mod_core_ui
```
<!-- GENERATED:EGO_PLAYER_UI:END -->

## Adaptive Window Layout & Gesture Dispatch

<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/PlayerWindowLayout.kt::PlayerWindowLayout,rememberPlayerWindowLayout -->
<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/gesture/PlayerGestureNode.kt::PlayerGestureNode -->
<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/gesture/ControlsGestureGuard.kt::ControlsGestureGuardMetrics,isInControlsBrightnessVolumeGuardZone -->
<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/component/PlayerControlsOverlay.kt::PlayerControlsOverlay -->
<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/component/PlayerHudOverlay.kt::PlayerHudOverlay,LevelHudMorphState -->
```mermaid
flowchart TB
  Win["rememberGyroWindowMetrics() + LocalConfiguration"] --> Layout["PlayerWindowLayout (single source of truth)"]
  Layout --> Controls["PlayerControlsOverlay (TopBar / BottomBar / Lock / Shot)"]
  Layout --> Hud["PlayerHudOverlay (Scrub preview + LevelHudMorphState)"]
  Layout --> Guard["computeControlsGestureGuardMetrics()"]

  Pointer["Raw Pointer Events"] --> Gesture["PlayerGestureNode (Modifier.Node)"]
  Guard --> Check{"isInControlsBrightnessVolumeGuardZone?"}
  Check -->|"Inside visible chrome"| GestureIgnored["Pass through to Compose buttons"]
  Check -->|"Clear canvas"| Dispatch["DragAxisResolver -> Seek / Brightness / Volume / Pan / DoubleTap"]
```

## DLNA Cast Picker & Remote Control Overlay

`PlayerViewModel` delegates discovery and renderer actions directly to `session.cast`, while transport actions (`togglePlayPause`, `seekTo`, `seekRelative`) and projected playback progress continue to flow through `PlaybackSession` so `PlayerScreen` renders a single unified control state.

<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/component/CastDevicePickerSheet.kt::CastDevicePickerSheet -->
<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/component/CastControlOverlay.kt::CastControlOverlay -->
<!-- SYMBOLS: feature/player/src/main/kotlin/dev/gyro/feature/player/PlayerViewModel.kt::PlayerViewModel,castSessionState,castToDevice -->
- **`CastDevicePickerSheet`**: Bottom sheet triggered from `PlayerTopBar` / Settings hub; drives `startCastDiscovery()` / `stopCastDiscovery()`, selects a `CastDevice`, disconnects active cast, or opens Android system wireless display settings as fallback.
- Opening the cast picker, switching devices, and rescanning pass through the runtime `ACCESS_LOCAL_NETWORK` permission gate on Android 17. A denial shows the shared local-network permission notice instead of silently presenting an empty device list.
- **`CastControlOverlay`**: Shown when `castSessionState` is not `Disconnected` (outside PiP/hidden chrome), replacing the local buffering spinner with connecting/connected/error feedback, TV volume slider & mute toggle, quick seek, retry, "Resume on phone", and stop-cast actions. While connected it also previews up to four distinct sink MIME types reported through `ConnectionManager:GetProtocolInfo`, with common video/audio formats first and the total reported distinct count; the details dialog still lists all reported types. Missing or failed capability queries simply show no format summary.

## Multi-Form-Factor Layout Verification

- [`PlayerLayoutContractTest`](../../feature/player/src/test/kotlin/dev/gyro/feature/player/component/PlayerLayoutContractTest.kt) renders `PlayerControlsOverlay` + `PlayerHudOverlay` under Robolectric across Phone Portrait (`411x891dp`), Phone Landscape (`891x411dp`), and Large Screen (`840x900dp`), asserting non-overlapping bars, landscape side insets, `showOrientationToggle` visibility, and real-pixel alignment with `ControlsGestureGuardMetrics`.
- [`CastPlayerUiTest`](../../feature/player/src/test/kotlin/dev/gyro/feature/player/CastPlayerUiTest.kt) verifies `PlayerViewModel` routing through `PlaybackSession` / `session.cast` and Compose interactions for `CastDevicePickerSheet` and `CastControlOverlay`.

## See Also

- Playback & UI state ownership boundaries: [`docs/player_state_ownership.md`](../player_state_ownership.md)
