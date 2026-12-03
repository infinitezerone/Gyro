---
name: gyro-jj-workflow
description: >-
  Manage Jujutsu (jj) changes, atomic commits, encoding checks, and commit message
  validation in the Gyro repository. Use this skill whenever editing files, iterating
  on a feature or bugfix, preparing to finish a task, organizing unpublished history
  (`master..@`), squashing fixups, or pushing to remote — even if the user only says
  "fix this", "done", "next", or "push".
---

# Gyro Jujutsu & Atomic Commit Workflow

Use `jj --no-pager` for every VCS operation. Never run `git` in this repository (`git` is blocked by repo guardrails).

## Lifecycle Rules

1. **Iterate inside a single change (do not create intermediate commits)**
   - Keep all trial edits, parameter tweaks, and follow-up fixes for the active logical task in the current working-copy change `@`.
   - Never ask the user "should I commit now?" after every tweak or device test pass.
   - If fixing or polishing a feature that was already sealed into an earlier unpushed local change (`@-` or an ancestor in `master..@`), stay in `@` while iterating and fold (`jj --no-pager squash --from @ --into <target-rev>`) once verified.

2. **Seal one atomic commit when an independent task is confirmed done**
   - Seal only when the current change represents one complete, buildable, test-passing logical feature or fix:
     1. Run `python3 scripts/check_encoding.py <changed-text-files>` on all modified/added text files.
     2. Validate the commit subject via `printf '%s\n' "$MSG" | python3 scripts/validate_commits.py --scan-stdin`.
     3. Seal and open the next fresh workspace in one step with `jj --no-pager commit -m "$MSG"` (equivalent to `jj describe -m "$MSG" && jj new`).
   - Do not ask for confirmation before sealing a completed independent change into a local commit.

3. **Pre-push audit & remote push**
   - Never push to remote unless the user explicitly asks to push.
   - Before pushing, inspect `jj --no-pager log -r 'master..@'`:
     - Ensure every change is one cohesive, self-contained logical unit (squash any multi-step fixups into their parent feature change).
     - Verify every commit message in the range passes `scripts/validate_commits.py`.

## Quick Commit Format Reminder

`<type>(<scope>): <subject>`
- Allowed types: `feat`, `fix`, `perf`, `refactor`, `test`, `build`, `ci`, `docs`, `chore`, `style`, `revert`
- Single scope token only matching `[a-z0-9_-]+` (no commas or slashes in scope)
- Pure English ASCII, <= 80 characters, no trailing period

## Deeper Reference (Load On Demand)

Read [references/jj-and-commit-rules.md](./references/jj-and-commit-rules.md) only when rewriting/squashing multi-commit local history, managing bookmarks before push, or troubleshooting `validate_commits.py` / `check_encoding.py` failures.
