# Player UI, Window Layout & Gestures

## Module Ego Graph

<!-- GENERATED:EGO_PLAYER_UI:START -->
_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) for the full module graph._

```mermaid
flowchart LR
  subgraph sg_callers["Callers (→ Focus)"]
    mod_app[":app"]
  end
  subgraph sg_focus["Subsystem Focus"]
    mod_feature_player[":feature:player"]
  end
  subgraph sg_deps["Direct Dependencies (Focus →)"]
    mod_core_data[":core:data"]
    mod_core_designsystem[":core:designsystem"]
    mod_core_domain[":core:domain"]
    mod_core_engine_api[":core:engine-api"]
    mod_core_model[":core:model"]
    mod_core_navigation[":core:navigation"]
    mod_core_ui[":core:ui"]
  end
  mod_app --> mod_feature_player
  mod_feature_player --> mod_core_data
  mod_feature_player --> mod_core_designsystem
  mod_feature_player --> mod_core_domain
  mod_feature_player --> mod_core_engine_api
  mod_feature_player --> mod_core_model
  mod_feature_player --> mod_core_navigation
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

## Multi-Form-Factor Layout Verification

- [`PlayerLayoutContractTest`](../../feature/player/src/test/kotlin/dev/gyro/feature/player/component/PlayerLayoutContractTest.kt) renders `PlayerControlsOverlay` + `PlayerHudOverlay` under Robolectric across Phone Portrait (`411x891dp`), Phone Landscape (`891x411dp`), and Large Screen (`840x900dp`), asserting non-overlapping bars, landscape side insets, `showOrientationToggle` visibility, and real-pixel alignment with `ControlsGestureGuardMetrics`.

## See Also

- Playback & UI state ownership boundaries: [`docs/player_state_ownership.md`](../player_state_ownership.md)
