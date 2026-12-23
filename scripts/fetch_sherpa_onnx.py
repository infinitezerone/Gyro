#!/usr/bin/env python3
"""
Fetches the prebuilt sherpa-onnx Android AAR into core/ai-runtime/libs/.

The AAR (~40 MB) is excluded from git/jj via .gitignore and downloaded on demand,
matching the pattern used by scripts/fetch_mpv_libs.sh.
"""

import argparse
import os
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path

SHERPA_VERSION = "2.0.4"
AAR_FILENAME = f"sherpa-onnx-static-link-onnxruntime-{SHERPA_VERSION}.aar"
DIRECT_URL = (
    f"https://github.com/k2-fsa/sherpa-onnx/releases/download/"
    f"v{SHERPA_VERSION}/{AAR_FILENAME}"
)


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
    libs_dir = repo_root / "core" / "ai-runtime" / "libs"
    dest = libs_dir / AAR_FILENAME

    if not args.force and dest.is_file() and dest.stat().st_size > 1_000_000:
        print(f"sherpa-onnx AAR already present: {dest} ({dest.stat().st_size} bytes)")
        return 0

    libs_dir.mkdir(parents=True, exist_ok=True)
    part = libs_dir / f"{AAR_FILENAME}.part"
    if part.exists():
        part.unlink()

    default_mirror = "" if os.environ.get("CI") == "true" else "https://gh-proxy.org/"
    mirror_prefix = os.environ.get("SHERPA_MIRROR_PREFIX", default_mirror).strip()
    candidates = []
    if mirror_prefix:
        candidates.append(f"{mirror_prefix.rstrip('/')}/{DIRECT_URL}")
    candidates.append(DIRECT_URL)

    last_error = None
    for url in candidates:
        print(f"Downloading {url} -> {dest}")
        try:
            download_url(url, part)
            part.replace(dest)
            print(f"Done: {dest} ({dest.stat().st_size} bytes)")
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
