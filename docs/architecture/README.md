# Gyro Architecture

> Machine-verified architecture documentation for **Gyro**.
> Static topology, routes, database schema, JNI contracts, session phases, and managed options are extracted directly from code via [`scripts/sync_architecture_diagrams.py`](../../scripts/sync_architecture_diagrams.py).
> Dynamic sequence/state diagrams carry symbol anchors (`<!-- SYMBOLS: ... -->`) verified in CI.

## Subsystems

| Document | Scope | Key Modules |
|---|---|---|
| [Project Overview](overview.md) | Auto-generated radar: module sizes, oversized files, feature specs, open todos, manifest components, `UserSettings` | Entire repo |
| [Playback Engine](playback-engine.md) | Kotlin ↔ Rust JNI, `libmpv` lifecycle, EGL/Vulkan backends, `MpvOption` | `:core:engine`, `:core:engine-api`, `crates/gyro-engine` |
| [Playback Session](playback-session.md) | `SessionPhase`, load orchestration, recovery policy, playlist, skip & DLNA cast handover | `:core:domain` |
| [Data & Network](data-and-network.md) | Room v5 schema, MediaStore/SAF sync, SMB/WebDAV/OpenList relay, DLNA discovery & proxy, `GyroClock` | `:core:data`, `:core:network`, `:core:database`, `:core:datastore` |
| [Player UI](player-ui.md) | `PlayerWindowLayout`, `PlayerGestureNode`, `ControlsGestureGuard`, HUD, overlays & cast sheets | `:feature:player`, `:core:designsystem` |
| [Home & Navigation](home-and-navigation.md) | Navigation 3 routes, per-tab ViewModels, `FolderId` boundary | `:app`, `:feature:library`, `:feature:remote`, `:feature:playlist`, `:feature:history`, `:feature:search`, `:core:navigation` |

## Global Module Topology & Enforced Boundaries

<!-- WATCH: settings.gradle.kts -->
<!-- WATCH: build-logic/convention/src/main/kotlin/dev/gyro/buildlogic/ModuleBoundaryPlugin.kt -->
![Module layers](img/module-layers.svg)

The overview collapses every `feature → core` edge into a single inter-layer arrow. Those edges
all terminate on the same handful of core modules, so drawing them one by one added no information
while consuming most of the canvas — the reclaimed space now carries layer size and constraints.
The counts in the image are generated from `settings.gradle.kts` and the module build scripts.

### Declared feature dependencies

Cross-checked against imports. `⚠` marks a dependency the build script declares but no main source
imports — `AndroidFeatureConventionPlugin` injects `:core:model`, `:core:data`, `:core:navigation`,
`:core:designsystem` and `:core:ui` into every feature, so a few are expected to go unused.

<!-- GENERATED:MODULE_MATRIX:START -->
| Module | `core:aisubtitle` | `core:data` | `core:designsystem` | `core:domain` | `core:engine-api` | `core:model` | `core:playback` | `core:ui` |
| --- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `:feature:library` |  | ✓ | ✓ | ✓ |  | ✓ |  | ✓ |
| `:feature:remote` |  | ✓ | ✓ | ✓ |  | ✓ |  | ✓ |
| `:feature:playlist` |  | ✓ | ✓ |  |  | ✓ |  | ✓ |
| `:feature:history` |  | ✓ | ✓ | ✓ |  | ✓ |  | ✓ |
| `:feature:search` |  | ✓ | ✓ | ✓ |  | ✓ |  | ✓ |
| `:feature:downloads` |  | ✓ | ✓ |  |  | ✓ |  | ✓ |
| `:feature:browser` |  | ✓ | ✓ | ⚠ |  | ✓ |  | ✓ |
| `:feature:player` | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| `:feature:settings` | ✓ | ✓ | ✓ |  |  | ✓ |  | ✓ |
| **dependents** | 2 | 9 | 9 | 6 | 1 | 9 | 1 | 9 |

`✓` declared and imported · `⚠` declared but no main source imports it (injected by the feature convention plugin) · blank = not declared

**Declared-but-unused candidates** — swept in by the convention plugin:

- `:core:domain` — unused in 1 feature: `browser`
<!-- GENERATED:MODULE_MATRIX:END -->

## Enforced Architectural Guardrails

All checks below run in Gradle `check`, `:app:preBuild`, and CI:

- **`:verifyModuleBoundaries`**: Enforces module isolation and `engineAllowlist` (for example `:core:domain` sees only `:core:engine-api`, `:feature:player` sees only `RenderController` + engine models, and `Dispatchers` hardcoding is blocked in Domain/Data/Network/Features). Leaf features (`:feature:library`, `:feature:remote`, `:feature:playlist`, `:feature:history`, `:feature:search`, `:feature:downloads`) may not reference each other.
- **`:verifyUiTokens`**: Blocks raw `Color(...)` palette declarations inside `:feature:*` modules; tokens live in `:core:designsystem`.
- **`:verifyJniContract`**: Enforces 1:1 method name and JNI descriptor parity across `GyroNative.kt`, `jni.rs`, and `events.rs`.
- **`:verifyPureJvmMinSdkApi`**: Prevents Android API 33+/34+ JDK overloads inside pure-JVM `:core:model` (`minSdk = 29`).
- **Diagram Sync Check**: `python scripts/sync_architecture_diagrams.py --check` verifies generated blocks and symbol anchors.

## Keeping Diagrams Synchronized

```bash
# Regenerate every generated block and the module layer SVG, then verify symbol anchors
python scripts/sync_architecture_diagrams.py --write

# CI verification mode (fails with exit code 1 if any block, the SVG, or any symbol is stale)
python scripts/sync_architecture_diagrams.py --check
```

Generated artifacts are the `<!-- GENERATED:* -->` blocks in these documents plus
`img/module-layers.svg`, which is committed so GitHub renders it without a Mermaid round trip.
