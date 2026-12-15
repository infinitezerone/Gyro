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
headers_dest="$repo_root/crates/gyro-engine/ffmpeg-include"
base="https://github.com/$MPV_REPO/releases/download/$MPV_RELEASE"

tmpdir="$(mktemp -d -t "mpv-libs-XXXXXX")"
trap 'rm -rf "$tmpdir"' EXIT

download_asset() {
  local asset="$1"
  local out="$2"
  local token="${GH_TOKEN:-${GITHUB_TOKEN:-}}"

  if command -v gh >/dev/null 2>&1 && { [ -n "$token" ] || gh auth status >/dev/null 2>&1; }; then
    gh release download "$MPV_RELEASE" --repo "$MPV_REPO" --pattern "$asset" --output "$out" --clobber
    return 0
  fi

  if [ -n "$token" ]; then
    local release_json asset_url
    release_json=$(curl -fsSL --retry 3 --retry-delay 2 \
      -H "Authorization: Bearer $token" \
      -H "Accept: application/vnd.github+json" \
      "https://api.github.com/repos/$MPV_REPO/releases/tags/$MPV_RELEASE")
    asset_url=$(printf '%s' "$release_json" | python3 -c '
import json, sys
target = sys.argv[1]
data = json.load(sys.stdin)
for a in data.get("assets", []):
    if a.get("name") == target:
        print(a["url"])
        break
' "$asset")
    if [ -n "$asset_url" ]; then
      curl -fL --retry 3 --retry-delay 2 -m 600 \
        -H "Authorization: Bearer $token" \
        -H "Accept: application/octet-stream" \
        -o "$out" "$asset_url"
      return 0
    fi
  fi

  curl -fL --retry 3 --retry-delay 2 -m 600 -o "$out" "$base/$asset"
}

for abi in "${ABIS[@]}"; do
  target="$dest/$abi"
  if [ "$FORCE" -ne 1 ] && [ -f "$target/libavfilter.so" ] && [ "$(wc -c <"$target/libavfilter.so")" -gt 1000000 ]; then
    echo "== $abi already present, skipping (pass --force to re-download)"
    continue
  fi

  asset="mpv-libs-$abi.tar.gz"
  archive="$tmpdir/$asset"
  echo "== $abi: downloading $MPV_RELEASE from $MPV_REPO"
  download_asset "$asset" "$archive"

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

if [ "$FORCE" -ne 1 ] && [ -f "$headers_dest/libavformat/avformat.h" ]; then
  echo "== ffmpeg-headers already present, skipping (pass --force to re-download)"
else
  headers_archive="$tmpdir/ffmpeg-headers.tar.gz"
  echo "== ffmpeg-headers: downloading $MPV_RELEASE from $MPV_REPO"
  if download_asset "ffmpeg-headers.tar.gz" "$headers_archive"; then
    rm -rf "$headers_dest"
    mkdir -p "$headers_dest"
    tar -xzf "$headers_archive" -C "$headers_dest"
    echo "   ok ($(du -sh "$headers_dest" | cut -f1))"
  else
    echo "!! Warning: ffmpeg-headers.tar.gz not found in $MPV_RELEASE; run build-mpv-libs workflow to publish it." >&2
  fi
fi

echo "Done. libmpv $MPV_RELEASE is in app/src/main/jniLibs"
