---
name: gyro-jj-workflow
description: >-
  Manage Jujutsu (jj) change isolation, verification, atomic commits, encoding checks,
  and commit message validation in the Gyro repository. Use this skill before modifying
  code, config, or build files, when iterating on a feature or bugfix, splitting or
  abandoning changes, preparing to finish a task, organizing unpublished history
  (`master..@`), squashing fixups, or pushing to remote — even if the user only says
  "fix this", "done", "next", or "push".
---

# Gyro Jujutsu & Atomic Commit Workflow

Use `jj --no-pager` for every VCS operation. Never run `git` in this repository (`git` is blocked by repo guardrails).
For helper scripts, run `python` (use `python3` only if `python` is unavailable on POSIX; on Windows `python3` can hit the Store stub).

## Lifecycle Rules

1. **Anchor & Isolate Before Editing**
   - Before editing any file for a new task, run `jj --no-pager status` (and `jj --no-pager log -n 5` if needed) to confirm `@` is clean/empty or belongs solely to the active task.
   - Never stack new experimental or unrelated edits onto an already sealed or unrelated change; if `@` already holds another concern, seal/split it or start a fresh working copy with `jj --no-pager new`.
   - Keep unrelated concerns (config, UI, engine/API) in separate changes.

2. **Iterate Inside a Single Change (or Abandon Cleanly)**
   - Keep all trial edits, parameter tweaks, and follow-up fixes for the active logical task inside `@` (do not create intermediate `wip` commits).
   - Never ask the user "should I commit now?" after every tweak or device test pass.
   - If fixing or polishing an earlier unpushed local change (`@-` or an ancestor in `master..@`), stay in `@` while iterating and fold (`jj --no-pager squash --from @ --into <target-rev>`) once verified.
   - If an exploration or fix goes in the wrong direction, discard it immediately with `jj --no-pager abandon` instead of leaving broken code behind.
   - If unrelated edits were accidentally mixed into `@`, separate them **non-interactively** before sealing: `jj --no-pager split <path1> <path2> -m "$MSG"` (or `jj --no-pager commit -m "$MSG" <path1> <path2>`). Never run bare `jj split` without paths (it launches an interactive editor).

3. **Verify & Seal One Atomic Commit**
   - Before sealing, run relevant compilation or core verification (e.g., `./gradlew assembleDebug`, targeted unit/architecture tests, or `jj_guard.py`'s `--rust` / `--full` flags).
   - Seal only when `@` represents one complete, buildable, test-passing logical feature or fix:
     1. Prefer `python scripts/jj_guard.py commit -m "$MSG"` (pass `--rust` or `--full` when appropriate; validates UTF-8 encoding, forbidden artifacts, and commit format before running `jj --no-pager commit`).
     2. Or manually: run `python scripts/check_encoding.py <changed-text-files>`, validate `printf '%s\n' "$MSG" | python scripts/validate_commits.py --scan-stdin`, and seal with `jj --no-pager commit -m "$MSG"`.
   - Do not ask for confirmation before sealing a completed independent change into a local commit.

4. **Pre-Push Audit & Remote Push**
   - Never push to remote unless the user explicitly asks to push.
   - Before pushing, inspect `jj --no-pager log -r 'master..@'`:
     - Ensure every change is one cohesive, self-contained logical unit (squash any multi-step fixups into their parent feature change).
     - Run `python scripts/jj_guard.py check` (supports `--rust`, `--android`, `--full`; or `python scripts/jj_guard.py push` when ready to update `master` and push) to verify encoding, forbidden artifacts, and every commit message in `master..@-`.

## Quick Commit Format Reminder

`<type>(<scope>): <subject>`
- Allowed types: `feat`, `fix`, `perf`, `refactor`, `test`, `build`, `ci`, `docs`, `chore`, `style`, `revert`
- Single scope token only matching `[a-z0-9_-]+` (no commas or slashes in scope)
- Pure English ASCII, <= 80 characters, no trailing period

## Deeper Reference (Load On Demand)

Read [references/jj-and-commit-rules.md](./references/jj-and-commit-rules.md) only when rewriting/squashing/splitting multi-commit local history, managing bookmarks before push, or troubleshooting `validate_commits.py` / `check_encoding.py` failures.
