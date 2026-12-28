#!/usr/bin/env python3
"""
Mechanical R8 / JNI keep-rule verifier for Gyro.

Enforces two gates that prevent silent runtime JNI crashes (e.g. SIGABRT on
`GetFieldID` returning null in minified release builds):

1. `--check-aars`: Scans every AAR under `third-party/`. Any AAR bundling
   `jni/**/*.so` with a missing or empty `proguard.txt` must have a matching
   `-keep class <pkg>.** { *; }` rule in the repository's `.pro` files.
2. `--variant <standard|ai> --seeds <seeds.txt> [--mapping <mapping.txt>]`:
   Verifies that every JNI boundary class, callback method, ServiceLoader
   provider, and Sherpa-ONNX config class/field survives R8 shrinking verbatim.

Pure standard library; runs in < 1 second with no device required.
"""

from __future__ import annotations

import argparse
import io
import re
import sys
import zipfile
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

REPO_ROOT = Path(__file__).resolve().parent.parent

# Baseline JNI/reflection symbols required in every release variant.
COMMON_SEED_CLASSES = (
    "dev.gyro.engine.GyroNative",
    "dev.gyro.core.data.repository.ModelArchiveNative",
    "dev.gyro.core.data.repository.ModelArchiveProgress",
)

COMMON_SEED_MEMBERS = (
    ("dev.gyro.engine.GyroNative", "onEvent"),
    ("dev.gyro.engine.GyroNative", "onEndFile"),
    ("dev.gyro.core.data.repository.ModelArchiveNative", "extract"),
    ("dev.gyro.core.data.repository.ModelArchiveProgress", "onProgress"),
)

# Additional JNI/ServiceLoader/third-party symbols required in the `ai` flavor.
AI_SEED_CLASSES = (
    "dev.gyro.engine.GyroLlamaNative",
    "dev.gyro.engine.SherpaOnnxSpeechRuntime",
    "dev.gyro.engine.LlamaHyMt3Runtime",
)

AI_SEED_MEMBERS = (
    ("dev.gyro.engine.SherpaOnnxSpeechRuntime", "SherpaOnnxSpeechRuntime()"),
    ("dev.gyro.engine.LlamaHyMt3Runtime", "LlamaHyMt3Runtime()"),
)

# Config/model types whose fields are looked up via JNI GetFieldID by libsherpa-onnx-jni.so.
SHERPA_REQUIRED_FIELDS: dict[str, tuple[str, ...]] = {
    "com.k2fsa.sherpa.onnx.VadModelConfig": (
        "sileroVadModelConfig",
        "sampleRate",
        "numThreads",
    ),
    "com.k2fsa.sherpa.onnx.SileroVadModelConfig": (
        "model",
        "threshold",
        "minSilenceDuration",
    ),
    "com.k2fsa.sherpa.onnx.OfflineModelConfig": (
        "senseVoice",
        "nemo",
        "moonshine",
        "qwen3Asr",
    ),
}

# Packages checked in mapping.txt so they are never renamed to obfuscated names.
COMMON_NO_RENAME_CLASSES = COMMON_SEED_CLASSES
AI_NO_RENAME_CLASSES = (
    *AI_SEED_CLASSES,
    "com.k2fsa.sherpa.onnx.Vad",
    "com.k2fsa.sherpa.onnx.VadModelConfig",
    "com.k2fsa.sherpa.onnx.SileroVadModelConfig",
    "com.k2fsa.sherpa.onnx.OfflineRecognizer",
    "com.k2fsa.sherpa.onnx.OfflineModelConfig",
)


def strip_proguard_comments(text: str) -> str:
    """Removes comments and blank lines from a ProGuard/R8 rules file."""
    lines = []
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if line:
            lines.append(line)
    return "\n".join(lines)


def collect_repo_keep_rules(repo_root: Path) -> str:
    """Collects non-comment rules from all tracked/local .pro files."""
    chunks: list[str] = []
    for pro in sorted(repo_root.rglob("*.pro")):
        if any(part in {"build", ".gradle", ".git", ".jj"} for part in pro.parts):
            continue
        chunks.append(strip_proguard_comments(pro.read_text(encoding="utf-8", errors="replace")))
    return "\n".join(chunks)


def infer_package_prefixes_from_classes_jar(jar_bytes: bytes) -> list[str]:
    """Extracts common top-level package prefixes (up to 4 segments) from a JAR."""
    packages: set[str] = set()
    with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
        for name in jar.namelist():
            if not name.endswith(".class") or name.startswith("META-INF/"):
                continue
            parts = name.split("/")[:-1]
            if not parts:
                continue
            # Use up to 4 segments (e.g. com.k2fsa.sherpa.onnx) as the SDK package root.
            packages.add(".".join(parts[: min(len(parts), 4)]))
    if not packages:
        return []
    # Collapse child packages when a parent prefix is already present.
    sorted_pkgs = sorted(packages)
    roots: list[str] = []
    for pkg in sorted_pkgs:
        if any(pkg == root or pkg.startswith(root + ".") for root in roots):
            continue
        roots.append(pkg)
    return roots


def is_package_broadly_kept(pkg: str, combined_rules: str) -> bool:
    """Returns True if combined rules keep `<pkg>.**` (or an ancestor) with `{ *; }`."""
    parts = pkg.split(".")
    candidates = [".".join(parts[:i]) for i in range(1, len(parts) + 1)]
    for candidate in candidates:
        pattern = re.compile(
            rf"-keep\s+(?:class|interface|@interface)\s+{re.escape(candidate)}\.\*\*\s*\{{\s*\*\s*;\s*\}}"
        )
        if pattern.search(combined_rules):
            return True
    return False


def check_native_aars(repo_root: Path) -> list[str]:
    """Checks third-party AARs containing native .so libs for ProGuard coverage."""
    third_party = repo_root / "third-party"
    if not third_party.is_dir():
        return []
    aars = sorted(third_party.rglob("*.aar"))
    if not aars:
        return []
    combined_rules = collect_repo_keep_rules(repo_root)
    violations: list[str] = []
    for aar_path in aars:
        rel = aar_path.relative_to(repo_root).as_posix()
        with zipfile.ZipFile(aar_path) as zf:
            names = zf.namelist()
            has_so = any(n.startswith("jni/") and n.endswith(".so") for n in names)
            if not has_so:
                continue
            proguard_text = ""
            if "proguard.txt" in names:
                proguard_text = strip_proguard_comments(
                    zf.read("proguard.txt").decode("utf-8", errors="replace")
                )
            if proguard_text:
                continue
            if "classes.jar" not in names:
                continue
            prefixes = infer_package_prefixes_from_classes_jar(zf.read("classes.jar"))
            for pkg in prefixes:
                if not is_package_broadly_kept(pkg, combined_rules):
                    violations.append(
                        f"{rel}: contains jni/*.so with empty/missing proguard.txt, "
                        f"and no `-keep class {pkg}.** {{ *; }}` rule exists in any .pro file."
                    )
    return violations


def parse_seeds(seeds_path: Path) -> tuple[set[str], dict[str, list[str]]]:
    """Parses R8 seeds.txt into a set of classes and a map of class -> member lines."""
    classes: set[str] = set()
    members: dict[str, list[str]] = {}
    for raw in seeds_path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.strip()
        if not line:
            continue
        if ":" in line:
            cls, member = line.split(":", 1)
            cls = cls.strip()
            classes.add(cls)
            members.setdefault(cls, []).append(member.strip())
        else:
            classes.add(line)
    return classes, members


def check_seeds(variant: str, seeds_path: Path) -> list[str]:
    """Verifies required JNI classes, callbacks, and fields exist in R8 seeds.txt."""
    if not seeds_path.is_file():
        return [f"Missing seeds file: {seeds_path}"]
    classes, members = parse_seeds(seeds_path)
    violations: list[str] = []

    req_classes = list(COMMON_SEED_CLASSES)
    req_members = list(COMMON_SEED_MEMBERS)
    req_fields: dict[str, tuple[str, ...]] = {}
    if variant == "ai":
        req_classes.extend(AI_SEED_CLASSES)
        req_members.extend(AI_SEED_MEMBERS)
        req_fields.update(SHERPA_REQUIRED_FIELDS)

    for cls in req_classes:
        if cls not in classes:
            violations.append(f"[{variant}] R8 seeds missing class: {cls}")

    for cls, token in req_members:
        cls_members = members.get(cls, [])
        if not any(re.search(rf"\b{re.escape(token)}", m) for m in cls_members):
            violations.append(f"[{variant}] R8 seeds missing member `{token}` on {cls}")

    for cls, fields in req_fields.items():
        cls_members = members.get(cls, [])
        for field in fields:
            # Match field declarations like `int sampleRate` or `java.lang.String model`.
            if not any(re.search(rf"\s{re.escape(field)}$", m) for m in cls_members):
                violations.append(f"[{variant}] R8 seeds missing field `{field}` on {cls}")

    return violations


def check_mapping_no_rename(variant: str, mapping_path: Path) -> list[str]:
    """Verifies critical JNI classes are mapped to their exact original names."""
    if not mapping_path.is_file():
        return [f"Missing mapping file: {mapping_path}"]
    required = list(COMMON_NO_RENAME_CLASSES)
    if variant == "ai":
        required.extend(AI_NO_RENAME_CLASSES)
    target_set = set(required)
    found_mappings: dict[str, str] = {}
    header_re = re.compile(r"^([A-Za-z0-9_.$]+)\s*->\s*([A-Za-z0-9_.$]+):\s*$")
    for raw in mapping_path.read_text(encoding="utf-8", errors="replace").splitlines():
        m = header_re.match(raw)
        if not m:
            continue
        orig, obf = m.group(1), m.group(2)
        if orig in target_set:
            found_mappings[orig] = obf

    violations: list[str] = []
    for cls in required:
        if cls not in found_mappings:
            violations.append(f"[{variant}] R8 mapping missing class: {cls}")
        elif found_mappings[cls] != cls:
            violations.append(
                f"[{variant}] R8 renamed JNI class {cls} -> {found_mappings[cls]}"
            )
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify R8 JNI keep rules and native AAR proguard coverage.")
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    parser.add_argument("--check-aars", action="store_true", help="Check third-party native AARs for proguard rules.")
    parser.add_argument("--variant", choices=("standard", "ai"), help="Release flavor to verify.")
    parser.add_argument("--seeds", type=Path, help="Path to R8 seeds.txt.")
    parser.add_argument("--mapping", type=Path, help="Optional path to R8 mapping.txt.")
    args = parser.parse_args(argv)

    if not args.check_aars and not args.variant:
        parser.error("Specify --check-aars and/or --variant with --seeds.")

    violations: list[str] = []
    if args.check_aars:
        violations.extend(check_native_aars(args.repo_root))

    if args.variant:
        if not args.seeds:
            parser.error("--seeds is required when --variant is specified.")
        violations.extend(check_seeds(args.variant, args.seeds))
        if args.mapping:
            violations.extend(check_mapping_no_rename(args.variant, args.mapping))

    if violations:
        print(f"FAIL: R8/JNI verification found {len(violations)} issue(s):", file=sys.stderr)
        for item in violations:
            print(f"  - {item}", file=sys.stderr)
        return 1

    checked: list[str] = []
    if args.check_aars:
        checked.append("native AAR proguard rules")
    if args.variant:
        checked.append(f"{args.variant} R8 seeds" + (" + mapping" if args.mapping else ""))
    print(f"OK: Verified {', '.join(checked)}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
