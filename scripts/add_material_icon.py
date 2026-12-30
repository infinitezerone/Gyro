#!/usr/bin/env python3
"""
Download a Google Material Symbols Rounded SVG and register it as a Gyro VectorDrawable.

Follows docs/ui_design_standards.md:
- Source: https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<symbol>/<variant>/24px.svg
- Output: core/designsystem/src/main/res/drawable/ic_<name>.xml (24dp, 960x960, #FFFFFFFF)
- Registers entries in GyroIcons.kt and updates icon count assertions in GyroIconsTest.kt.

Examples:
    python scripts/add_material_icon.py --search "subtitle"
    python scripts/add_material_icon.py --search "picture in picture" --limit 5
    python scripts/add_material_icon.py comment --name Danmaku --drawable ic_danmaku
    python scripts/add_material_icon.py bookmark --fill 0
    python scripts/add_material_icon.py arrow_back --auto-mirrored --dry-run
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

sys.dont_write_bytecode = True

METADATA_URL = (
    "https://fonts.google.com/metadata/icons?key=material_symbols&incomplete=true"
)
METADATA_CACHE_TTL_SECONDS = 7 * 24 * 60 * 60
ROUNDED_FAMILY = "Material Symbols Rounded"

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
    is_first_cmd = True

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

        # Per SVG spec, a leading lowercase 'm' is treated as an absolute moveto.
        treat_as_abs_moveto = current_cmd == "m" and is_first_cmd
        if current_cmd == "V" or treat_as_abs_moveto:
            if current_cmd == "V":
                nums[0] += dy
            else:
                nums[1] += dy
                emit_cmd = "M"
        elif current_cmd in ("M", "L", "T", "S", "Q", "C"):
            for idx in range(1, len(nums), 2):
                nums[idx] += dy
        is_first_cmd = False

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
    updated = updated[:idx] + f"        Res.{kotlin_name},\n    )\n" + updated[idx + len(ids_anchor) - 1 :]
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


def fetch_metadata_raw(url: str = METADATA_URL) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": "Gyro-Icon-Tool/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=25) as resp:
            return resp.read().decode("utf-8")
    except urllib.error.HTTPError as err:
        raise RuntimeError(f"HTTP {err.code} fetching metadata {url}") from err
    except urllib.error.URLError as err:
        raise RuntimeError(f"Network error fetching metadata {url}: {err.reason}") from err


def parse_metadata_payload(raw_text: str) -> list[dict[str, Any]]:
    """Parses Google Fonts icons metadata (stripping XSSI prefix) for Rounded symbols."""
    text = raw_text.lstrip()
    if text.startswith(")]}'"):
        text = text[4:].lstrip()
    data = json.loads(text)
    raw_icons = data.get("icons", [])
    result: list[dict[str, Any]] = []
    for entry in raw_icons:
        if ROUNDED_FAMILY in entry.get("unsupported_families", []):
            continue
        name = str(entry.get("name", "")).strip()
        if not name:
            continue
        result.append(
            {
                "name": name,
                "popularity": int(entry.get("popularity", 0) or 0),
                "categories": [str(c) for c in entry.get("categories", [])],
                "tags": [str(t) for t in entry.get("tags", [])],
            }
        )
    return result


def get_metadata_cache_path() -> Path:
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        return Path(local_app_data) / "gyro-icon-tool" / "material_symbols_rounded.json"
    xdg_cache = os.environ.get("XDG_CACHE_HOME")
    if xdg_cache:
        return Path(xdg_cache) / "gyro-icon-tool" / "material_symbols_rounded.json"
    return Path.home() / ".cache" / "gyro-icon-tool" / "material_symbols_rounded.json"


def load_material_symbols_metadata(
    refresh: bool = False,
    cache_path: Path | None = None,
) -> list[dict[str, Any]]:
    """Loads Rounded Material Symbols metadata from user cache or fetches from Google Fonts."""
    path = cache_path or get_metadata_cache_path()
    if not refresh and path.exists():
        age = time.time() - path.stat().st_mtime
        if age < METADATA_CACHE_TTL_SECONDS:
            try:
                cached = json.loads(path.read_text(encoding="utf-8"))
                if isinstance(cached, list) and cached:
                    return cached
            except (OSError, json.JSONDecodeError):
                pass

    symbols = parse_metadata_payload(fetch_metadata_raw())
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(
            json.dumps(symbols, ensure_ascii=False, separators=(",", ":")),
            encoding="utf-8",
            newline="\n",
        )
    except OSError:
        # Cache write failure should not block search.
        pass
    return symbols


def parse_existing_gyro_icons(icons_source: str) -> list[dict[str, str]]:
    """Extracts registered icons from GyroIcons.Res including optional Material Symbols metadata."""
    res_match = re.search(r"object Res\s*\{(.*?)\n    \}", icons_source, re.S)
    block = res_match.group(1) if res_match else icons_source
    pattern = re.compile(
        r"(?:/\*\*\s*(.*?)\s*\*/\s*)?"
        r"@DrawableRes\s+val\s+(\w+)\s*:\s*Int\s*=\s*R\.drawable\.(\w+)",
        re.S,
    )
    entries: list[dict[str, str]] = []
    for doc, kotlin_name, drawable_name in pattern.findall(block):
        doc_clean = " ".join((doc or "").split())
        sym_match = re.search(r"Material Symbols `([^`]+)`", doc_clean)
        fill_match = re.search(r"fill=([01])", doc_clean)
        wght_match = re.search(r"wght=(\d+)", doc_clean)
        entries.append(
            {
                "kotlin_name": kotlin_name,
                "drawable_name": drawable_name,
                "symbol": sym_match.group(1) if sym_match else "",
                "fill": fill_match.group(1) if fill_match else "",
                "wght": wght_match.group(1) if wght_match else "",
                "doc": doc_clean,
            }
        )
    return entries


SEARCH_STOPWORDS = frozenset({"a", "an", "and", "at", "by", "for", "in", "of", "on", "or", "the", "to"})


def _tokenize_query(query: str) -> list[str]:
    tokens = [t for t in re.split(r"[\s_\-]+", query.strip().lower()) if t]
    filtered = [t for t in tokens if t not in SEARCH_STOPWORDS]
    return filtered or tokens


def _split_identifier_tokens(name: str) -> set[str]:
    spaced = re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", name)
    return {t for t in re.split(r"[\s_\-]+", spaced.lower()) if t}


def _snake_to_words(name: str) -> str:
    return name.lower().replace("_", " ").replace("-", " ")


def search_existing_gyro_icons(
    existing: list[dict[str, str]],
    query: str,
    limit: int = 10,
) -> list[dict[str, str]]:
    """Finds existing GyroIcons entries matching query across Kotlin name, drawable, symbol, or doc."""
    norm = query.strip().lower()
    tokens = _tokenize_query(query)
    if not tokens:
        return []
    scored: list[tuple[int, dict[str, str]]] = []
    for entry in existing:
        k_lower = entry["kotlin_name"].lower()
        d_lower = entry["drawable_name"].lower()
        d_base = d_lower.removeprefix("ic_")
        s_lower = entry["symbol"].lower()
        d_words = _snake_to_words(d_base)
        s_words = _snake_to_words(s_lower)
        doc_lower = entry["doc"].lower()
        word_tokens = (
            _split_identifier_tokens(entry["kotlin_name"])
            | _split_identifier_tokens(d_base)
            | _split_identifier_tokens(s_lower)
        )
        doc_tokens = set(re.findall(r"[a-z0-9]+", doc_lower))

        score = 0
        if norm in (k_lower, d_lower, s_lower, d_words, s_words):
            score += 100
        elif norm.replace(" ", "_") in (s_lower, d_base):
            score += 95

        matched_tokens = 0
        for tok in tokens:
            if tok in word_tokens:
                score += 30
                matched_tokens += 1
            elif len(tok) >= 3 and (tok in k_lower or tok in s_lower or tok in d_base):
                score += 18
                matched_tokens += 1
            elif tok in doc_tokens:
                score += 10
                matched_tokens += 1

        if matched_tokens == len(tokens):
            score += 20
        if score > 0 and matched_tokens > 0:
            scored.append((score, entry))

    scored.sort(key=lambda item: (-item[0], item[1]["kotlin_name"].lower()))
    return [entry for _, entry in scored[:limit]]


def score_symbol_match(entry: dict[str, Any], query: str) -> int:
    """Scores a Material Symbols metadata entry against a search query."""
    norm = query.strip().lower()
    norm_snake = re.sub(r"[\s\-]+", "_", norm)
    tokens = _tokenize_query(query)
    if not tokens:
        return 0

    name = str(entry.get("name", "")).lower()
    name_parts = set(name.split("_"))
    tags = [str(t).lower() for t in entry.get("tags", [])]
    categories = [str(c).lower() for c in entry.get("categories", [])]

    score = 0
    if name == norm_snake or name == norm:
        score += 1000
    elif name.startswith(norm_snake):
        score += 240
    elif norm_snake in name:
        score += 140

    if norm in tags:
        score += 180

    matched_tokens = 0
    for tok in tokens:
        tok_score = 0
        if tok in name_parts:
            tok_score = max(tok_score, 80)
        elif any(part.startswith(tok) for part in name_parts):
            tok_score = max(tok_score, 55)
        elif tok in name:
            tok_score = max(tok_score, 35)

        if tok in tags:
            tok_score = max(tok_score, 45)
        elif any(tok in t for t in tags):
            tok_score = max(tok_score, 20)

        if any(tok in c for c in categories):
            tok_score = max(tok_score, 12)

        if tok_score > 0:
            score += tok_score
            matched_tokens += 1

    if matched_tokens == len(tokens) and len(tokens) > 1:
        score += 60
    elif matched_tokens < len(tokens):
        score = int(score * 0.5)

    return score


def search_material_symbols(
    symbols: list[dict[str, Any]],
    query: str,
    limit: int = 10,
) -> list[dict[str, Any]]:
    """Returns top matching Rounded Material Symbols ordered by score then popularity."""
    scored: list[tuple[int, int, str, dict[str, Any]]] = []
    for entry in symbols:
        s = score_symbol_match(entry, query)
        if s > 0:
            scored.append((s, int(entry.get("popularity", 0) or 0), entry["name"], entry))
    scored.sort(key=lambda item: (-item[0], -item[1], item[2]))
    return [entry for _, _, _, entry in scored[:limit]]


def format_search_report(
    query: str,
    existing_matches: list[dict[str, str]],
    symbol_matches: list[dict[str, Any]],
    symbol_to_existing: dict[str, list[dict[str, str]]],
) -> str:
    """Formats existing GyroIcons matches and Material Symbols Rounded candidates."""
    lines: list[str] = [f"Search: {query!r}"]
    lines.append("")
    lines.append(f"Existing in GyroIcons ({len(existing_matches)}):")
    if existing_matches:
        for e in existing_matches:
            sym_info = f"symbol={e['symbol']}" if e["symbol"] else "symbol=custom/unannotated"
            variant = ""
            if e["fill"]:
                variant += f" fill={e['fill']}"
            if e["wght"]:
                variant += f" wght={e['wght']}"
            lines.append(
                f"  - GyroIcons.{e['kotlin_name']} ({e['drawable_name']}.xml) | {sym_info}{variant}"
            )
    else:
        lines.append("  (none)")

    lines.append("")
    lines.append(f"Material Symbols Rounded ({len(symbol_matches)}):")
    if symbol_matches:
        for m in symbol_matches:
            name = m["name"]
            cats = ", ".join(m.get("categories", [])) or "-"
            tags = ", ".join(m.get("tags", [])[:6])
            already = symbol_to_existing.get(name, [])
            added_tag = (
                " [ADDED: " + ", ".join(f"GyroIcons.{a['kotlin_name']}" for a in already) + "]"
                if already
                else ""
            )
            lines.append(
                f"  - {name} (pop={m.get('popularity', 0)} | {cats}){added_tag}"
            )
            if tags:
                lines.append(f"      tags: {tags}")
    else:
        lines.append("  (none)")
    return "\n".join(lines)


def build_symbol_to_existing_map(
    existing: list[dict[str, str]],
) -> dict[str, list[dict[str, str]]]:
    mapping: dict[str, list[dict[str, str]]] = {}
    for entry in existing:
        if entry["symbol"]:
            mapping.setdefault(entry["symbol"], []).append(entry)
    return mapping


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Search or download a Material Symbols Rounded SVG and register it in GyroIcons.",
    )
    parser.add_argument(
        "symbol",
        nargs="?",
        help="Material Symbols name, e.g. comment, bookmark, chat_bubble.",
    )
    parser.add_argument(
        "--search",
        metavar="QUERY",
        help="Search existing GyroIcons and official Material Symbols Rounded metadata.",
    )
    parser.add_argument(
        "--limit",
        type=int,
        default=10,
        help="Max number of search results per section (default: 10).",
    )
    parser.add_argument(
        "--refresh-cache",
        action="store_true",
        help="Force refreshing the local Material Symbols metadata cache.",
    )
    parser.add_argument("--name", help="Kotlin property name in GyroIcons (default: PascalCase of symbol).")
    parser.add_argument("--drawable", help="Drawable resource name (default: ic_<symbol>).")
    parser.add_argument("--fill", type=int, choices=[0, 1], default=1, help="Material Symbols fill axis (default: 1).")
    parser.add_argument("--wght", type=int, default=500, help="Material Symbols weight axis (default: 500).")
    parser.add_argument("--auto-mirrored", action="store_true", help="Enable android:autoMirrored for RTL icons.")
    parser.add_argument("--dry-run", action="store_true", help="Print output without modifying files.")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    icons_src = GYRO_ICONS_KT.read_text(encoding="utf-8")
    existing = parse_existing_gyro_icons(icons_src)
    symbol_to_existing = build_symbol_to_existing_map(existing)

    if args.search is not None:
        query = args.search.strip()
        if not query:
            print("FAIL: --search query must not be blank.", file=sys.stderr)
            return 2
        limit = max(1, args.limit)
        existing_matches = search_existing_gyro_icons(existing, query, limit=limit)
        symbols = load_material_symbols_metadata(refresh=args.refresh_cache)
        symbol_matches = search_material_symbols(symbols, query, limit=limit)
        print(
            format_search_report(
                query=query,
                existing_matches=existing_matches,
                symbol_matches=symbol_matches,
                symbol_to_existing=symbol_to_existing,
            )
        )
        return 0

    if not args.symbol:
        print(
            "FAIL: provide a Material Symbols <symbol> name, or use --search <query>.",
            file=sys.stderr,
        )
        return 2

    symbol = args.symbol.strip().lower().replace("-", "_")
    kotlin_name = args.name or to_pascal_case(symbol)
    raw_drawable = (args.drawable or f"ic_{symbol}").strip().lower()
    drawable_name = raw_drawable if raw_drawable.startswith("ic_") else f"ic_{raw_drawable}"

    if symbol in symbol_to_existing:
        existing_desc = ", ".join(
            f"GyroIcons.{e['kotlin_name']} ({e['drawable_name']}.xml, fill={e['fill'] or '?'})"
            for e in symbol_to_existing[symbol]
        )
        print(f"NOTE: Material Symbols `{symbol}` is already used by: {existing_desc}")

    url = build_material_symbol_url(symbol, wght=args.wght, fill=args.fill)
    try:
        svg_text = fetch_svg(url)
    except RuntimeError as err:
        print(f"FAIL: {err}", file=sys.stderr)
        if "HTTP 404" in str(err):
            try:
                symbols = load_material_symbols_metadata(refresh=args.refresh_cache)
                suggestions = search_material_symbols(symbols, symbol, limit=5)
                if suggestions:
                    print("Did you mean one of these Material Symbols Rounded?", file=sys.stderr)
                    for s in suggestions:
                        print(f"  - {s['name']} (pop={s.get('popularity', 0)})", file=sys.stderr)
            except RuntimeError:
                pass
        return 1

    vector_xml = svg_to_vector_drawable(svg_text, auto_mirrored=args.auto_mirrored)

    target_xml = DRAWABLE_DIR / f"{drawable_name}.xml"
    if target_xml.exists() and not args.dry_run:
        print(f"FAIL: {target_xml.relative_to(REPO_ROOT)} already exists.", file=sys.stderr)
        return 1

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
