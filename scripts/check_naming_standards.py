#!/usr/bin/env python3
"""
Enforces Gyro's directory, filename, and file-size ratchet standards.

Checks:
1. No duplicate Kotlin filenames across src/main/kotlin modules (except explicit allowlist).
2. No change-batch filenames (*_polish.*, *_reorg.*, *_refactor.*, *_wip.*, *_tmp.*).
3. File-size ratchet for src/main/kotlin/**/*.kt:
   - New files must stay <= MAX_NEW_FILE_LINES (800).
   - Grandfathered files in scripts/naming_standards_baseline.json cannot grow past
     their recorded line count ceiling.

Usage:
    python scripts/check_naming_standards.py --check
    python scripts/check_naming_standards.py --update-baseline
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from collections import defaultdict
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent
BASELINE_PATH = Path("scripts/naming_standards_baseline.json")

MAX_NEW_FILE_LINES = 800

# Per-flavor files that intentionally share a filename across flavor source sets.
DUPLICATE_FILENAME_ALLOWLIST = frozenset({"EditionModule.kt"})

BATCH_FILENAME_RE = re.compile(r"(_polish|_reorg|_refactor|_wip|_tmp)\.(kt|xml)$", re.IGNORECASE)


def _walk_pruned(root: Path, tops: tuple[str, ...] = ("app", "core", "feature")):
    """Yields Path objects under top-level dirs while pruning build/ and .cxx/ dirs."""
    skip_dirs = {"build", ".cxx", ".gradle", "target", "__pycache__"}
    for top in tops:
        top_dir = root / top
        if not top_dir.is_dir():
            continue
        for dirpath, dirnames, filenames in os.walk(top_dir):
            dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
            for fname in sorted(filenames):
                yield Path(dirpath) / fname


def _iter_main_kotlin_files(root: Path) -> list[tuple[str, Path]]:
    out: list[tuple[str, Path]] = []
    for kt in _walk_pruned(root):
        if not kt.name.endswith(".kt"):
            continue
        rel = kt.relative_to(root).as_posix()
        if "/src/test/" in rel or "/src/androidTest/" in rel:
            continue
        if "/src/" not in rel or "/kotlin/" not in rel:
            continue
        out.append((rel, kt))
    return sorted(out, key=lambda pair: pair[0])


def _iter_batch_checked_files(root: Path) -> list[str]:
    out: list[str] = []
    for p in _walk_pruned(root):
        if BATCH_FILENAME_RE.search(p.name):
            out.append(p.relative_to(root).as_posix())
    return sorted(out)


def _count_lines(path: Path) -> int:
    text = path.read_text(encoding="utf-8", errors="replace")
    if not text:
        return 0
    return len(text.splitlines())


def collect_oversized_files(root: Path = REPO_ROOT, limit: int = MAX_NEW_FILE_LINES) -> dict[str, int]:
    oversized: dict[str, int] = {}
    for rel, path in _iter_main_kotlin_files(root):
        count = _count_lines(path)
        if count > limit:
            oversized[rel] = count
    return dict(sorted(oversized.items()))


def load_baseline(root: Path = REPO_ROOT) -> dict[str, int]:
    baseline_file = root / BASELINE_PATH
    if not baseline_file.is_file():
        return {}
    data = json.loads(baseline_file.read_text(encoding="utf-8"))
    return {k: int(v) for k, v in data.get("oversizedFileCeilings", {}).items()}


def write_baseline(root: Path = REPO_ROOT, *, allow_increase: bool = False) -> dict[str, int]:
    current = collect_oversized_files(root)
    existing = load_baseline(root)
    if existing and not allow_increase:
        for rel, lines in current.items():
            if rel not in existing:
                raise ValueError(
                    f"Cannot add new oversized file to baseline without explicit refactor: {rel} ({lines} lines)"
                )
            if lines > existing[rel]:
                raise ValueError(
                    f"Cannot raise line ceiling for {rel}: baseline={existing[rel]}, actual={lines}"
                )
    payload = {
        "schemaVersion": 1,
        "maxNewFileLines": MAX_NEW_FILE_LINES,
        "oversizedFileCeilings": current,
    }
    baseline_file = root / BASELINE_PATH
    baseline_file.parent.mkdir(parents=True, exist_ok=True)
    baseline_file.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return current


def check_standards(root: Path = REPO_ROOT) -> tuple[list[str], list[str]]:
    """Returns (errors, warnings)."""
    errors: list[str] = []
    warnings: list[str] = []

    main_files = _iter_main_kotlin_files(root)

    # 1. Duplicate Kotlin filenames across modules/source sets.
    by_name: dict[str, list[str]] = defaultdict(list)
    for rel, path in main_files:
        if path.name in DUPLICATE_FILENAME_ALLOWLIST:
            continue
        by_name[path.name].append(rel)
    for name, paths in sorted(by_name.items()):
        if len(paths) > 1:
            errors.append(
                f"Duplicate Kotlin filename '{name}' across {len(paths)} locations: {', '.join(paths)}"
            )

    # 2. Change-batch filenames.
    for rel in _iter_batch_checked_files(root):
        errors.append(f"Change-batch filename forbidden (name by stable domain): {rel}")

    # 3. File-size ratchet.
    baseline_file = root / BASELINE_PATH
    if not baseline_file.is_file():
        errors.append(
            f"Missing {BASELINE_PATH.as_posix()} (run: python scripts/check_naming_standards.py --update-baseline)"
        )
        return errors, warnings

    ceilings = load_baseline(root)
    current = collect_oversized_files(root)
    for rel, lines in sorted(current.items()):
        if rel not in ceilings:
            errors.append(
                f"New oversized Kotlin file ({lines} > {MAX_NEW_FILE_LINES} lines): {rel} "
                "(extract panels/dialogs/coordinators into sibling files)"
            )
        elif lines > ceilings[rel]:
            errors.append(
                f"Oversized Kotlin file grew past baseline ({lines} > {ceilings[rel]} lines): {rel} "
                "(extract new capability into a sibling file)"
            )

    for rel, ceiling in sorted(ceilings.items()):
        actual_path = root / rel
        if not actual_path.is_file():
            warnings.append(f"Baseline entry removed (run --update-baseline to shrink): {rel}")
        else:
            actual_lines = _count_lines(actual_path)
            if actual_lines <= MAX_NEW_FILE_LINES:
                warnings.append(
                    f"Baseline entry now <= {MAX_NEW_FILE_LINES} lines (run --update-baseline to drop): "
                    f"{rel} ({actual_lines})"
                )
            elif actual_lines < ceiling - 40:
                warnings.append(
                    f"Baseline entry shrank significantly (run --update-baseline to tighten): "
                    f"{rel} ({actual_lines} < {ceiling})"
                )

    return errors, warnings


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Check Gyro naming and file-size standards.")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true", help="Verify naming rules and file-size ratchet.")
    group.add_argument(
        "--update-baseline",
        action="store_true",
        help="Initialize or tighten oversized file line ceilings (refuses increases).",
    )
    args = parser.parse_args(argv)

    if args.update_baseline:
        try:
            ceilings = write_baseline(REPO_ROOT)
        except ValueError as exc:
            print(f"FAIL: {exc}", file=sys.stderr)
            return 1
        print(
            f"UPDATED: {BASELINE_PATH.as_posix()} "
            f"({len(ceilings)} oversized file ceiling(s), maxNewFileLines={MAX_NEW_FILE_LINES})"
        )
        return 0

    errors, warnings = check_standards(REPO_ROOT)
    for w in warnings:
        print(f"WARN: {w}")
    if errors:
        for e in errors:
            print(f"FAIL: {e}")
        return 1
    print("OK: Naming standards and file-size ratchet passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
