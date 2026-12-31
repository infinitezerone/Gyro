# Gyro — Agent Guidelines

Keep this file short and invariant-only. Module lists, feature inventories, and symbol anchors are derived automatically by scripts (`scripts/sync_architecture_diagrams.py`, `scripts/sync_feature_catalog.py`).

## 1. Feature Discovery (Never Guess From 0 Hits)

Before claiming a feature **exists**, **is missing**, or **proposing what to build next**:
1. Read `docs/features/catalog.json` (curated feature map & aliases) and `docs/features/catalog.generated.json` (auto-extracted modules, `Screen` routes, controllers/engines/panels/sheets, `UserSettings` fields).
2. Read `README.md` (user-facing capability overview).
3. Cross-check **both** English and Chinese strings under `core/designsystem/src/main/res/values*/strings*.xml` and `feature/*/src/main/res/values*/strings*.xml`.
4. **Never** conclude a feature is absent from a single guessed identifier (e.g. searching `AbRepeat` when the repo calls it `AbLoop`) or a single path-filtered search returning 0 rows.

## 2. Directory, File & Naming Standards

Names should tell you **what lives there and its role** without opening the file:
- **Organize by stable domain, never by change batch**: Do not create `strings_<refactor>.xml` / `*_polish.xml` / `*_reorg.xml` fragment files. Put user-facing strings in the module's main `strings.xml` (both `values/` and `values-en/`), grouped by domain comments.
- **File suffix declares role**:
  - UI: `*Screen.kt`, `*Panel.kt`, `*Sheet.kt`, `*Bar.kt`, `*Dialog.kt`, `*Card.kt`, `*Preview.kt`
  - State & contracts: `*ViewModel.kt`, `*UiState.kt`, `*Contracts.kt`
  - Logic & orchestration: `*Controller.kt`, `*Coordinator.kt`, `*Engine.kt`, `*Store.kt`, `*Pool.kt`, `*Repository.kt`, `*UseCase.kt`, `*Monitor.kt` (avoid vague `*Manager`, `*Util`, `*Helper` catch-alls — split mixed responsibilities into focused roles instead)
- **One canonical term per concept**: Reuse existing repo terms (e.g. `AbLoop`, not `AbRepeat`/`SegmentLoop`; `DialogueBoost`; `HeadphoneCrossfeed`; `AudioChannelMode`). Keep `TerminologyTest` green.
- **Do not bury new capabilities in giant files**: When adding an independent panel, dialog, or coordinator to a large file (`>800` lines), extract it into a focused sibling file named after the capability.
- **Function names**: `verb + domain noun` (e.g. `setAbLoopA`, `clearAbLoop`, `observeDownloads`), matching the property/controller name.

## 3. Automated Guards & Feature Catalog

When adding or renaming a `:feature:*` module, `Screen` route, top-level controller/engine/sheet/panel, or `UserSettings` feature toggle:
- Run `python scripts/sync_feature_catalog.py --write` to regenerate `docs/features/catalog.generated.json`.
- Update `docs/features/catalog.json` so every `:feature:*` module and `Screen` route is mapped under a feature entry (with concise `aliases` for common search terms).
- Automated gates enforced in `scripts/jj_guard.py`, `scripts/pre_push_checks.py`, and CI (`ci.yml`):
  - `python scripts/sync_feature_catalog.py --check` — bidirectional catalog coverage, fresh index, and **no `strings_*.xml` fragment files**.
  - `python scripts/check_naming_standards.py --check` — no cross-module duplicate Kotlin filenames, no `*_polish`/`*_reorg`/`*_refactor`/`*_wip`/`*_tmp` files, and a **file-size ratchet** (`<=800` lines for new files; existing oversized files in `scripts/naming_standards_baseline.json` cannot grow).

## 4. Environment & Workflow

- Use `jj --no-pager` (never `git`) and `python` (not `python3` on Windows).
- Windows PowerShell 5.1: do not use `&&`/`||`. `jj file list` outputs backslash paths on Windows — normalize `\` to `/` before regex matching.
- Project skills (load before editing relevant areas):
  - `.agents/skills/gyro-jj-workflow/SKILL.md` — slicing, commit rules, push checks
  - `.agents/skills/gyro-ui-design/SKILL.md` — Compose UI, tokens, motion
  - `.agents/skills/gyro-material-icon/SKILL.md` — Material Symbols Rounded vector icons
- Deeper references: `PROJECT.md`, `docs/engineering_quality_standards.md`, `docs/features/README.md`, `docs/architecture/README.md`.
