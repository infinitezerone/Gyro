#!/usr/bin/env python3
"""
Fetches the prebuilt sherpa-onnx Android AAR into a local Maven repository under
third-party/maven/ so :core:ai-runtime can depend on it via Maven coordinates
instead of a direct local .aar file (which breaks AGP's bundleReleaseAar check).

The AAR and generated POM (~40 MB) are excluded from git/jj via .gitignore and
downloaded on demand, matching the pattern used by scripts/fetch_mpv_libs.sh.
"""

import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path

MAVEN_GROUP = "com.k2fsa"
MAVEN_ARTIFACT = "sherpa-onnx-static-link-onnxruntime"
# Keep checksums in sync when bumping `sherpa-onnx` in gradle/libs.versions.toml.
SHA256_BY_VERSION = {
    "2.0.4": "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087",
}


def read_sherpa_version(repo_root: Path) -> str:
    toml_path = repo_root / "gradle" / "libs.versions.toml"
    content = toml_path.read_text(encoding="utf-8")
    match = re.search(r'^sherpa-onnx\s*=\s*"([^"]+)"', content, re.MULTILINE)
    if not match:
        raise RuntimeError(f"Missing `sherpa-onnx` version entry in {toml_path}")
    return match.group(1)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build_pom(version: str) -> str:
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd"
         xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <modelVersion>4.0.0</modelVersion>
  <groupId>{MAVEN_GROUP}</groupId>
  <artifactId>{MAVEN_ARTIFACT}</artifactId>
  <version>{version}</version>
  <packaging>aar</packaging>
</project>
"""


def download_url(url: str, part: Path) -> None:
    curl_bin = shutil.which("curl.exe") or shutil.which("curl")
    if curl_bin:
        subprocess.run(
            [
                curl_bin,
                "-fL",
                "--retry",
                "2",
                "--connect-timeout",
                "15",
                "--speed-limit",
                "10240",
                "--speed-time",
                "15",
                "-o",
                str(part),
                url,
            ],
            check=True,
        )
    else:
        req = urllib.request.Request(url, headers={"User-Agent": "Gyro-build"})
        with urllib.request.urlopen(req, timeout=180) as resp, part.open("wb") as out:
            shutil.copyfileobj(resp, out, length=256 * 1024)


def main() -> int:
    parser = argparse.ArgumentParser(description="Download sherpa-onnx Android AAR.")
    parser.add_argument(
        "--force", "-f", action="store_true", help="Re-download even if already present."
    )
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parent.parent
    version = read_sherpa_version(repo_root)
    expected_sha256 = SHA256_BY_VERSION.get(version)
    if not expected_sha256:
        print(
            f"No pinned SHA-256 for sherpa-onnx {version} in scripts/fetch_sherpa_onnx.py. "
            f"Update SHA256_BY_VERSION to match gradle/libs.versions.toml.",
            file=sys.stderr,
        )
        return 1

    aar_filename = f"{MAVEN_ARTIFACT}-{version}.aar"
    pom_filename = f"{MAVEN_ARTIFACT}-{version}.pom"
    direct_url = (
        f"https://github.com/k2-fsa/sherpa-onnx/releases/download/"
        f"v{version}/{aar_filename}"
    )
    pom_content = build_pom(version)

    artifact_dir = (
        repo_root
        / "third-party"
        / "maven"
        / Path(*MAVEN_GROUP.split("."))
        / MAVEN_ARTIFACT
        / version
    )
    dest = artifact_dir / aar_filename
    pom_dest = artifact_dir / pom_filename

    artifact_dir.mkdir(parents=True, exist_ok=True)
    if not pom_dest.is_file() or pom_dest.read_text(encoding="utf-8") != pom_content:
        pom_dest.write_text(pom_content, encoding="utf-8")
        print(f"Wrote Maven POM: {pom_dest}")

    if not args.force and dest.is_file():
        actual_sha256 = sha256_file(dest)
        if actual_sha256 == expected_sha256:
            print(f"sherpa-onnx AAR already present and verified: {dest} ({dest.stat().st_size} bytes)")
            return 0
        print(
            f"SHA-256 mismatch for cached {dest} (got {actual_sha256}, expected {expected_sha256}); "
            f"re-downloading.",
            file=sys.stderr,
        )

    part = artifact_dir / f"{aar_filename}.part"
    if part.exists():
        part.unlink()

    default_mirror = "" if os.environ.get("CI") == "true" else "https://gh-proxy.org/"
    mirror_prefix = os.environ.get("SHERPA_MIRROR_PREFIX", default_mirror).strip()
    candidates = []
    if mirror_prefix:
        candidates.append(f"{mirror_prefix.rstrip('/')}/{direct_url}")
    candidates.append(direct_url)

    last_error = None
    for url in candidates:
        print(f"Downloading {url} -> {dest}")
        try:
            download_url(url, part)
            actual_sha256 = sha256_file(part)
            if actual_sha256 != expected_sha256:
                raise ValueError(
                    f"SHA-256 mismatch: got {actual_sha256}, expected {expected_sha256}"
                )
            part.replace(dest)
            print(f"Done: {dest} ({dest.stat().st_size} bytes, sha256 verified)")
            return 0
        except Exception as exc:
            last_error = exc
            print(f"Failed ({url}): {exc}", file=sys.stderr)
            if part.exists():
                part.unlink()

    print(f"All download candidates failed: {last_error}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
