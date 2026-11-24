#!/usr/bin/env bash
#
# Fetches the mpv native libraries into app/src/main/jniLibs.
#
# The .so files are deliberately not in the repository (see .gitignore: "*.so"), but the build
# needs them: libmpv is loaded with dlopen at runtime rather than through the prebuilt AAR, because
# that AAR ships a 138 KB libavfilter without the audio filters the equaliser needs.
#
# Source: Gyro's own build-mpv-libs workflow release (built from official mpv-android buildscripts
# + mpv master + patches/mpv/*.patch). Override MPV_RELEASE or MPV_REPO if needed.

set -euo pipefail

MPV_REPO="${MPV_REPO:-infinitezerone/Gyro}"
MPV_RELEASE="${MPV_RELEASE:-mpv-libs-latest}"
FORCE="${FORCE:-0}"
if [ "${1:-}" = "--force" ] || [ "${1:-}" = "-f" ]; then
  FORCE=1
fi

ABIS=(arm64-v8a x86_64)

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dest="$repo_root/app/src/main/jniLibs"
base="https://github.com/$MPV_REPO/releases/download/$MPV_RELEASE"

for abi in "${ABIS[@]}"; do
  target="$dest/$abi"
  if [ "$FORCE" -ne 1 ] && [ -f "$target/libavfilter.so" ] && [ "$(wc -c <"$target/libavfilter.so")" -gt 1000000 ]; then
    echo "== $abi already present, skipping (pass --force to re-download)"
    continue
  fi

  archive="$(mktemp -t "mpv-libs-$abi-XXXXXX.tar.gz")"
  trap 'rm -f "$archive"' EXIT
  echo "== $abi: downloading $MPV_RELEASE from $MPV_REPO"
  curl -fL --retry 3 --retry-delay 2 -m 600 -o "$archive" \
    "$base/mpv-libs-$abi.tar.gz"

  mkdir -p "$target"
  tar -xzf "$archive" -C "$target"

  # The AAR it replaces had a 138 KB libavfilter; anything that small again means the wrong build.
  filter_size="$(wc -c <"$target/libavfilter.so")"
  if [ "$filter_size" -lt 1000000 ]; then
    echo "!! libavfilter.so is only $filter_size bytes - this build lacks the audio filters" >&2
    exit 1
  fi
  echo "   ok ($(du -sh "$target" | cut -f1))"
done

echo "Done. libmpv $MPV_RELEASE is in app/src/main/jniLibs"
