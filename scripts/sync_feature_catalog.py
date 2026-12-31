#!/usr/bin/env python3
"""
Auto-extracts Gyro's live feature index into docs/features/catalog.generated.json
and bi-directionally validates docs/features/catalog.json.

Usage:
    python scripts/sync_feature_catalog.py --write
    python scripts/sync_feature_catalog.py --check
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent

CATALOG_PATH = Path("docs/features/catalog.json")
GENERATED_PATH = Path("docs/features/catalog.generated.json")
SETTINGS_GRADLE = Path("settings.gradle.kts")
SCREEN_KT = Path("core/navigation/src/main/kotlin/dev/gyro/core/navigation/Screen.kt")
USER_SETTINGS_KT = Path("core/model/src/main/kotlin/dev/gyro/core/model/UserSettings.kt")
DESIGN_VALUES_DIR = Path("core/designsystem/src/main/res/values")

ROLE_SUFFIXES = (
    "Screen.kt",
    "Panel.kt",
    "Sheet.kt",
    "Controller.kt",
    "Coordinator.kt",
    "Engine.kt",
    "Manager.kt",
    "ViewModel.kt",
)

INCLUDE_RE = re.compile(r'include\("(:[^"]+)"\)')
SCREEN_RE = re.compile(r"^\s*data\s+(?:object|class)\s+(\w+)(?:\s*\([^)]*\))?\s*:\s*Screen\b", re.MULTILINE)
USER_SETTING_VAL_RE = re.compile(r"^\s*val\s+(\w+)\s*:\s*([^=,\n]+)", re.MULTILINE)


def _strip_block_comments(text: str) -> str:
    return re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)


def extract_modules(root: Path = REPO_ROOT) -> list[str]:
    settings_path = root / SETTINGS_GRADLE
    modules: list[str] = []
    if settings_path.is_file():
        text = settings_path.read_text(encoding="utf-8")
        modules.extend(INCLUDE_RE.findall(text))
    if (root / "crates" / "gyro-engine").is_dir():
        modules.append("crates/gyro-engine")
    return sorted(set(modules))


def extract_screens(root: Path = REPO_ROOT) -> list[str]:
    screen_path = root / SCREEN_KT
    if not screen_path.is_file():
        return []
    text = _strip_block_comments(screen_path.read_text(encoding="utf-8"))
    # Handle multi-line data class definitions by matching the header line and checking `: Screen`
    screens: set[str] = set()
    for match in re.finditer(
        r"\bdata\s+(?:object|class)\s+(\w+)\s*(?:\([\s\S]*?\))?\s*:\s*Screen\b",
        text,
    ):
        screens.add(match.group(1))
    return sorted(screens)


def extract_user_settings_fields(root: Path = REPO_ROOT) -> list[dict[str, str]]:
    path = root / USER_SETTINGS_KT
    if not path.is_file():
        return []
    text = _strip_block_comments(path.read_text(encoding="utf-8"))
    start = re.search(r"\bdata\s+class\s+UserSettings\s*\(", text)
    if not start:
        return []
    depth = 1
    idx = start.end()
    while idx < len(text) and depth > 0:
        ch = text[idx]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        idx += 1
    body = text[start.end() : idx - 1]
    fields: list[dict[str, str]] = []
    for line in body.splitlines():
        stripped = line.strip()
        if stripped.startswith("//"):
            continue
        m = USER_SETTING_VAL_RE.match(stripped)
        if m:
            fields.append({"name": m.group(1), "type": m.group(2).strip().rstrip(",")})
    return fields


def _module_for_rel_path(rel_posix: str) -> str | None:
    parts = rel_posix.split("/")
    if parts[0] == "app":
        return ":app"
    if len(parts) >= 2 and parts[0] in ("core", "feature"):
        return f":{parts[0]}:{parts[1]}"
    return None


def _walk_pruned(root: Path, tops: tuple[str, ...] = ("app", "core", "feature")):
    """Yields Path objects under top-level dirs while pruning build/ dirs."""
    skip_dirs = {"build", ".cxx", ".gradle", "target", "__pycache__"}
    for top in tops:
        top_dir = root / top
        if not top_dir.is_dir():
            continue
        for dirpath, dirnames, filenames in os.walk(top_dir):
            dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
            for fname in sorted(filenames):
                yield Path(dirpath) / fname


def extract_role_components(root: Path = REPO_ROOT) -> dict[str, list[dict[str, str]]]:
    by_module: dict[str, list[dict[str, str]]] = {}
    for kt in _walk_pruned(root):
        if not kt.name.endswith(".kt"):
            continue
        rel = kt.relative_to(root).as_posix()
        if "/src/test/" in rel or "/src/androidTest/" in rel:
            continue
        if not kt.name.endswith(ROLE_SUFFIXES):
            continue
        module = _module_for_rel_path(rel)
        if module is None:
            continue
        by_module.setdefault(module, []).append(
            {
                "name": kt.stem,
                "path": rel,
            }
        )
    return {k: sorted(v, key=lambda item: (item["name"], item["path"])) for k, v in sorted(by_module.items())}


def extract_fragment_string_files(root: Path = REPO_ROOT) -> list[str]:
    found: set[str] = set()
    for xml in _walk_pruned(root):
        if not (xml.name.startswith("strings_") and xml.name.endswith(".xml")):
            continue
        rel = xml.relative_to(root).as_posix()
        if "/src/main/res/values" not in rel:
            continue
        found.add(rel)
    return sorted(found)


def build_generated_index(root: Path = REPO_ROOT) -> dict:
    return {
        "schemaVersion": 1,
        "generatedBy": "scripts/sync_feature_catalog.py",
        "modules": extract_modules(root),
        "screens": extract_screens(root),
        "userSettingsFields": extract_user_settings_fields(root),
        "fragmentStringFiles": extract_fragment_string_files(root),
        "componentsByModule": extract_role_components(root),
    }


def validate_catalog(root: Path = REPO_ROOT, generated: dict | None = None) -> list[str]:
    errors: list[str] = []
    if generated is None:
        generated = build_generated_index(root)

    catalog_file = root / CATALOG_PATH
    if not catalog_file.is_file():
        return [f"Missing catalog file: {CATALOG_PATH.as_posix()}"]

    catalog = json.loads(catalog_file.read_text(encoding="utf-8"))
    features = catalog.get("features", [])

    known_modules = set(generated["modules"])
    known_screens = set(generated["screens"])
    feature_modules = {m for m in known_modules if m.startswith(":feature:")}

    covered_modules: set[str] = set()
    covered_screens: set[str] = set()
    seen_ids: set[str] = set()

    for entry in features:
        fid = entry.get("id", "<missing-id>")
        if fid in seen_ids:
            errors.append(f"Duplicate feature id in catalog.json: {fid}")
        seen_ids.add(fid)

        for mod in entry.get("ownerModules", []):
            if mod not in known_modules:
                errors.append(f"Feature '{fid}' references unknown module: {mod}")
            covered_modules.add(mod)

        for sc in entry.get("screens", []):
            if sc not in known_screens:
                errors.append(f"Feature '{fid}' references unknown Screen: {sc}")
            covered_screens.add(sc)

        for key in ("spec", "todo"):
            rel_path = entry.get(key)
            if rel_path and not (root / rel_path).exists():
                errors.append(f"Feature '{fid}' references missing {key} file: {rel_path}")

    for mod in sorted(feature_modules - covered_modules):
        errors.append(f"Uncovered :feature:* module not mapped in catalog.json: {mod}")

    for sc in sorted(known_screens - covered_screens):
        errors.append(f"Uncovered Screen route not mapped in catalog.json: {sc}")

    for frag in generated.get("fragmentStringFiles", []):
        errors.append(
            f"Fragment strings file forbidden (merge into values*/strings.xml): {frag}"
        )

    gen_file = root / GENERATED_PATH
    expected_text = json.dumps(generated, ensure_ascii=False, indent=2) + "\n"
    if not gen_file.is_file():
        errors.append(
            f"Missing {GENERATED_PATH.as_posix()} (run: python scripts/sync_feature_catalog.py --write)"
        )
    elif gen_file.read_text(encoding="utf-8") != expected_text:
        errors.append(
            f"Stale {GENERATED_PATH.as_posix()} (run: python scripts/sync_feature_catalog.py --write)"
        )

    return errors


def write_generated_index(root: Path = REPO_ROOT) -> dict:
    generated = build_generated_index(root)
    gen_file = root / GENERATED_PATH
    gen_file.parent.mkdir(parents=True, exist_ok=True)
    gen_file.write_text(json.dumps(generated, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return generated


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Sync and validate Gyro feature catalog.")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--write", action="store_true", help="Regenerate docs/features/catalog.generated.json.")
    group.add_argument("--check", action="store_true", help="Verify catalog.json coverage and generated index freshness.")
    args = parser.parse_args(argv)

    if args.write:
        generated = write_generated_index(REPO_ROOT)
        print(
            f"UPDATED: {GENERATED_PATH.as_posix()} "
            f"({len(generated['modules'])} modules, {len(generated['screens'])} screens, "
            f"{len(generated['userSettingsFields'])} settings)"
        )
        errors = validate_catalog(REPO_ROOT, generated=generated)
        if errors:
            for err in errors:
                print(f"FAIL: {err}")
            return 1
        print("OK: docs/features/catalog.json covers all feature modules and Screen routes.")
        return 0

    errors = validate_catalog(REPO_ROOT)
    if errors:
        for err in errors:
            print(f"FAIL: {err}")
        return 1
    print("OK: Feature catalog and generated index are up to date.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
