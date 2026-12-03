# Gyro jj History Surgery & Push Reference

Load only when splitting/squashing/rewording `master..@`, auditing before push, or diagnosing `jj_guard.py` / `validate_commits.py` / `check_encoding.py` failures.

## 1. History Cleanup (`master..@`)

Inspect stack first: `jj --no-pager log -r 'master..@' -n 20`

| Goal | Command |
|---|---|
| Fold `@` fixes into `@-` keeping `@-` msg | `jj --no-pager squash -u` |
| Fold fix rev into earlier rev | `jj --no-pager squash --from <fix> --into <target> -m "<msg>"` |
| Extract subset of `@` into own commit | `jj --no-pager commit -m "<msg>" <path1> <path2>` |
| Split rev non-interactively by path | `jj --no-pager split -r <rev> <path1> <path2> -m "<msg>"` |
| Retitle unpushed commit | `jj --no-pager describe -r <rev> -m "<msg>"` |
| Discard unwanted working copy | `jj --no-pager abandon` |

## 2. Pre-Push Audit & Push (Explicit Request Only)

1. Confirm `@` is empty (`jj --no-pager status`) and `master..@-` contains only clean atomic units.
2. Run `python scripts/jj_guard.py check --full` (or `check_encoding.py` + `validate_commits.py --rev 'master..@'`).
3. Push: `python scripts/jj_guard.py push` (or `jj --no-pager bookmark set master -r @- && jj --no-pager git push --bookmark master`).

## 3. Validator Contract

- **Regex**: `^(feat|fix|perf|refactor|test|build|ci|docs|chore|style|revert)(\([a-z0-9_-]+\))?!?: [a-zA-Z0-9].*[^.]$`
- **Common scopes**: `engine`, `render`, `player`, `ui`, `designsystem`, `settings`, `home`, `remote`, `shader`, `test`, `build`, `docs`, `skill`
- **Hard limits**: ASCII English only (no CJK, emoji, em-dash, curly quotes, ellipsis), `<=80` chars, valid UTF-8 in all text files.
