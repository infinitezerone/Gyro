#!/usr/bin/env python3
"""
Shared pre-push gates for Gyro.

`scripts/jj_guard.py push` and `.githooks/pre-push` both import this module so
the fast `cargo fmt --check` gate, the conditional Rust lint/test gate, and the
Android Detekt/Lint gate cannot drift apart.

Git invokes `.githooks/pre-push` with ref updates on stdin. Jujutsu does not:
`jj git push` currently runs `git push --no-verify`, so jj users only get these
gates through `jj_guard.py push`. When that command has already run the gates,
it sets GYRO_SKIP_PRE_PUSH_GATES=1 so a future jj that starts honoring hooks
will not repeat the expensive checks.

Usage:
    python scripts/pre_push_checks.py --hook < pre-push-stdin
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent

ANDROID_PREFIXES = ("app/", "core/", "feature/", "baselineprofile/", "build-logic/", "gradle/")
ANDROID_SUFFIXES = (".kt", ".kts", ".xml")
RUST_PREFIXES = ("crates/", "rust/")
RUST_FILES = ("Cargo.toml", "Cargo.lock")
SKIP_GATES_ENV = "GYRO_SKIP_PRE_PUSH_GATES"
ZERO_SHA = re.compile(r"^0+$")


def run_streaming(cmd: list[str], label: str, env: dict[str, str] | None = None) -> None:
    """Runs a build/test command with inherited stdio, exiting on failure."""
    print(f"==> {label}: {' '.join(cmd)}")
    proc = subprocess.run(cmd, cwd=REPO_ROOT, env=env)
    if proc.returncode != 0:
        raise SystemExit(proc.returncode)


def _read_sdk_dir_from_local_properties() -> Path | None:
    local_props = REPO_ROOT / "local.properties"
    if not local_props.is_file():
        return None
    for raw in local_props.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or not line.startswith("sdk.dir"):
            continue
        _, _, value = line.partition("=")
        unescaped = value.strip().replace("\\:", ":").replace("\\\\", "\\")
        if unescaped:
            return Path(unescaped)
    return None


def _ndk_host_tags() -> tuple[str, ...]:
    if os.name == "nt":
        return ("windows-x86_64",)
    if sys.platform == "darwin":
        return ("darwin-arm64", "darwin-x86_64")
    return ("linux-x86_64",)


def _ndk_version_sort_key(path: Path) -> tuple[int, ...]:
    parts: list[int] = []
    for token in re.split(r"[^0-9]+", path.name):
        if token:
            parts.append(int(token))
    return tuple(parts)


def detect_android_ndk_env() -> dict[str, str]:
    """Returns an env dict with Android NDK clang/ar configured if available."""
    env = os.environ.copy()
    existing_cc = env.get("CC_aarch64_linux_android", "").strip()
    if existing_cc and Path(existing_cc).is_file():
        return env

    sdk_candidates = [
        env.get("ANDROID_HOME", "").strip(),
        env.get("ANDROID_SDK_ROOT", "").strip(),
    ]
    sdk_dir = next((Path(p) for p in sdk_candidates if p and Path(p).is_dir()), None)
    if sdk_dir is None:
        sdk_dir = _read_sdk_dir_from_local_properties()
    if sdk_dir is None or not sdk_dir.is_dir():
        return env

    ndk_root = sdk_dir / "ndk"
    if not ndk_root.is_dir():
        return env

    candidates = [
        d for d in ndk_root.iterdir()
        if d.is_dir() and not d.name.startswith(".") and not d.name.endswith(".incomplete")
    ]
    candidates.sort(key=_ndk_version_sort_key, reverse=True)

    clang_suffix = ".cmd" if os.name == "nt" else ""
    ar_name = "llvm-ar.exe" if os.name == "nt" else "llvm-ar"
    for ndk_dir in candidates:
        prebuilt = ndk_dir / "toolchains" / "llvm" / "prebuilt"
        for host_tag in _ndk_host_tags():
            bin_dir = prebuilt / host_tag / "bin"
            if not bin_dir.is_dir():
                continue
            preferred_clang = bin_dir / f"aarch64-linux-android24-clang{clang_suffix}"
            if preferred_clang.is_file():
                cc_path = preferred_clang
            else:
                matches = sorted(bin_dir.glob(f"aarch64-linux-android*-clang{clang_suffix}"))
                if not matches:
                    continue
                cc_path = matches[0]
            ar_path = bin_dir / ar_name
            if not ar_path.is_file():
                continue
            env["PATH"] = f"{bin_dir}{os.pathsep}{env.get('PATH', '')}"
            env["CC_aarch64_linux_android"] = str(cc_path)
            env["AR_aarch64_linux_android"] = str(ar_path)
            return env
    return env


def affected_gradle_modules(paths: list[str]) -> list[str]:
    """Returns sorted unique Gradle module paths whose Kotlin sources were touched."""
    modules: set[str] = set()
    for path in paths:
        if not path.endswith(".kt"):
            continue
        parts = path.split("/")
        if parts[0] == "app" and (REPO_ROOT / "app" / "build.gradle.kts").is_file():
            modules.add(":app")
        elif len(parts) >= 2 and parts[0] in ("core", "feature"):
            if (REPO_ROOT / parts[0] / parts[1] / "build.gradle.kts").is_file():
                modules.add(f":{parts[0]}:{parts[1]}")
    return sorted(modules)


def run_incremental_detekt(modules: list[str]) -> None:
    """Runs Detekt only on the specified Gradle modules."""
    if not modules:
        return
    run_streaming(
        [gradlew_path(), *[f"{m}:detekt" for m in modules]],
        f"Android Detekt ({', '.join(modules)})",
    )


def git_output(*args: str, check: bool = True) -> str:
    """Runs git from the repository root and returns stdout."""
    proc = subprocess.run(
        ["git", *args],
        cwd=REPO_ROOT,
        text=True,
        encoding="utf-8",
        errors="replace",
        capture_output=True,
        check=False,
    )
    if check and proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip() or f"git {' '.join(args)} failed")
    return proc.stdout


def gradlew_path() -> str:
    """Returns the platform-specific Gradle wrapper executable path."""
    return str(REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))


def touches_android_sources(paths: list[str]) -> bool:
    """Returns True if any changed path affects Kotlin/Android/Gradle sources."""
    return any(
        p.endswith(ANDROID_SUFFIXES) or p.startswith(ANDROID_PREFIXES)
        for p in paths
    )


def touches_rust_sources(paths: list[str]) -> bool:
    """Returns True if any changed path affects the Rust workspace."""
    return any(
        p.startswith(RUST_PREFIXES) or p in RUST_FILES or p.endswith("/Cargo.toml")
        for p in paths
    )


def skip_expensive_gates() -> bool:
    """Returns True when a parent push already ran the expensive gates."""
    return os.environ.get(SKIP_GATES_ENV, "").strip() == "1"


def run_rust_fmt() -> None:
    """Runs the fast workspace rustfmt check. Independent of which files changed."""
    if shutil.which("cargo") is None:
        print("FAIL: cargo is required to run cargo fmt --check before push.", file=sys.stderr)
        raise SystemExit(1)
    run_streaming(["cargo", "fmt", "--check"], "Rust fmt")


def run_rust_lint_and_tests() -> None:
    """Runs strict host + Android Clippy, cargo check, and Rust unit tests."""
    run_streaming(
        ["cargo", "clippy", "--workspace", "--all-targets", "--", "-D", "warnings"],
        "Rust clippy (host)",
    )
    run_streaming(
        ["cargo", "clippy", "--workspace", "--target", "aarch64-linux-android", "--", "-D", "warnings"],
        "Rust clippy (Android)",
        env=detect_android_ndk_env(),
    )
    run_streaming(["cargo", "check", "--workspace", "--all-targets"], "Rust check")
    run_streaming(["cargo", "test", "--workspace"], "Rust test")


def run_rust_checks() -> None:
    """Runs formatting, strict host + Android Clippy, and Rust unit tests."""
    run_rust_fmt()
    run_rust_lint_and_tests()


def run_android_pre_push_checks() -> None:
    """Runs the default Android pre-push gate: Detekt, unit-test compilation, and both flavor Lint variants."""
    run_streaming(
        [
            gradlew_path(),
            "detekt",
            "compileDebugUnitTestKotlin",
            ":core:model:compileTestKotlin",
            ":app:compileStandardDebugUnitTestKotlin",
            ":app:lintStandardDebug",
            ":app:lintAiDebug",
        ],
        "Android Detekt, unit-test compilation, and Lint",
    )


def run_android_checks() -> None:
    """Runs Gradle unit tests, debug APK assembly (with boundary/JNI checks), Detekt, Lint, and Kover."""
    gradlew = gradlew_path()
    run_streaming([gradlew, "testDebugUnitTest", "--continue"], "Android unit tests")
    run_streaming([gradlew, "assembleDebug"], "Android assembleDebug")
    run_streaming(
        [
            gradlew,
            "detekt",
            ":app:lintStandardDebug",
            ":app:lintAiDebug",
            ":core:engine:koverVerifyDebug",
            ":core:domain:koverVerifyDebug",
        ],
        "Android Detekt, Lint, and Kover",
    )


def parse_pre_push_updates(stdin_text: str) -> list[tuple[str, str, str, str]]:
    """Parses Git pre-push stdin lines: local_ref local_sha remote_ref remote_sha."""
    updates: list[tuple[str, str, str, str]] = []
    for raw in stdin_text.splitlines():
        parts = raw.split()
        if len(parts) != 4:
            continue
        updates.append((parts[0], parts[1], parts[2], parts[3]))
    return updates


def is_deletion_only(updates: list[tuple[str, str, str, str]]) -> bool:
    """Returns True when every ref update is a branch/tag deletion."""
    return bool(updates) and all(ZERO_SHA.match(local_sha) for _, local_sha, _, _ in updates)


def _default_base_ref() -> str | None:
    for candidate in ("origin/master", "master"):
        proc = subprocess.run(
            ["git", "rev-parse", "--verify", candidate],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
        )
        if proc.returncode == 0:
            return candidate
    return None


def _diff_names(base: str, head: str) -> list[str]:
    output = git_output("diff", "--name-only", base, head, check=False)
    return [line.strip().replace("\\", "/") for line in output.splitlines() if line.strip()]


def changed_files_for_updates(updates: list[tuple[str, str, str, str]]) -> list[str]:
    """Returns unique paths touched by the refs Git is about to push."""
    seen: set[str] = set()
    files: list[str] = []

    def add_all(paths: list[str]) -> None:
        for path in paths:
            if path not in seen:
                seen.add(path)
                files.append(path)

    if not updates:
        base = _default_base_ref()
        if base:
            add_all(_diff_names(base, "HEAD"))
        return files

    fallback_base = _default_base_ref()
    for _local_ref, local_sha, _remote_ref, remote_sha in updates:
        if ZERO_SHA.match(local_sha):
            continue
        if ZERO_SHA.match(remote_sha):
            if fallback_base:
                merge_base = git_output("merge-base", fallback_base, local_sha, check=False).strip()
                base = merge_base or fallback_base
            else:
                base = f"{local_sha}^"
        else:
            base = remote_sha
        add_all(_diff_names(base, local_sha))
    return files


def run_hook_gates(stdin_text: str) -> int:
    """Runs Git-hook gates for the refs described by pre-push stdin."""
    updates = parse_pre_push_updates(stdin_text)
    if is_deletion_only(updates):
        print("OK: Deletion-only push; skipping Rust and Android pre-push gates.")
        return 0

    if skip_expensive_gates():
        print(f"OK: Skipping Rust/Android pre-push gates ({SKIP_GATES_ENV}=1).")
        return 0

    changed = changed_files_for_updates(updates)
    try:
        run_streaming(
            [sys.executable, str(SCRIPTS_DIR / "sync_feature_catalog.py"), "--check"],
            "Feature catalog check",
        )
        run_streaming(
            [sys.executable, str(SCRIPTS_DIR / "check_naming_standards.py"), "--check"],
            "Naming standards check",
        )
        run_rust_fmt()
        if touches_rust_sources(changed):
            run_rust_lint_and_tests()
        if touches_android_sources(changed):
            run_android_pre_push_checks()
    except SystemExit as exc:
        code = exc.code
        return int(code) if isinstance(code, int) else 1
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Shared Gyro pre-push gates.")
    parser.add_argument(
        "--hook",
        action="store_true",
        help="Read Git pre-push ref updates from stdin and run the hook gates.",
    )
    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    if not args.hook:
        parser.error("pass --hook to run the Git pre-push gates")
    return run_hook_gates(sys.stdin.read())


if __name__ == "__main__":
    sys.exit(main())
