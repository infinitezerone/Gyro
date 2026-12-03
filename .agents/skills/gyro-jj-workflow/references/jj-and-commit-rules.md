# Gyro Jujutsu & Hook Reference

Load this reference when cleaning up `master..@` history, pushing bookmarks, or diagnosing hook/script rejections.

## 1. Rewriting Unpublished Local History (`master..@`)

Always inspect the unpushed stack first:

```bash
jj --no-pager log -r 'master..@' -n 20
```

- **Fold follow-up changes into an earlier unpushed commit** (replaces multiple trial commits with one clean atomic commit):
  ```bash
  jj --no-pager squash --from <fix-rev> --into <feature-rev> -m "<type>(<scope>): <subject>"
  ```
- **Squash the working copy `@` into its parent `@-` while keeping `@-`'s message**:
  ```bash
  jj --no-pager squash -u
  ```
- **Retitle an existing unpushed commit without changing files**:
  ```bash
  jj --no-pager describe -r <rev> -m "<type>(<scope>): <subject>"
  ```
- **Separate unrelated edits accidentally mixed into `@`**:
  Move only specific paths to a clean commit (`jj --no-pager commit -m "..." <path1> <path2>`), leaving remaining edits in `@`.

## 2. Pre-Push Validation & Bookmark Flow

1. Run encoding check over changed text files:
   ```bash
   python3 scripts/check_encoding.py <file1> <file2> ...
   ```
2. Validate every commit subject in `master..@` (for example via `jj --no-pager log -r 'master..@' --no-graph -T 'description.first_line() ++ "\n"' | while IFS= read -r line; do [ -z "$line" ] || printf '%s\n' "$line" | python3 scripts/validate_commits.py --scan-stdin; done`).
3. Verify working copy `@` is empty (`jj --no-pager status` shows no stray changes), then move the bookmark and push only when the user explicitly requests pushing:
   ```bash
   jj --no-pager bookmark set master -r @-
   jj --no-pager git push --bookmark master
   ```

## 3. Validator Rules Summary (`scripts/validate_commits.py` & `.githooks/commit-msg`)

- **Regex**: `^(feat|fix|perf|refactor|test|build|ci|docs|chore|style|revert)(\([a-z0-9_-]+\))?!?: [a-zA-Z0-9].*[^.]$`
- **Common scopes**: `engine`, `player`, `ui`, `designsystem`, `settings`, `home`, `remote`, `shader`, `test`, `build`
- **Character policy**: English text and ASCII punctuation only (no CJK, emoji, em-dash, curly quotes, or ellipsis).
- **Encoding policy (`scripts/check_encoding.py`)**: All source/config/doc text files must decode cleanly as UTF-8.
