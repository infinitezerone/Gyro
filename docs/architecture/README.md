# Gyro Architecture

> Machine-verified architecture documentation for **Gyro**.
> Static topology, routes, database schema, JNI contracts, session phases, and managed options are extracted directly from code via [`scripts/sync_architecture_diagrams.py`](../../scripts/sync_architecture_diagrams.py).
> Dynamic sequence/state diagrams carry symbol anchors (`<!-- SYMBOLS: ... -->`) verified in CI.

## Subsystems

| Document | Scope | Key Modules |
|---|---|---|
| [Playback Engine](playback-engine.md) | Kotlin ↔ Rust JNI, `libmpv` lifecycle, EGL/Vulkan backends, `MpvOption` | `:core:engine`, `:core:engine-api`, `crates/gyro-engine` |
| [Playback Session](playback-session.md) | `SessionPhase`, load orchestration, recovery policy, playlist & skip | `:core:domain` |
| [Data & Network](data-and-network.md) | Room v3 schema, MediaStore/SAF sync, SMB/WebDAV/OpenList relay & caching, `GyroClock` | `:core:data`, `:core:network`, `:core:database`, `:core:datastore` |
| [Player UI](player-ui.md) | `PlayerWindowLayout`, `PlayerGestureNode`, `ControlsGestureGuard`, HUD & overlays | `:feature:player`, `:core:designsystem` |
| [Home & Navigation](home-and-navigation.md) | Navigation 3 routes, per-tab ViewModels, `FolderId` boundary | `:app`, `:feature:home`, `:feature:library`, `:feature:remote`, `:feature:playlist`, `:feature:history`, `:feature:search`, `:core:navigation` |

## Global Module Topology & Enforced Boundaries

<!-- WATCH: settings.gradle.kts -->
<!-- WATCH: build-logic/convention/src/main/kotlin/dev/gyro/buildlogic/ModuleBoundaryPlugin.kt -->
<!-- GENERATED:MODULE_GRAPH:START -->
```mermaid
flowchart TB
  subgraph sg_app_shell["App Shell"]
    direction LR
    mod_app[":app"]
  end
  subgraph sg_feature_modules["Feature Modules"]
    direction LR
    mod_feature_home[":feature:home"]
    mod_feature_library[":feature:library"]
    mod_feature_remote[":feature:remote"]
    mod_feature_playlist[":feature:playlist"]
    mod_feature_history[":feature:history"]
    mod_feature_search[":feature:search"]
    mod_feature_player[":feature:player"]
    mod_feature_settings[":feature:settings"]
  end
  subgraph sg_domain_engine_contracts["Domain & Engine Contracts"]
    direction LR
    mod_core_domain[":core:domain"]
    mod_core_engine_api[":core:engine-api"]
    mod_core_engine[":core:engine"]
    mod_core_navigation[":core:navigation"]
  end
  subgraph sg_data_persistence["Data & Persistence"]
    direction LR
    mod_core_data[":core:data"]
    mod_core_network[":core:network"]
    mod_core_database[":core:database"]
    mod_core_datastore[":core:datastore"]
  end
  subgraph sg_foundation_test_support["Foundation & Test Support"]
    direction LR
    mod_core_designsystem[":core:designsystem"]
    mod_core_ui[":core:ui"]
    mod_core_common[":core:common"]
    mod_core_model[":core:model"]
    mod_core_testing[":core:testing"]
  end
  mod_app --> mod_core_common
  mod_app --> mod_core_data
  mod_app --> mod_core_database
  mod_app --> mod_core_datastore
  mod_app --> mod_core_designsystem
  mod_app --> mod_core_domain
  mod_app --> mod_core_engine
  mod_app --> mod_core_model
  mod_app --> mod_core_navigation
  mod_app --> mod_feature_history
  mod_app --> mod_feature_home
  mod_app --> mod_feature_library
  mod_app --> mod_feature_player
  mod_app --> mod_feature_playlist
  mod_app --> mod_feature_remote
  mod_app --> mod_feature_search
  mod_app --> mod_feature_settings
  mod_core_data -. api .-> mod_core_common
  mod_core_data -. api .-> mod_core_model
  mod_core_data --> mod_core_database
  mod_core_data --> mod_core_datastore
  mod_core_data --> mod_core_network
  mod_core_database --> mod_core_common
  mod_core_database --> mod_core_model
  mod_core_datastore --> mod_core_common
  mod_core_datastore --> mod_core_model
  mod_core_designsystem --> mod_core_common
  mod_core_designsystem --> mod_core_model
  mod_core_domain -. api .-> mod_core_engine_api
  mod_core_domain --> mod_core_common
  mod_core_domain --> mod_core_data
  mod_core_domain --> mod_core_network
  mod_core_engine -. api .-> mod_core_engine_api
  mod_core_engine -. api .-> mod_core_model
  mod_core_engine_api -. api .-> mod_core_model
  mod_core_engine_api --> mod_core_common
  mod_core_navigation -. api .-> mod_core_model
  mod_core_network -. api .-> mod_core_model
  mod_core_network --> mod_core_common
  mod_core_ui --> mod_core_common
  mod_core_ui --> mod_core_data
  mod_core_ui --> mod_core_designsystem
  mod_core_ui --> mod_core_domain
  mod_core_ui --> mod_core_model
  mod_feature_history --> mod_core_data
  mod_feature_history --> mod_core_designsystem
  mod_feature_history --> mod_core_domain
  mod_feature_history --> mod_core_model
  mod_feature_history --> mod_core_navigation
  mod_feature_history --> mod_core_ui
  mod_feature_home --> mod_core_data
  mod_feature_home --> mod_core_designsystem
  mod_feature_home --> mod_core_domain
  mod_feature_home --> mod_core_model
  mod_feature_home --> mod_core_navigation
  mod_feature_home --> mod_core_ui
  mod_feature_home --> mod_feature_library
  mod_feature_home --> mod_feature_playlist
  mod_feature_home --> mod_feature_remote
  mod_feature_library --> mod_core_data
  mod_feature_library --> mod_core_designsystem
  mod_feature_library --> mod_core_domain
  mod_feature_library --> mod_core_model
  mod_feature_library --> mod_core_navigation
  mod_feature_library --> mod_core_ui
  mod_feature_player --> mod_core_data
  mod_feature_player --> mod_core_designsystem
  mod_feature_player --> mod_core_domain
  mod_feature_player --> mod_core_engine_api
  mod_feature_player --> mod_core_model
  mod_feature_player --> mod_core_navigation
  mod_feature_player --> mod_core_ui
  mod_feature_playlist --> mod_core_data
  mod_feature_playlist --> mod_core_designsystem
  mod_feature_playlist --> mod_core_model
  mod_feature_playlist --> mod_core_navigation
  mod_feature_playlist --> mod_core_ui
  mod_feature_remote --> mod_core_data
  mod_feature_remote --> mod_core_designsystem
  mod_feature_remote --> mod_core_domain
  mod_feature_remote --> mod_core_model
  mod_feature_remote --> mod_core_navigation
  mod_feature_remote --> mod_core_ui
  mod_feature_search --> mod_core_data
  mod_feature_search --> mod_core_designsystem
  mod_feature_search --> mod_core_domain
  mod_feature_search --> mod_core_model
  mod_feature_search --> mod_core_navigation
  mod_feature_search --> mod_core_ui
  mod_feature_settings --> mod_core_data
  mod_feature_settings --> mod_core_designsystem
  mod_feature_settings --> mod_core_model
  mod_feature_settings --> mod_core_navigation
  mod_feature_settings --> mod_core_ui

  %% Enforced forbidden boundaries from ModuleBoundaryPlugin.kt
  mod_core_domain -. "forbidden: :core:engine impl" .-x mod_core_engine
  mod_feature_player -. "forbidden: PlayerEngine" .-x mod_core_engine
  mod_core_engine -. "forbidden: data/domain" .-x mod_core_data
```
<!-- GENERATED:MODULE_GRAPH:END -->

## Enforced Architectural Guardrails

All checks below run in Gradle `check`, `:app:preBuild`, and CI:

- **`:verifyModuleBoundaries`**: Enforces module isolation and `engineAllowlist` (for example `:core:domain` sees only `:core:engine-api`, `:feature:player` sees only `RenderController` + engine models, and `Dispatchers` hardcoding is blocked in Domain/Data/Network/Features). Leaf features (`:feature:library`, `:feature:remote`, `:feature:playlist`, `:feature:history`, `:feature:search`) may not reference each other, and `:feature:home` may only compose the three Tab modules.
- **`:verifyUiTokens`**: Blocks raw `Color(...)` palette declarations inside `:feature:*` modules; tokens live in `:core:designsystem`.
- **`:verifyJniContract`**: Enforces 1:1 method name and JNI descriptor parity across `GyroNative.kt`, `jni.rs`, and `events.rs`.
- **`:verifyPureJvmMinSdkApi`**: Prevents Android API 33+/34+ JDK overloads inside pure-JVM `:core:model` (`minSdk = 29`).
- **Diagram Sync Check**: `python scripts/sync_architecture_diagrams.py --check` verifies generated blocks and symbol anchors.

## Keeping Diagrams Synchronized

```bash
# Regenerate all extracted Mermaid diagrams and verify symbol anchors
python scripts/sync_architecture_diagrams.py --write

# CI verification mode (fails with exit code 1 if any block is stale or any symbol is missing)
python scripts/sync_architecture_diagrams.py --check
```
