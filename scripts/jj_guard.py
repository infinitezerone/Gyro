#!/usr/bin/env python3
"""
Gyro Project - Cross-Platform Jujutsu (jj) Guard & CI Helper

Works on Windows, macOS, and Linux without bash/Git hooks. Reuses
scripts/check_encoding.py, scripts/validate_commits.py, and
scripts/pre_push_checks.py so local checks match the repository's CI rules.
`jj git push` currently passes `--no-verify`, so Git hooks do not run on the
jj path; this command is the jj pre-push gate.

Examples:
    python scripts/jj_guard.py commit -m "feat(player): add chapter marker"
    python scripts/jj_guard.py check
    python scripts/jj_guard.py check --full
    python scripts/jj_guard.py push
"""

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

# Avoid creating scripts/__pycache__ when importing sibling helpers.
sys.dont_write_bytecode = True

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent
sys.path.insert(0, str(SCRIPTS_DIR))

import check_encoding  # noqa: E402
import pre_push_checks  # noqa: E402
import validate_commits  # noqa: E402

FORBIDDEN_PATTERN = re.compile(
    r"\.(apk|dex|hprof|so|py[cod])$|(^|/)target/|(^|/)build/|(^|/)__pycache__/"
)
RECORD_SEP = "\x1e"
FIELD_SEP = "\x1f"


def run_jj(*args: str, check: bool = True) -> subprocess.CompletedProcess:
    """Runs jj with --no-pager from the repository root."""
    return subprocess.run(
        ["jj", "--no-pager", *args],
        cwd=REPO_ROOT,
        text=True,
        encoding="utf-8",
        errors="replace",
        capture_output=True,
        check=check,
    )


def run_streaming(cmd: list[str], label: str) -> None:
    """Runs a build/test command with inherited stdio, exiting on failure."""
    pre_push_checks.run_streaming(cmd, label)


def list_changed_files(revset: str) -> list[str]:
    """Returns unique non-deleted relative file paths touched in revset."""
    template = 'diff.files().map(|f| f.status() ++ "\\t" ++ f.path().display() ++ "\\n").join("")'
    res = run_jj("log", "-r", revset, "--no-graph", "-T", template)
    seen: set[str] = set()
    files: list[str] = []
    for line in res.stdout.splitlines():
        if "\t" not in line:
            continue
        status, raw_path = line.split("\t", 1)
        if status.strip() == "removed":
            continue
        norm = raw_path.strip().replace("\\", "/")
        if norm and norm not in seen:
            seen.add(norm)
            files.append(norm)
    return files


def list_all_tracked_files() -> list[str]:
    """Returns all files tracked by jj at the working copy."""
    res = run_jj("file", "list")
    return [line.strip().replace("\\", "/") for line in res.stdout.splitlines() if line.strip()]


def check_files_hygiene(paths: list[str]) -> bool:
    """Verifies no forbidden artifacts are tracked and text sources are valid UTF-8."""
    ok = True
    forbidden = [p for p in paths if FORBIDDEN_PATTERN.search(p)]
    if forbidden:
        ok = False
        print("FAIL: Forbidden build artifacts or binaries detected:")
        for p in forbidden:
            print(f"  - {p}")

    text_files = [
        p for p in paths
        if p.endswith(check_encoding.TEXT_SUFFIXES) and (REPO_ROOT / p).is_file()
    ]
    encoding_failed = [p for p in text_files if not check_encoding.check(str(REPO_ROOT / p))]
    if encoding_failed:
        ok = False

    if ok:
        print(f"OK: File hygiene passed ({len(text_files)} text file(s) checked).")
    return ok


def check_architecture_diagrams() -> bool:
    """Runs sync_architecture_diagrams.py --check to prevent CI hygiene drift."""
    proc = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "sync_architecture_diagrams.py"), "--check"],
        cwd=REPO_ROOT,
    )
    if proc.returncode != 0:
        print(
            "FAIL: Architecture diagrams or symbol anchors are out of sync. "
            "Run: python3 scripts/sync_architecture_diagrams.py --write",
            file=sys.stderr,
        )
        return False
    return True


def check_feature_catalog() -> bool:
    """Runs sync_feature_catalog.py --check to prevent catalog/index drift."""
    proc = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "sync_feature_catalog.py"), "--check"],
        cwd=REPO_ROOT,
    )
    if proc.returncode != 0:
        print(
            "FAIL: Feature catalog or generated index is out of sync. "
            "Run: python scripts/sync_feature_catalog.py --write",
            file=sys.stderr,
        )
        return False
    return True


def check_naming_standards() -> bool:
    """Runs check_naming_standards.py --check to enforce naming & file-size ratchet."""
    proc = subprocess.run(
        [sys.executable, str(SCRIPTS_DIR / "check_naming_standards.py"), "--check"],
        cwd=REPO_ROOT,
    )
    if proc.returncode != 0:
        print(
            "FAIL: Naming standards or file-size ratchet failed. "
            "See scripts/check_naming_standards.py for details.",
            file=sys.stderr,
        )
        return False
    return True


def touches_android_sources(paths: list[str]) -> bool:
    """Returns True if any changed path affects Kotlin/Android/Gradle sources."""
    return pre_push_checks.touches_android_sources(paths)


def touches_rust_sources(paths: list[str]) -> bool:
    """Returns True if any changed path affects the Rust workspace."""
    return pre_push_checks.touches_rust_sources(paths)


def gradlew_path() -> str:
    """Returns the platform-specific Gradle wrapper executable path."""
    return pre_push_checks.gradlew_path()


def check_commit_range(revset: str, require_wc_description: bool = False) -> bool:
    """Validates commit messages in revset via validate_commits.check_commit_message."""
    template = (
        'commit_id.short(8) ++ "\\x1f" ++ '
        'if(current_working_copy, "1", "0") ++ "\\x1f" ++ '
        'description ++ "\\x1e"'
    )
    res = run_jj("log", "-r", revset, "--no-graph", "-T", template)
    records = [r for r in res.stdout.split(RECORD_SEP) if r]
    if not records:
        print(f"OK: No commits in '{revset}' to validate.")
        return True

    checked = 0
    failed = 0
    for rec in records:
        parts = rec.split(FIELD_SEP, 2)
        if len(parts) != 3:
            continue
        commit_id, is_wc, msg = parts
        msg_stripped = msg.strip()
        if is_wc == "1" and not msg_stripped and not require_wc_description:
            continue
        checked += 1
        errs = validate_commits.check_commit_message(msg_stripped)
        if errs:
            failed += 1
            print(f"FAIL: Commit {commit_id} failed validation:")
            for err in errs:
                print(f"  - {err}")

    if failed:
        return False
    print(f"OK: {checked} commit message(s) in '{revset}' passed validation.")
    return True


def run_rust_fmt() -> None:
    """Runs the fast workspace rustfmt check on every verified push."""
    pre_push_checks.run_rust_fmt()


def run_rust_lint_and_tests() -> None:
    """Runs Clippy, cargo check, and Rust unit tests."""
    pre_push_checks.run_rust_lint_and_tests()


def run_rust_checks() -> None:
    """Runs formatting, strict host + Android Clippy, and Rust unit tests."""
    pre_push_checks.run_rust_checks()


def run_android_pre_push_checks() -> None:
    """Runs the default Android pre-push gate: Detekt plus both flavor Lint variants."""
    pre_push_checks.run_android_pre_push_checks()


def run_android_checks() -> None:
    """Runs Gradle unit tests, debug APK assembly (with boundary/JNI checks), Detekt, Lint, and Kover."""
    pre_push_checks.run_android_checks()


def working_copy_is_dirty() -> bool:
    """Returns True if @ has uncommitted file changes."""
    res = run_jj("diff", "--from", "@-", "--to", "@", "--summary")
    return bool(res.stdout.strip())


def check_anti_bundling(message: str) -> list[str]:
    """Flags obvious multi-concern subjects containing ',' or ' and '."""
    subject = message.splitlines()[0].split(": ", 1)[-1]
    warnings: list[str] = []
    if ", " in subject or "," in subject:
        warnings.append("subject contains ',' (possible bundled concerns)")
    if " and " in subject:
        warnings.append("subject contains ' and ' (possible bundled concerns)")
    return warnings


def warn_parent_overlap(changed: list[str]) -> None:
    """Warns (non-fatal) when @ modifies files already touched by @-."""
    parent_changed = set(list_changed_files("@-"))
    overlap = sorted(set(changed) & parent_changed)
    if overlap:
        preview = ", ".join(overlap[:5])
        suffix = f" (+{len(overlap) - 5} more)" if len(overlap) > 5 else ""
        print(
            f"WARN: Overlaps with @- on {len(overlap)} file(s): {preview}{suffix}. "
            "If still iterating on the same slice, prefer: jj --no-pager squash -u --from @ --into @-"
        )


def cmd_commit(args: argparse.Namespace) -> int:
    msg = args.message.strip()
    errs = validate_commits.check_commit_message(msg)
    if errs:
        print("FAIL: Invalid commit message:")
        for err in errs:
            print(f"  - {err}")
        return 1
    bundling_flags = check_anti_bundling(msg)
    if bundling_flags and not args.allow_bundled:
        print("FAIL: Anti-bundling check triggered:")
        for flag in bundling_flags:
            print(f"  - {flag}")
        print("  Split the slice, or pass --allow-bundled if this is truly one atomic change.")
        return 1
    print("OK: Commit message passed validation.")

    if not args.allow_empty and not working_copy_is_dirty():
        print("FAIL: Working copy (@) has no changes. Pass --allow-empty to commit anyway.")
        return 1

    changed = list_changed_files("@")
    if not check_files_hygiene(changed):
        return 1
    if not args.skip_diagrams and not check_architecture_diagrams():
        return 1
    if not check_feature_catalog():
        return 1
    if not check_naming_standards():
        return 1
    warn_parent_overlap(changed)

    if not args.skip_quick_checks and not args.dry_run:
        if touches_rust_sources(changed) and not (args.rust or args.full):
            run_rust_fmt()
        if not args.full:
            modules = pre_push_checks.affected_gradle_modules(changed)
            if modules:
                pre_push_checks.run_incremental_detekt(modules)

    if args.rust or args.full:
        run_rust_checks()
    if args.full:
        run_android_checks()

    if args.dry_run:
        print(f"Dry run: would run `jj --no-pager commit -m {args.message!r}`.")
        return 0

    proc = subprocess.run(["jj", "--no-pager", "commit", "-m", args.message], cwd=REPO_ROOT)
    return proc.returncode


def cmd_check(args: argparse.Namespace) -> int:
    paths = list_all_tracked_files() if args.all else list_changed_files(args.rev)
    ok = check_files_hygiene(paths)
    if not check_architecture_diagrams():
        ok = False
    if not check_feature_catalog():
        ok = False
    if not check_naming_standards():
        ok = False
    if not check_commit_range(args.rev):
        ok = False
    if not ok:
        return 1

    if args.rust or args.full:
        run_rust_checks()
    if args.android or args.full:
        run_android_checks()
    return 0


def cmd_push(args: argparse.Namespace) -> int:
    if working_copy_is_dirty():
        print(
            "FAIL: Working copy (@) has uncommitted changes. "
            "Commit or squash them before pushing."
        )
        return 1

    revset = f"{args.bookmark}..@-"
    unpushed = run_jj("log", "-r", revset, "--no-graph", "-T", 'commit_id.short(8) ++ "\\n"')
    if not unpushed.stdout.strip():
        print(f"Nothing to push: '{revset}' is empty.")
        return 0

    changed = list_changed_files(revset)
    if not check_files_hygiene(changed):
        return 1
    if not check_architecture_diagrams():
        return 1
    if not check_commit_range(revset):
        return 1

    if not args.no_verify:
        # Fast CI gate: rustfmt does not need a compile, and a previous Android-only
        # push is exactly how an unformatted Rust line reached master.
        run_rust_fmt()
        if args.full:
            run_rust_lint_and_tests()
            run_android_checks()
        else:
            if args.rust or touches_rust_sources(changed):
                run_rust_lint_and_tests()
            if args.android:
                run_android_checks()
            elif touches_android_sources(changed):
                run_android_pre_push_checks()

    if args.dry_run:
        print(
            f"Dry run: would move bookmark '{args.bookmark}' to @- "
            f"and push via `jj --no-pager git push --bookmark {args.bookmark}`."
        )
        return 0

    # jj git push currently uses git --no-verify, so .githooks/pre-push does not
    # run. Set the skip flag anyway so a later jj that honors hooks will not
    # repeat cargo fmt / clippy / Detekt / Lint after this command already ran.
    os.environ[pre_push_checks.SKIP_GATES_ENV] = "1"
    run_streaming(["jj", "--no-pager", "bookmark", "set", args.bookmark, "-r", "@-"], "Set bookmark")
    run_streaming(["jj", "--no-pager", "git", "push", "--bookmark", args.bookmark], "Push bookmark")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Cross-platform jj commit, check, and push guard for Gyro.",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_commit = sub.add_parser("commit", help="Validate @ and commit with jj.")
    p_commit.add_argument("-m", "--message", required=True, help="Conventional commit message.")
    p_commit.add_argument("--allow-empty", action="store_true", help="Allow committing empty @.")
    p_commit.add_argument("--allow-bundled", action="store_true", help="Bypass subject ',' / ' and ' check.")
    p_commit.add_argument("--skip-diagrams", action="store_true", help="Skip architecture diagram sync check.")
    p_commit.add_argument("--skip-quick-checks", action="store_true", help="Skip incremental rustfmt/Detekt checks on commit.")
    p_commit.add_argument("--rust", action="store_true", help="Run Rust fmt/clippy/test checks.")
    p_commit.add_argument("--full", action="store_true", help="Run full Rust + Android CI checks.")
    p_commit.add_argument("--dry-run", action="store_true", help="Validate without committing.")
    p_commit.set_defaults(func=cmd_commit)

    p_check = sub.add_parser("check", help="Run hygiene, commit, and optional build/test checks.")
    p_check.add_argument("--rev", default="master..@", help="jj revset to check (default: master..@).")
    p_check.add_argument("--all", action="store_true", help="Check all tracked files for encoding/artifacts.")
    p_check.add_argument("--rust", action="store_true", help="Run Rust fmt/clippy/test checks.")
    p_check.add_argument("--android", action="store_true", help="Run Android unit tests, build, and lint.")
    p_check.add_argument("--full", action="store_true", help="Run both --rust and --android checks.")
    p_check.set_defaults(func=cmd_check)

    p_push = sub.add_parser("push", help="Validate unpushed history, move bookmark, and push.")
    p_push.add_argument("--bookmark", default="master", help="Target bookmark to update and push.")
    p_push.add_argument("--rust", action="store_true", help="Run Rust checks before pushing.")
    p_push.add_argument("--android", action="store_true", help="Run full Android CI checks before pushing.")
    p_push.add_argument("--full", action="store_true", help="Run full Rust + Android CI checks before pushing.")
    p_push.add_argument("--no-verify", action="store_true", help="Skip automatic cargo fmt / Rust / Detekt / Lint gates before pushing.")
    p_push.add_argument("--dry-run", action="store_true", help="Validate without moving bookmark or pushing.")
    p_push.set_defaults(func=cmd_push)

    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
