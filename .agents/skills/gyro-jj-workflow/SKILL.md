---
name: gyro-jj-workflow
description: >-
  Manage Jujutsu (jj) vertical change slicing, verification, atomic commits, encoding
  checks, and commit validation in Gyro. Load BEFORE modifying code, config, or build
  files, and when splitting, squashing, sealing, auditing `master..@`, or pushing.
---

# Gyro jj & Atomic Commit Rules

Use `jj --no-pager` (never `git`) and `python` (not `python3` on Windows).

1. **Slice Before Editing**
   - Run `jj --no-pager status` before edits. Keep `@` empty or scoped to one capability.
   - Multi-goal prompts = sequential vertical slices: complete, verify, and seal slice 1 before coding slice 2. Never bundle independent features just because they touch shared files (`strings.xml`, ViewModels, settings).
   - Every slice must be self-contained and compile-clean (keep `GyroNative.kt` `external fun` and `jni.rs` `NativeMethod` 1:1 per `verifyJniContract`).
2. **Iterate in `@`, Do Not Auto-Commit**
   - Default to leaving edits in `@` (already auto-snapshotted by jj) after verifying. **Do NOT commit after every conversational turn.**
   - Seal with `jj_guard.py commit` ONLY when the user explicitly asks to commit/seal/push, OR when switching to an unrelated vertical slice.
   - Keep all trial fixes and polish for the active slice in `@` (no `wip` commits; never ask per edit).
   - Wrong turn: `jj --no-pager abandon`. Fixing an unpushed ancestor: stay in `@`, verify, then `jj --no-pager squash -u --from @ --into <rev>`.
3. **Pre-Seal Anti-Bundling Gate**
   - Red flag: if your commit subject needs `,` or `and` for multiple capabilities, `@` has >1 concern. Split before sealing with `jj --no-pager commit -m "$MSG" <path1> <path2>` (or `jj --no-pager split <paths> -m "$MSG"`; never bare `jj split`).
4. **Verify & Seal**
   - Run relevant build/tests, then seal one complete logical slice:
     `python scripts/jj_guard.py commit -m "$MSG"` (supports `--rust` / `--full` / `--allow-bundled` / `--skip-diagrams`; checks UTF-8, forbidden artifacts, architecture diagrams, anti-bundling subject rules, `@-` file overlap warning, and commit format).
   - Format: `<type>(<scope>): <subject>` — types `feat|fix|perf|refactor|test|build|ci|docs|chore|style|revert`, one scope token `[a-z0-9_-]+` (no commas/slashes), ASCII only, `<=80` chars, no trailing `.`.
5. **No Unsolicited Push**
   - Never push unless explicitly asked. Before pushing or fixing multi-commit `master..@` history, read [references/jj-and-commit-rules.md](./references/jj-and-commit-rules.md).
