---
name: gyro-ui-design
description: >-
  Gyro Compose UI design, component routing, token guardrails, and SharedTransitionLayout
  motion rules. Load BEFORE creating or modifying Compose UI components, list/grid views,
  motion transitions, or visual tokens.
---

# Gyro UI Design & Motion Guardrails

## 1. Designsystem Component Routing

All shared UI primitives live under `core/designsystem/src/main/kotlin/dev/gyro/core/designsystem/component/` in 7 semantic subpackages:

| Subpackage | Contents |
| :--- | :--- |
| `chrome/` | Top bars, bottom bars, navigation shells, search/filter bars |
| `media/` | `GyroFolderIcon`, `GyroCompactFolderIcon`, `MediaFolderRow`, `MediaItemCard`, `MediaGridCards` |
| `selection/` | Selection badges, multi-select bars, check overlays |
| `control/` | Buttons, pills, toggles, `ExpressiveMotion` (`rememberViewModeMotionSpecs`, `viewModeSharedContentTransform`) |
| `overlay/` | `GyroFloatingMenu`, dialogs, sheets, menus |
| `settings/` | Settings rows, groups, preference controls |
| `platform/` | Android/platform-specific UI bridges |

## 2. Visual & Token Guardrails

- **Progress / slider track color**: Always use `GyroColors.PanelTrack` (never `SurfaceVariant`, which is too dark / low-contrast on surface cards).
- **Menus**: Use `GyroFloatingMenu` instead of raw Material 3 `DropdownMenu`.
- **Row alignment**:
  - Wide 16:9 thumbnail rows (`MediaItemCard`) use `Arrangement.SpaceBetween` (top-aligned title, bottom-aligned metadata).
  - Compact square/icon rows (`MediaFolderRow`, `ActiveDownloadTaskRow`) use vertical centering.
- **List folder icons**: Use `GyroCompactFolderIcon` (`54dp × 46dp`, closed 3D skeuomorphic folder) consistently across Local, Playlist, Downloads, and Remote — do not override with flat vector icons.
- **No thin M3 wrappers**: Avoid redundant wrappers (e.g. `GyroLinearProgress`); rely on semantic tokens and static `verifyUiTokens` checks instead.

## 3. `SharedTransitionLayout` & List/Grid Motion Rules

1. **Modifier order**: Place `Modifier.sharedElement(...)` / `Modifier.sharedBounds(...)` **before** size modifiers (`.width()`, `.height()`, `.fillMaxWidth()`, `.aspectRatio()`) and `.clip()`. Placing it after constrains bounds and breaks the morph.
2. **Pure enum `targetState`**: `AnimatedContent(targetState = ...)` for view-mode transitions MUST key solely on the view-mode enum (`folderViewMode` / `viewMode`), never on a derived boolean combining `isLoading` or `totalCount > 0` (which causes cold-start `Loading -> Ready` flash).
3. **Zero header/toolbar shift in `LazyVerticalGrid`**: When a grid contains a header/toolbar item above media items, keep `verticalArrangement = Arrangement.spacedBy(0.dp)` in **both** list and grid modes (put grid vertical spacing on item cards via `.padding(top = 4.dp, bottom = 10.dp)`), and apply `Modifier.padding(horizontal = 16.dp)` **outside** `sharedElement` on the header/toolbar in list mode so header bounds match identically across modes.
4. **Separate scroll states**: Never share one `LazyGridState` across both branches of `AnimatedContent`; pass distinct `gridState` and `listState` instances.
5. **Custom graphics & `ResizeMode`**: Use `sharedBounds(..., resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.Center))` (lowercase factory in `compose-bom = 2026.11.01`) for custom-drawn vector/Canvas folder icons, and `sharedElement` for 16:9 thumbnails.
6. **Zero-flash thumbnails**: Reuse `VideoThumbnail` (which reads Coil 3 `imageLoader.memoryCache` synchronously on frame 0) so `AnimatedContent` / `SharedTransitionLayout` switches never flash the gray/Play placeholder.
7. **Motion specs**: Use `rememberViewModeMotionSpecs()` (respects `LocalGyroExpressive`: Standard `300ms FastOutSlowInEasing`, Expressive spring) and `viewModeSharedContentTransform()`.

## 4. Low-Context Visual Verification

- Render `@Preview` functions via the `compose-preview` sidecar and, when reviewing multiple screens, delegate visual inspection to a `flash` research subagent to keep main context lean.
