---
name: gyro-material-icon
description: >-
  Add, replace, or remove Material Symbols Rounded vector icons in Gyro's
  `:core:designsystem` (`GyroIcons.kt` and `res/drawable/ic_*.xml`). Load BEFORE
  creating or modifying any `ic_*.xml` drawable or editing `GyroIcons`.
---

# Gyro Material Icon Workflow

Icons in `:core:designsystem` are enforced by `GyroIconsTest`: 24dp, `960x960`
viewport, `#FFFFFFFF` fill, exact 1:1 registry parity, and strict
`autoMirrored` classification.

1. **Reuse Before Adding**
   - Check [GyroIcons.kt](../../../core/designsystem/src/main/kotlin/dev/gyro/core/designsystem/icon/GyroIcons.kt) before adding a new drawable.
   - Never hand-write `android:pathData` or copy arbitrary SVGs from other icon packs.

2. **Generate & Register via Script**
   - Run `python3 scripts/add_material_icon.py <symbol_name> [options]`:
     - `--name <KotlinName>`: property name in `GyroIcons` (default: PascalCase of `<symbol_name>`).
     - `--drawable <ic_xxx>`: resource name (default: `ic_<symbol_name>`).
     - `--fill 0|1`: `1` (filled, default) or `0` (outline, for off/unselected variants).
     - `--wght 300|500`: default `500` (`300` only for fine outline variants like `ic_playlist_play_outline`).
     - `--auto-mirrored`: pass ONLY for directional icons (arrows, back, sort, volume, repeat, help); adds `android:autoMirrored="true"` and updates `expectedDirectionalIcons` in `GyroIconsTest.kt`.
     - `--dry-run`: preview URL, XML, and target count before writing.
   - The script fetches the official Material Symbols Rounded SVG from `fonts.gstatic.com`, shifts `0 -960 960 960` coordinates into `0 0 960 960`, writes `ic_*.xml`, registers `Res`/`GyroIcons`/`allDrawableNames`/`allDrawableIds`, and updates the count assertions in `GyroIconsTest.kt`.

3. **Removing or Renaming an Icon**
   - Keep `res/drawable/ic_*.xml`, `GyroIcons.Res`, `GyroIcons` properties, `allDrawableNames`, `allDrawableIds`, `expectedDirectionalIcons`, and the count assertions in `GyroIconsTest.kt` strictly 1:1.

4. **Verify**
   - Run `./gradlew :core:designsystem:testDebugUnitTest --tests "*.GyroIconsTest"` before committing.
