#!/usr/bin/env python3
"""
Download a Google Material Symbols Rounded SVG and register it as a Gyro VectorDrawable.

Follows docs/ui_design_standards.md:
- Source: https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<symbol>/<variant>/24px.svg
- Output: core/designsystem/src/main/res/drawable/ic_<name>.xml (24dp, 960x960, #FFFFFFFF)
- Registers entries in GyroIcons.kt and updates icon count assertions in GyroIconsTest.kt.

Examples:
    python3 scripts/add_material_icon.py comment --name Danmaku --drawable ic_danmaku
    python3 scripts/add_material_icon.py bookmark --fill 0
    python3 scripts/add_material_icon.py arrow_back --auto-mirrored --dry-run
"""

from __future__ import annotations

import argparse
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

sys.dont_write_bytecode = True

REPO_ROOT = Path(__file__).resolve().parent.parent
DRAWABLE_DIR = REPO_ROOT / "core/designsystem/src/main/res/drawable"
GYRO_ICONS_KT = (
    REPO_ROOT
    / "core/designsystem/src/main/kotlin/dev/gyro/core/designsystem/icon/GyroIcons.kt"
)
GYRO_ICONS_TEST_KT = (
    REPO_ROOT
    / "core/designsystem/src/test/kotlin/dev/gyro/core/designsystem/icon/GyroIconsTest.kt"
)

TOKEN_RE = re.compile(r"([a-zA-Z])|([-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?)")
FLAG_RE = re.compile(r"[01]")


def build_material_symbol_url(symbol: str, wght: int = 500, fill: int = 1) -> str:
    """Builds the Google Fonts static Material Symbols Rounded SVG URL."""
    clean_symbol = symbol.strip().lower().replace("-", "_")
    if not clean_symbol:
        raise ValueError("Symbol name must not be blank.")
    parts = []
    if wght != 400:
        parts.append(f"wght{wght}")
    if fill == 1:
        parts.append("fill1")
    variant = "".join(parts) if parts else "default"
    return (
        "https://fonts.gstatic.com/s/i/short-term/release/"
        f"materialsymbolsrounded/{clean_symbol}/{variant}/24px.svg"
    )


def to_pascal_case(name: str) -> str:
    tokens = [t for t in re.split(r"[_\-\s]+", name.strip()) if t]
    return "".join(t[:1].upper() + t[1:] for t in tokens)


def format_num(value: float) -> str:
    rounded = round(value, 4)
    if abs(rounded) < 1e-6:
        return "0"
    text = f"{rounded:.4f}".rstrip("0").rstrip(".")
    return "0" if text == "-0" else text


def _read_number(path_data: str, pos: int) -> tuple[float, int]:
    while pos < len(path_data) and path_data[pos] in " \t\r\n,":
        pos += 1
    m = re.match(r"[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?", path_data[pos:])
    if not m:
        raise ValueError(f"Expected number at offset {pos} in path: {path_data[pos:pos+24]!r}")
    return float(m.group(0)), pos + m.end()


def _read_flag(path_data: str, pos: int) -> tuple[int, int]:
    while pos < len(path_data) and path_data[pos] in " \t\r\n,":
        pos += 1
    if pos >= len(path_data) or path_data[pos] not in ("0", "1"):
        raise ValueError(f"Expected arc flag (0/1) at offset {pos} in path")
    return int(path_data[pos]), pos + 1


def shift_svg_path_y(path_data: str, dy: float) -> str:
    """
    Shifts all absolute Y coordinates in an SVG path string by `dy`, leaving
    relative commands untouched. Supports compressed arc flags.
    """
    if abs(dy) < 1e-6:
        return path_data.strip()

    out: list[str] = []
    pos = 0
    length = len(path_data)
    current_cmd = ""

    param_counts = {
        "M": 2, "m": 2,
        "L": 2, "l": 2,
        "H": 1, "h": 1,
        "V": 1, "v": 1,
        "C": 6, "c": 6,
        "S": 4, "s": 4,
        "Q": 4, "q": 4,
        "T": 2, "t": 2,
        "A": 7, "a": 7,
        "Z": 0, "z": 0,
    }

    while pos < length:
        while pos < length and path_data[pos] in " \t\r\n,":
            pos += 1
        if pos >= length:
            break

        ch = path_data[pos]
        if ch.isalpha():
            current_cmd = ch
            pos += 1
            if current_cmd in ("Z", "z"):
                out.append(current_cmd)
            continue

        if not current_cmd or current_cmd not in param_counts:
            raise ValueError(f"Unexpected token {ch!r} at offset {pos}")

        emit_cmd = current_cmd
        if current_cmd == "A" or current_cmd == "a":
            rx, pos = _read_number(path_data, pos)
            ry, pos = _read_number(path_data, pos)
            rot, pos = _read_number(path_data, pos)
            large_arc, pos = _read_flag(path_data, pos)
            sweep, pos = _read_flag(path_data, pos)
            x, pos = _read_number(path_data, pos)
            y, pos = _read_number(path_data, pos)
            if current_cmd == "A":
                y += dy
            out.append(
                f"{emit_cmd}{format_num(rx)},{format_num(ry)} "
                f"{format_num(rot)} {large_arc} {sweep} {format_num(x)},{format_num(y)}"
            )
            continue

        count = param_counts[current_cmd]
        nums: list[float] = []
        for _ in range(count):
            val, pos = _read_number(path_data, pos)
            nums.append(val)

        if current_cmd == "V":
            nums[0] += dy
        elif current_cmd in ("M", "L", "T", "S", "Q", "C"):
            for idx in range(1, len(nums), 2):
                nums[idx] += dy

        if count == 1:
            out.append(f"{emit_cmd}{format_num(nums[0])}")
        else:
            pairs = [
                f"{format_num(nums[i])},{format_num(nums[i + 1])}"
                for i in range(0, len(nums), 2)
            ]
            out.append(f"{emit_cmd}{' '.join(pairs)}")

        # Implicit subsequent coordinate pairs after M/m are treated as L/l per SVG spec.
        if current_cmd == "M":
            current_cmd = "L"
        elif current_cmd == "m":
            current_cmd = "l"

    return "".join(out)


def svg_to_vector_drawable(svg_text: str, auto_mirrored: bool = False) -> str:
    """Converts a Material Symbols Rounded SVG document into an Android VectorDrawable XML string."""
    root = ET.fromstring(svg_text)
    view_box = root.attrib.get("viewBox", "0 -960 960 960").strip().split()
    if len(view_box) != 4:
        raise ValueError(f"Unsupported SVG viewBox: {root.attrib.get('viewBox')!r}")
    min_x, min_y, width, height = (float(v) for v in view_box)
    if width != 960.0 or height != 960.0 or min_x != 0.0:
        raise ValueError(
            f"Expected 960x960 Material Symbols viewBox starting at x=0, got {view_box}"
        )
    dy = -min_y  # Typically +960 when viewBox="0 -960 960 960"

    paths: list[str] = []
    for el in root.iter():
        tag = el.tag.split("}")[-1]
        if tag == "path":
            raw_d = el.attrib.get("d", "").strip()
            if raw_d:
                paths.append(shift_svg_path_y(raw_d, dy))

    if not paths:
        raise ValueError("No <path d=...> elements found in SVG.")

    auto_attr = '\n    android:autoMirrored="true"' if auto_mirrored else ""
    path_lines = "\n".join(
        f'    <path\n        android:fillColor="#FFFFFFFF"\n        android:pathData="{d}" />'
        for d in paths
    )
    return (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp"\n'
        '    android:height="24dp"\n'
        '    android:viewportWidth="960"\n'
        f'    android:viewportHeight="960"{auto_attr}>\n'
        f"{path_lines}\n"
        "</vector>\n"
    )


def register_in_gyro_icons(
    icons_source: str,
    symbol: str,
    kotlin_name: str,
    drawable_name: str,
    wght: int,
    fill: int,
    auto_mirrored: bool,
) -> str:
    """Inserts Res.<Name>, GyroIcons.<Name>, allDrawableNames, and allDrawableIds entries."""
    if f"val {kotlin_name}:" in icons_source or f'"{drawable_name}"' in icons_source:
        raise ValueError(
            f"Icon {kotlin_name!r} or drawable {drawable_name!r} is already registered in GyroIcons.kt."
        )

    mirrored_note = " · autoMirrored" if auto_mirrored else ""
    res_entry = (
        f"\n        /** Material Symbols `{symbol}` · fill={fill} · wght={wght}{mirrored_note} */\n"
        f"        @DrawableRes val {kotlin_name}: Int = R.drawable.{drawable_name}\n"
        "        // endregion\n"
        "    }"
    )
    res_anchor = "        // endregion\n    }"
    if res_anchor not in icons_source:
        raise ValueError("Could not locate Res endregion anchor in GyroIcons.kt.")
    updated = icons_source.replace(res_anchor, res_entry, 1)

    vec_entry = (
        f"\n    val {kotlin_name}: ImageVector\n"
        f"        @Composable get() = ImageVector.vectorResource(Res.{kotlin_name})\n\n"
        "    // endregion\n\n"
        "    internal val allDrawableNames"
    )
    vec_anchor = "\n    // endregion\n\n    internal val allDrawableNames"
    if vec_anchor not in updated:
        raise ValueError("Could not locate GyroIcons ImageVector endregion anchor in GyroIcons.kt.")
    updated = updated.replace(vec_anchor, vec_entry, 1)

    names_anchor = "    )\n\n    internal val allDrawableIds"
    if names_anchor not in updated:
        raise ValueError("Could not locate allDrawableNames closing anchor in GyroIcons.kt.")
    updated = updated.replace(
        names_anchor,
        f'        "{drawable_name}",\n    )\n\n    internal val allDrawableIds',
        1,
    )

    ids_anchor = "    )\n}"
    if not updated.rstrip().endswith(ids_anchor):
        raise ValueError("Could not locate allDrawableIds closing anchor in GyroIcons.kt.")
    idx = updated.rfind(ids_anchor)
    updated = updated[:idx] + f"        Res.{kotlin_name},\n    )" + updated[idx + len(ids_anchor) - 1 :]
    return updated


def update_gyro_icons_test(
    test_source: str,
    new_count: int,
    drawable_name: str,
    auto_mirrored: bool,
) -> str:
    """Updates expected icon count assertions (and expectedDirectionalIcons if mirrored)."""
    updated = re.sub(
        r"assertEquals\(\d+,\s*(GyroIcons\.allDrawable(?:Names|Ids)\.size|files\.size)\)",
        lambda m: f"assertEquals({new_count}, {m.group(1)})",
        test_source,
    )
    if auto_mirrored and f'"{drawable_name}"' not in updated:
        dir_anchor = '    )\n\n    private fun resolveDrawableDir'
        if dir_anchor not in updated:
            raise ValueError("Could not locate expectedDirectionalIcons anchor in GyroIconsTest.kt.")
        updated = updated.replace(
            dir_anchor,
            f'        "{drawable_name}",\n    )\n\n    private fun resolveDrawableDir',
            1,
        )
    return updated


def fetch_svg(url: str) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": "Gyro-Icon-Tool/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return resp.read().decode("utf-8")
    except urllib.error.HTTPError as err:
        raise RuntimeError(f"HTTP {err.code} fetching {url}") from err
    except urllib.error.URLError as err:
        raise RuntimeError(f"Network error fetching {url}: {err.reason}") from err


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Download a Material Symbols Rounded SVG and register it in GyroIcons.",
    )
    parser.add_argument("symbol", help="Material Symbols name, e.g. comment, bookmark, chat_bubble.")
    parser.add_argument("--name", help="Kotlin property name in GyroIcons (default: PascalCase of symbol).")
    parser.add_argument("--drawable", help="Drawable resource name (default: ic_<symbol>).")
    parser.add_argument("--fill", type=int, choices=[0, 1], default=1, help="Material Symbols fill axis (default: 1).")
    parser.add_argument("--wght", type=int, default=500, help="Material Symbols weight axis (default: 500).")
    parser.add_argument("--auto-mirrored", action="store_true", help="Enable android:autoMirrored for RTL icons.")
    parser.add_argument("--dry-run", action="store_true", help="Print output without modifying files.")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    symbol = args.symbol.strip().lower().replace("-", "_")
    kotlin_name = args.name or to_pascal_case(symbol)
    raw_drawable = (args.drawable or f"ic_{symbol}").strip().lower()
    drawable_name = raw_drawable if raw_drawable.startswith("ic_") else f"ic_{raw_drawable}"

    url = build_material_symbol_url(symbol, wght=args.wght, fill=args.fill)
    svg_text = fetch_svg(url)
    vector_xml = svg_to_vector_drawable(svg_text, auto_mirrored=args.auto_mirrored)

    target_xml = DRAWABLE_DIR / f"{drawable_name}.xml"
    if target_xml.exists() and not args.dry_run:
        print(f"FAIL: {target_xml.relative_to(REPO_ROOT)} already exists.", file=sys.stderr)
        return 1

    icons_src = GYRO_ICONS_KT.read_text(encoding="utf-8")
    updated_icons = register_in_gyro_icons(
        icons_source=icons_src,
        symbol=symbol,
        kotlin_name=kotlin_name,
        drawable_name=drawable_name,
        wght=args.wght,
        fill=args.fill,
        auto_mirrored=args.auto_mirrored,
    )
    new_count = len(re.findall(r'"ic_[^"]+"', updated_icons.split("allDrawableNames")[1].split("allDrawableIds")[0]))
    test_src = GYRO_ICONS_TEST_KT.read_text(encoding="utf-8")
    updated_test = update_gyro_icons_test(
        test_source=test_src,
        new_count=new_count,
        drawable_name=drawable_name,
        auto_mirrored=args.auto_mirrored,
    )

    if args.dry_run:
        print(f"Source URL : {url}")
        print(f"Drawable   : {target_xml.relative_to(REPO_ROOT)}")
        print(f"GyroIcons  : {kotlin_name} (total icons -> {new_count})")
        print("--- VectorDrawable XML ---")
        print(vector_xml, end="")
        return 0

    target_xml.write_text(vector_xml, encoding="utf-8", newline="\n")
    GYRO_ICONS_KT.write_text(updated_icons, encoding="utf-8", newline="\n")
    GYRO_ICONS_TEST_KT.write_text(updated_test, encoding="utf-8", newline="\n")
    print(
        f"OK: Added {kotlin_name} ({drawable_name}.xml) from {url}; "
        f"updated GyroIcons.kt and GyroIconsTest.kt (count={new_count})."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
