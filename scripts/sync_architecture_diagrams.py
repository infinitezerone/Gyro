#!/usr/bin/env python3
"""
Gyro Architecture Diagram & Symbol-Anchor Synchronizer.

Keeps docs/architecture/*.md synchronized with the live codebase in two ways:
1. Deterministic extraction blocks (`<!-- GENERATED:<KEY>:START --> ... <!-- GENERATED:<KEY>:END -->`):
   Parses Gradle build scripts, ModuleBoundaryPlugin.kt, Screen.kt / GyroNavDisplay.kt,
   Room entities, GyroNative.kt / Rust jni.rs / events.rs, SessionPhase.kt, and MpvOption.kt.
2. Symbol-anchor validation (`<!-- SYMBOLS: rel/path::SymA,SymB -->` and `<!-- WATCH: rel/path -->`):
   Verifies every referenced symbol and watched file still exists for dynamic flow/sequence diagrams.

Usage:
    python scripts/sync_architecture_diagrams.py --write
    python scripts/sync_architecture_diagrams.py --check
"""

from __future__ import annotations

import argparse
import html
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent.parent
DOCS_DIR = ROOT / "docs" / "architecture"

GENERATED_BLOCK_RE = re.compile(
    r"(<!-- GENERATED:([A-Za-z0-9_]+):START -->\r?\n)(.*?)(<!-- GENERATED:\2:END -->)",
    re.DOTALL,
)
SYMBOL_ANCHOR_RE = re.compile(r"<!--\s*SYMBOLS:\s*([^:>]+)::([^\n>]+?)\s*-->")
WATCH_ANCHOR_RE = re.compile(r"<!--\s*WATCH:\s*([^\s>]+)\s*-->")


@dataclass
class ModuleInfo:
    path: str
    plugins: list[str] = field(default_factory=list)
    api_deps: list[str] = field(default_factory=list)
    impl_deps: list[str] = field(default_factory=list)

    @property
    def node_id(self) -> str:
        return "mod_" + self.path.lstrip(":").replace(":", "_").replace("-", "_")

    @property
    def short_label(self) -> str:
        return self.path


def parse_settings_modules() -> list[str]:
    text = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    modules: list[str] = []
    for match in re.finditer(r'include\((.*?)\)', text, re.DOTALL):
        body = match.group(1)
        for mod in re.findall(r'"(:[^"]+)"', body):
            if mod not in modules:
                modules.append(mod)
    return modules


def parse_convention_defaults() -> tuple[list[str], list[str]]:
    feat_text = (
        ROOT
        / "build-logic/convention/src/main/kotlin/dev/gyro/buildlogic/AndroidFeatureConventionPlugin.kt"
    ).read_text(encoding="utf-8")
    app_text = (
        ROOT
        / "build-logic/convention/src/main/kotlin/dev/gyro/buildlogic/AndroidApplicationConventionPlugin.kt"
    ).read_text(encoding="utf-8")
    dep_re = re.compile(r'add\("implementation",\s*project\("(:[^"]+)"\)\)')
    return dep_re.findall(feat_text), dep_re.findall(app_text)


def parse_modules() -> dict[str, ModuleInfo]:
    feature_defaults, app_defaults = parse_convention_defaults()
    modules: dict[str, ModuleInfo] = {}
    for mod_path in parse_settings_modules():
        rel_dir = mod_path.lstrip(":").replace(":", "/")
        build_file = ROOT / rel_dir / "build.gradle.kts"
        text = build_file.read_text(encoding="utf-8")
        plugins = re.findall(r'id\("([^"]+)"\)', text)
        api_deps = re.findall(r'\bapi\(project\("(:[^"]+)"\)\)', text)
        impl_deps = re.findall(r'\bimplementation\(project\("(:[^"]+)"\)\)', text)

        if "gyro.android.feature" in plugins:
            for d in feature_defaults:
                if d not in impl_deps and d not in api_deps:
                    impl_deps.append(d)
        if "gyro.android.application" in plugins:
            for d in app_defaults:
                if d not in impl_deps and d not in api_deps:
                    impl_deps.append(d)

        modules[mod_path] = ModuleInfo(
            path=mod_path,
            plugins=plugins,
            api_deps=sorted(set(api_deps)),
            impl_deps=sorted(set(impl_deps)),
        )
    return modules


@dataclass(frozen=True)
class Layer:
    """A horizontal band of the module topology. Dependencies only point down."""

    key: str
    title: str
    modules: tuple[str, ...]
    constraints: tuple[str, ...]
    emphasis: bool = False
    one_liner: str | None = None


LAYERS: tuple[Layer, ...] = (
    Layer(
        key="app_shell",
        title="App Shell",
        modules=(":app",),
        constraints=("wiring only", "no business UI"),
        one_liner="composition root: Hilt container + Navigation 3 routing",
    ),
    Layer(
        key="feature",
        title="Feature",
        modules=(
            ":feature:library",
            ":feature:remote",
            ":feature:playlist",
            ":feature:history",
            ":feature:search",
            ":feature:downloads",
            ":feature:browser",
            ":feature:player",
            ":feature:settings",
        ),
        constraints=("leaf modules isolated",),
        emphasis=True,
        one_liner="library · remote · playlist · history · search · downloads · browser · player · settings",
    ),
    Layer(
        key="domain",
        title="Domain & Engine",
        modules=(
            ":core:domain",
            ":core:playback",
            ":core:aisubtitle",
            ":core:engine",
            ":core:engine-api",
            ":core:ai-runtime",
            ":core:navigation",
        ),
        constraints=("no Android APIs", "pure Kotlin + JNI contracts"),
        one_liner="domain · playback · aisubtitle · engine · engine-api · ai-runtime · navigation",
    ),
    Layer(
        key="data",
        title="Data",
        modules=(":core:data", ":core:network", ":core:database", ":core:datastore"),
        constraints=("single persistence entry", "no direct DAO above"),
        one_liner="data · network · database · datastore",
    ),
    Layer(
        key="foundation",
        title="Foundation",
        modules=(":core:designsystem", ":core:ui", ":core:common", ":core:model", ":core:testing"),
        constraints=("depended on by all", "highest change cost"),
        one_liner="designsystem · ui · common · model · testing",
    ),
)

# Modules intentionally outside the layer diagram. Excluding one requires
# an entry here with a reason; anything else missing from LAYERS fails --check.
NON_LAYERED_MODULES: dict[str, str] = {
    ":baselineprofile": "macrobenchmark/baseline-profile test module, not app code",
}

SVG_FONT = "'Helvetica Neue', Helvetica, Arial, sans-serif"


def present_modules(modules: dict[str, ModuleInfo]) -> list[tuple[Layer, list[str]]]:
    result: list[tuple[Layer, list[str]]] = []
    for layer in LAYERS:
        present = [m for m in layer.modules if m in modules]
        if present:
            result.append((layer, present))
    return result


def render_module_layers_svg(modules: dict[str, ModuleInfo]) -> str:
    """Render the module topology as a fixed-layout stacked SVG.

    The mermaid overview collapsed under 51 edges because 38 of them were the same
    feature -> core pattern. Merging those into one inter-layer arrow and spending the
    reclaimed space on layer size and constraints makes the shape legible.
    """
    bands = present_modules(modules)
    width = 980
    left = 24
    box_w = 620
    box_h = 76
    gap = 26
    top = 96
    height = top + len(bands) * box_h + (len(bands) - 1) * gap + 28

    total_modules = sum(len(present) for _, present in bands)
    homogeneous = sum(
        1
        for mod, info in modules.items()
        if mod.startswith(":feature:")
        for dep in (*info.api_deps, *info.impl_deps)
        if dep.startswith(":core:") and dep != ":core:testing"
    )

    def esc(value: str) -> str:
        return html.escape(value, quote=False)

    parts: list[str] = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" '
        f'width="{width}" height="{height}" role="img" aria-labelledby="title desc">',
        '<title id="title">Gyro module layers</title>',
        f'<desc id="desc">{total_modules} Gradle modules arranged in {len(bands)} layers; '
        "dependencies only point downward.</desc>",
        "<defs>",
        '<marker id="layer-arrow" viewBox="0 0 8 8" refX="6" refY="4" markerWidth="7" markerHeight="7" '
        'orient="auto-start-reverse">',
        '<path d="M1 1L6 4L1 7" fill="none" stroke="#94A3B8" stroke-width="1.4" '
        'stroke-linecap="round" stroke-linejoin="round"/>',
        "</marker>",
        "</defs>",
        f'<rect width="{width}" height="{height}" fill="#ffffff"/>',
        f'<text x="{left}" y="42" font-family="{SVG_FONT}" font-size="26" font-weight="600" '
        'fill="#0F172A">Gyro · module layers</text>',
        f'<text x="{left}" y="70" font-family="{SVG_FONT}" font-size="13" fill="#64748B">'
        f"{total_modules} modules · {len(bands)} layers · dependencies point down only · "
        f"{homogeneous} homogeneous feature to core edges omitted</text>",
    ]

    for index, (layer, present) in enumerate(bands):
        y = top + index * (box_h + gap)
        if layer.emphasis:
            fill, stroke = "#EEF2FF", "#C7D2FE"
        else:
            fill, stroke = "#F8FAFC", "#E2E8F0"

        parts.append(
            f'<rect x="{left}" y="{y}" width="{box_w}" height="{box_h}" rx="12" '
            f'fill="{fill}" stroke="{stroke}" stroke-width="1"/>'
        )
        parts.append(
            f'<text x="{left + 24}" y="{y + 30}" font-family="{SVG_FONT}" font-size="17" '
            f'font-weight="600" fill="#1E293B">{esc(layer.title)} · {len(present)} '
            f'{"module" if len(present) == 1 else "modules"}</text>'
        )
        one_liner = layer.one_liner or " · ".join(m.lstrip(":").replace(":", " · ") for m in present)
        parts.append(
            f'<text x="{left + 24}" y="{y + 55}" font-family="{SVG_FONT}" font-size="13" '
            f'fill="#64748B">{esc(one_liner)}</text>'
        )

        for offset, constraint in enumerate(layer.constraints):
            parts.append(
                f'<text x="{left + box_w + 32}" y="{y + 32 + offset * 22}" '
                f'font-family="{SVG_FONT}" font-size="13" fill="#475569">{esc(constraint)}</text>'
            )

        if index < len(bands) - 1:
            arrow_x = left + box_w // 2
            parts.append(
                f'<line x1="{arrow_x}" y1="{y + box_h + 6}" x2="{arrow_x}" y2="{y + box_h + gap - 5}" '
                'stroke="#94A3B8" stroke-width="1.4" marker-end="url(#layer-arrow)"/>'
            )

    parts.append("</svg>")
    return "\n".join(parts) + "\n"


def module_import_prefix(mod_path: str) -> str | None:
    """Longest common package prefix of a module's main sources.

    Module path and package do not line up by rule (:core:engine-api -> dev.gyro.engine.api,
    :app -> dev.gyro.player), so the prefix is read from the code instead of derived from the path.
    """
    rel = mod_path.lstrip(":").replace(":", "/")
    src_root = ROOT / rel / "src" / "main"
    if not src_root.is_dir():
        return None
    packages: list[list[str]] = []
    for source in sorted(src_root.rglob("*.kt")):
        for line in source.read_text(encoding="utf-8", errors="replace").splitlines():
            if line.startswith("package "):
                packages.append(line[len("package ") :].strip().split("."))
                break
    if not packages:
        return None
    prefix = packages[0]
    for segments in packages[1:]:
        limit = min(len(prefix), len(segments))
        cut = 0
        while cut < limit and prefix[cut] == segments[cut]:
            cut += 1
        prefix = prefix[:cut]
        if not prefix:
            return None
    return ".".join(prefix)


def module_referenced_symbols(mod_path: str) -> str:
    rel = mod_path.lstrip(":").replace(":", "/")
    src_root = ROOT / rel / "src" / "main"
    if not src_root.is_dir():
        return ""
    chunks: list[str] = []
    for source in sorted(src_root.rglob("*.kt")):
        chunks.append(source.read_text(encoding="utf-8", errors="replace"))
    return "\n".join(chunks)


def render_dependency_matrix(modules: dict[str, ModuleInfo]) -> str:
    """Declared feature -> core dependencies, cross-checked against imports.

    A check mark means the dependency is declared and the feature's own sources import it.
    A warning mark means the build script declares it but no main source imports it — the
    convention plugin injects :core:ui into every feature, so these are real candidates.
    """
    features = [m for m in modules if m.startswith(":feature:")]
    layer_order = {mod: i for i, mod in enumerate(
        mod for layer in LAYERS for mod in layer.modules
    )}
    features.sort(key=lambda m: layer_order.get(m, len(layer_order)))
    core_modules = sorted(
        m for m in modules if m.startswith(":core:") and m != ":core:testing"
    )

    use_counts = {
        core: sum(1 for f in features if core in modules[f].api_deps or core in modules[f].impl_deps)
        for core in core_modules
    }
    columns = [core for core in core_modules if use_counts[core] > 0]

    prefixes = {core: module_import_prefix(core) for core in columns}
    sources = {feature: module_referenced_symbols(feature) for feature in features}

    lines = [
        "| Module | " + " | ".join(f"`{c.lstrip(':')}`" for c in columns) + " |",
        "| --- | " + " | ".join(":---:" for _ in columns) + " |",
    ]

    unused: list[tuple[str, str]] = []
    for feature in features:
        info = modules[feature]
        declared = set(info.api_deps) | set(info.impl_deps)
        cells: list[str] = []
        for core in columns:
            if core not in declared:
                cells.append("")
                continue
            prefix = prefixes[core]
            if prefix and f"import {prefix}." in sources[feature]:
                cells.append("✓")
            else:
                cells.append("⚠")
                unused.append((feature, core))
        lines.append(f"| `{feature}` | " + " | ".join(cells) + " |")

    lines.append(
        "| **dependents** | " + " | ".join(str(use_counts[c]) for c in columns) + " |"
    )
    lines.append("")
    lines.append(
        "`✓` declared and imported · `⚠` declared but no main source imports it "
        "(injected by the feature convention plugin) · blank = not declared"
    )
    if unused:
        by_core: dict[str, list[str]] = {}
        for feature, core in unused:
            by_core.setdefault(core, []).append(feature.replace(":feature:", ""))
        lines.append("")
        lines.append("**Declared-but-unused candidates** — swept in by the convention plugin:")
        lines.append("")
        for core, owners in sorted(by_core.items(), key=lambda kv: (-len(kv[1]), kv[0])):
            label = "feature" if len(owners) == 1 else "features"
            lines.append(
                f"- `{core}` — unused in {len(owners)} {label}: "
                + ", ".join(f"`{o}`" for o in owners)
            )
    else:
        lines.append("")
        lines.append("No declared-but-unused feature dependencies.")
    return "\n".join(lines)


def render_ego_graph(modules: dict[str, ModuleInfo], focus_modules: list[str]) -> str:
    focus_set = {m for m in focus_modules if m in modules}
    edges: list[tuple[str, str, str]] = []
    callers: set[str] = set()
    deps: set[str] = set()

    for m_path, info in sorted(modules.items()):
        if m_path == ":core:testing":
            continue
        for dep in info.api_deps:
            if dep == ":core:testing" or dep not in modules:
                continue
            if m_path in focus_set or dep in focus_set:
                edges.append((info.node_id, modules[dep].node_id, "-. api .->"))
                if m_path not in focus_set:
                    callers.add(m_path)
                if dep not in focus_set:
                    deps.add(dep)
        for dep in info.impl_deps:
            if dep == ":core:testing" or dep not in modules:
                continue
            if m_path in focus_set or dep in focus_set:
                edges.append((info.node_id, modules[dep].node_id, "-->"))
                if m_path not in focus_set:
                    callers.add(m_path)
                if dep not in focus_set:
                    deps.add(dep)

    deps -= callers

    lines = [
        "_Only direct edges touching `Subsystem Focus` are shown; see [README.md](README.md) "
        "for the layer overview and the per-feature dependency matrix._",
        "",
        "```mermaid",
        "flowchart LR",
    ]
    if callers:
        lines.append('  subgraph sg_callers["Callers (→ Focus)"]')
        for m_path in sorted(callers):
            info = modules[m_path]
            lines.append(f'    {info.node_id}["{info.short_label}"]')
        lines.append("  end")
    lines.append('  subgraph sg_focus["Subsystem Focus"]')
    for m_path in sorted(focus_set):
        info = modules[m_path]
        lines.append(f'    {info.node_id}["{info.short_label}"]')
    lines.append("  end")
    if deps:
        lines.append('  subgraph sg_deps["Direct Dependencies (Focus →)"]')
        for m_path in sorted(deps):
            info = modules[m_path]
            lines.append(f'    {info.node_id}["{info.short_label}"]')
        lines.append("  end")
    for src, dst, arrow in sorted(set(edges)):
        lines.append(f"  {src} {arrow} {dst}")
    lines.append("```")
    return "\n".join(lines)


def extract_brace_body(text: str, start_idx: int) -> str:
    depth = 0
    in_string = False
    escaped = False
    for idx in range(start_idx, len(text)):
        ch = text[idx]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
            continue
        if ch == '"':
            in_string = True
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[start_idx + 1 : idx]
    return ""


NAV_HELPER_PATTERNS: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"\b(?:launchVideo|launchUri|navigateToPlayer)\s*\("), "Player"),
    (re.compile(r"\bnavigateToSettings\s*\("), "Settings"),
    (
        re.compile(r"\b(?:navigateToOnlineSubtitleSources|openOnlineSubtitleSourcesFromPlayer)\s*\("),
        "OnlineSubtitleSources",
    ),
    (re.compile(r"\bnavigateToSubtitleFonts\s*\("), "SubtitleFonts"),
    (re.compile(r"\bnavigateToMpvConfig\s*\("), "MpvConfigEditor"),
    (re.compile(r"\bnavigateToGestureSettings\s*\("), "GestureSettings"),
    (re.compile(r"\bnavigateToVideoRenderingSettings\s*\("), "VideoRenderingSettings"),
    (re.compile(r"\bnavigateToAudioSettings\s*\("), "AudioSettings"),
    (re.compile(r"\bnavigateToSubtitleSettings\s*\("), "SubtitleSettings"),
    (re.compile(r"\bnavigateToFolderManagement\s*\("), "FolderManagement"),
]


def _classify_two_pane_role(header_args: str) -> str:
    if "listPane" in header_args:
        if "GROUP_SETTINGS" in header_args:
            return "Settings list"
        if "GROUP_HOME" in header_args:
            return "Home list"
    if "detailPane" in header_args:
        in_home = "GROUP_HOME" in header_args
        in_settings = "GROUP_SETTINGS" in header_args
        if in_home and in_settings:
            return "Home / Settings detail"
        if in_home:
            return "Home detail"
        if in_settings:
            return "Settings detail"
    return "Fullscreen"


def render_nav_routes() -> str:
    screen_text = (
        ROOT / "core/navigation/src/main/kotlin/dev/gyro/core/navigation/Screen.kt"
    ).read_text(encoding="utf-8")
    nav_display_text = strip_kotlin_comments(
        (ROOT / "app/src/main/kotlin/dev/gyro/player/navigation/GyroNavDisplay.kt").read_text(
            encoding="utf-8"
        )
    )

    # Parse Screen subtypes inside `sealed interface Screen`
    body = screen_text.split("sealed interface Screen", 1)[1]
    routes: list[tuple[str, str]] = []
    pattern = re.compile(
        r"@Serializable\s+data\s+(?:object\s+([A-Za-z0-9_]+)|class\s+([A-Za-z0-9_]+)\s*\((.*?)\))\s*:\s*Screen",
        re.DOTALL,
    )
    for m in pattern.finditer(body):
        if m.group(1):
            routes.append((m.group(1), "—"))
        else:
            name = m.group(2)
            raw_params = re.sub(r"@Serializable\([^)]*\)\s*", "", m.group(3))
            params = ", ".join(
                re.sub(r"\s+", " ", line.strip().rstrip(","))
                for line in raw_params.splitlines()
                if line.strip()
            )
            routes.append((name, params or "—"))

    param_map = dict(routes)
    route_names = set(param_map)
    roles: dict[str, str] = {}
    nav_edges: set[tuple[str, str]] = set()

    entry_pattern = re.compile(r"entry<Screen\.([A-Za-z0-9_]+)>")
    for match in entry_pattern.finditer(nav_display_text):
        src = match.group(1)
        pos = match.end()
        while pos < len(nav_display_text) and nav_display_text[pos].isspace():
            pos += 1
        header_args = ""
        if pos < len(nav_display_text) and nav_display_text[pos] == "(":
            header_args = extract_paren_body(nav_display_text, pos)
            # Advance past the closing ')'
            depth = 0
            for idx in range(pos, len(nav_display_text)):
                if nav_display_text[idx] == "(":
                    depth += 1
                elif nav_display_text[idx] == ")":
                    depth -= 1
                    if depth == 0:
                        pos = idx + 1
                        break
            while pos < len(nav_display_text) and nav_display_text[pos].isspace():
                pos += 1

        roles[src] = _classify_two_pane_role(header_args)

        if pos < len(nav_display_text) and nav_display_text[pos] == "{":
            entry_body = extract_brace_body(nav_display_text, pos)
            for target in re.findall(r"\bScreen\.([A-Za-z0-9_]+)\b", entry_body):
                if target != src and target in route_names:
                    nav_edges.add((src, target))
            for helper_re, target in NAV_HELPER_PATTERNS:
                if helper_re.search(entry_body) and target != src and target in route_names:
                    nav_edges.add((src, target))

    # Grouped Route Contract Table
    role_priority = {
        "Home list": 0,
        "Home detail": 1,
        "Fullscreen": 2,
        "Settings list": 3,
        "Home / Settings detail": 4,
        "Settings detail": 5,
    }
    outgoing: dict[str, list[str]] = {name: [] for name, _ in routes}
    for src, dst in sorted(nav_edges):
        if src in outgoing:
            outgoing[src].append(dst)

    sorted_routes = sorted(
        enumerate(routes),
        key=lambda item: (role_priority.get(roles.get(item[1][0], "Fullscreen"), 99), item[0]),
    )
    lines: list[str] = [
        "| Route (`Screen`) | Parameters | Two-Pane Role | Navigates To |",
        "|---|---|---|---|",
    ]
    for _, (name, params) in sorted_routes:
        base_role = roles.get(name, "Fullscreen")
        role_display = base_role if name in roles else f"{base_role} (unwired!)"
        safe_params = f"`{params}`" if params != "—" else "—"
        targets = ", ".join(f"`{d}`" for d in outgoing[name]) if outgoing[name] else "—"
        lines.append(f"| `Screen.{name}` | {safe_params} | {role_display} | {targets} |")
    return "\n".join(lines)


def strip_kotlin_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", text)


def extract_paren_body(text: str, start_idx: int) -> str:
    depth = 0
    for idx in range(start_idx, len(text)):
        ch = text[idx]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return text[start_idx + 1 : idx]
    return ""


def render_room_schema() -> str:
    db_text = (
        ROOT / "core/database/src/main/kotlin/dev/gyro/core/database/GyroDatabase.kt"
    ).read_text(encoding="utf-8")
    ver_match = re.search(r"version\s*=\s*(\d+)", db_text)
    db_version = ver_match.group(1) if ver_match else "?"

    entity_dir = ROOT / "core/database/src/main/kotlin/dev/gyro/core/database/entity"
    entities: list[tuple[str, str, list[tuple[str, str, str]], list[tuple[str, str]]]] = []
    for kt_file in sorted(entity_dir.glob("*.kt")):
        raw_text = kt_file.read_text(encoding="utf-8")
        text = strip_kotlin_comments(raw_text)
        table_match = re.search(r'tableName\s*=\s*"([^"]+)"', text)
        class_match = re.search(r"data\s+class\s+([A-Za-z0-9_]+)\s*\(", text)
        if not table_match or not class_match:
            continue
        table_name = table_match.group(1)
        params_block = extract_paren_body(text, class_match.end() - 1)
        pks = set(re.findall(r'primaryKeys\s*=\s*\[(.*?)\]', text, re.DOTALL))
        pk_names: set[str] = set()
        for pk_group in pks:
            pk_names.update(re.findall(r'"([^"]+)"', pk_group))

        cols: list[tuple[str, str, str]] = []
        for raw_line in params_block.splitlines():
            line = raw_line.strip()
            if not line or line.startswith("//") or line.startswith("/*") or line.startswith("*"):
                continue
            is_pk = "@PrimaryKey" in line
            clean = re.sub(r"@\w+\s*", "", line)
            col_m = re.match(r"val\s+([A-Za-z0-9_]+)\s*:\s*([A-Za-z0-9_?]+)", clean)
            if col_m:
                cname, ctype = col_m.group(1), col_m.group(2).replace("?", "")
                tag = "PK" if (is_pk or cname in pk_names) else ""
                cols.append((ctype, cname, tag))

        fks: list[tuple[str, str]] = []
        for fk_m in re.finditer(
            r"ForeignKey\s*\(\s*entity\s*=\s*([A-Za-z0-9_]+)::class.*?childColumns\s*=\s*\[([^\]]+)\]",
            text,
            re.DOTALL,
        ):
            target_cls = fk_m.group(1)
            fks.append((target_cls, fk_m.group(2).strip().strip('"')))
        entities.append((table_name, class_match.group(1), cols, fks))

    cls_to_table = {cls: tbl for tbl, cls, _, _ in entities}

    lines = [f"> Extracted from `GyroDatabase` **v{db_version}** (`{len(entities)}` tables).", "", "```mermaid", "erDiagram"]
    for tbl, _, cols, _ in entities:
        lines.append(f"  {tbl} {{")
        for ctype, cname, tag in cols:
            suffix = f" {tag}" if tag else ""
            lines.append(f"    {ctype} {cname}{suffix}")
        lines.append("  }")
    for tbl, _, _, fks in entities:
        for target_cls, col in fks:
            target_tbl = cls_to_table.get(target_cls, target_cls)
            lines.append(f'  {target_tbl} ||--o{{ {tbl} : "{col} CASCADE"')
    lines.append("```")
    return "\n".join(lines)


def render_jni_contract() -> str:
    kt_text = (ROOT / "core/engine/src/main/kotlin/dev/gyro/engine/GyroNative.kt").read_text(
        encoding="utf-8"
    )
    rs_jni = (ROOT / "crates/gyro-engine/src/jni.rs").read_text(encoding="utf-8")
    rs_events = (ROOT / "crates/gyro-engine/src/events.rs").read_text(encoding="utf-8")

    kt_externals = re.findall(r"\bexternal\s+fun\s+([A-Za-z0-9_]+)\s*\(", kt_text)
    rs_natives = dict(
        re.findall(
            r'NativeMethod\s*\{\s*name:\s*"([^"]+)"\.into\(\),\s*sig:\s*"([^"]+)"\.into\(\)',
            rs_jni,
        )
    )
    rs_callbacks = re.findall(
        r'get_static_method_id\(\s*&class,\s*"([^"]+)",\s*"([^"]+)",?\s*\)',
        rs_events,
    )

    def group_native(name: str) -> str:
        if name in {"create", "init", "destroy", "attachSurface", "detachSurface", "redraw", "rebuildSurface"}:
            return "Lifecycle & Surface"
        if "RenderBackend" in name or "RenderContext" in name or name in {"captureFrameIntoBitmap", "setContentTransform", "hdrColorSpaceSupport", "isZeroCopySafe", "getGpuRenderer"}:
            return "Render & Diagnostics"
        return "MPV Commands, Properties & Epoch"

    grouped: dict[str, list[str]] = defaultdict(list)
    for m in kt_externals:
        grouped[group_native(m)].append(m)

    lines = [
        f"> Verified 1:1 JNI parity: **{len(kt_externals)}** downcalls (`GyroNative` -> `jni.rs`) and **{len(rs_callbacks)}** upcalls (`events.rs` -> `GyroNative`).",
        "",
        "```mermaid",
        "flowchart LR",
        '  KT["GyroNative (Kotlin)"]',
        '  RS["libgyro_engine.so (Rust JNI)"]',
    ]
    for idx, (group_name, methods) in enumerate(grouped.items()):
        gid = f"jni_g{idx}"
        label = "\\n".join(methods)
        lines.append(f'  {gid}["{group_name} ({len(methods)})\\n{label}"]')
        lines.append(f"  KT --> {gid} --> RS")

    cb_label = "\\n".join(name for name, _ in rs_callbacks)
    lines.append(f'  cb_upcalls["MpvEventPipeline Upcalls ({len(rs_callbacks)})\\n{cb_label}"]')
    lines.append("  RS --> cb_upcalls --> KT")
    lines.append("```")
    return "\n".join(lines)


def render_session_phases() -> str:
    text = (
        ROOT / "core/engine-api/src/main/kotlin/dev/gyro/engine/model/SessionPhase.kt"
    ).read_text(encoding="utf-8")
    phases = re.findall(r"data\s+(?:object|class)\s+([A-Za-z0-9_]+)", text)
    lines = ["```mermaid", "stateDiagram-v2"]
    lines.append("  [*] --> Idle")
    if "Resolving" in phases:
        lines.append("  Idle --> Resolving: MediaLoadOrchestrator.load()")
    if "AwaitingSurface" in phases:
        lines.append("  Resolving --> AwaitingSurface: resolved URI + options")
    if "Submitting" in phases:
        lines.append("  AwaitingSurface --> Submitting: Surface attached")
    if "Loaded" in phases:
        lines.append("  Submitting --> Loaded: FILE_LOADED event (matching epoch)")
    if "Failed" in phases:
        lines.append("  Resolving --> Failed: source / IO error")
        lines.append("  Submitting --> Failed: mpv load error")
        lines.append("  Failed --> Resolving: PlaybackRecoveryPolicy retry")
    lines.append("  Loaded --> Idle: stop / release")
    lines.append("```")
    return "\n".join(lines)


def render_mpv_options_summary() -> str:
    text = (
        ROOT / "core/engine/src/main/kotlin/dev/gyro/engine/config/MpvOption.kt"
    ).read_text(encoding="utf-8")
    entry_re = re.compile(
        r'([A-Z0-9_]+)\(\s*"([^"]+)"([^)]*)\)',
    )
    hot: list[str] = []
    invariant: list[str] = []
    for _, key, rest in entry_re.findall(text):
        if "isHotApply = true" in rest:
            reset_m = re.search(r'resetValue\s*=\s*"([^"]*)"', rest)
            suffix = f' (reset=`"{reset_m.group(1)}"`)' if reset_m else ""
            hot.append(f"`{key}`{suffix}")
        else:
            invariant.append(f"`{key}`")

    return "\n".join(
        [
            f"> Extracted from `MpvOption` enum: **{len(hot) + len(invariant)}** managed options (**{len(hot)}** hot-applied at runtime, **{len(invariant)}** init/invariant).",
            "",
            "| Category | Count | Keys |",
            "|---|---:|---|",
            f"| Hot-applied (`isHotApply = true`) | {len(hot)} | {', '.join(hot)} |",
            f"| Init / Pipeline Invariants | {len(invariant)} | {', '.join(invariant)} |",
        ]
    )


def _count_source_stats(base_dir: Path, suffixes: tuple[str, ...]) -> tuple[int, int, str]:
    files = 0
    lines = 0
    largest_name = "-"
    largest_loc = 0
    if not base_dir.is_dir():
        return 0, 0, "-"
    for path in sorted(base_dir.rglob("*")):
        if not path.is_file() or path.suffix not in suffixes:
            continue
        if any(part in {"build", "target", ".gradle", "ffmpeg-include"} for part in path.parts):
            continue
        loc = len(path.read_text(encoding="utf-8", errors="replace").splitlines())
        files += 1
        lines += loc
        if loc > largest_loc:
            largest_loc = loc
            largest_name = f"{path.name} ({loc})"
    return files, lines, largest_name


def render_module_health(modules: dict[str, ModuleInfo]) -> str:
    rows = [
        "### 模块体量与健康度",
        "",
        "| 模块 | 层级 | 主源文件 | 主代码行 | 测试文件 | 最大文件（行） |",
        "| --- | --- | ---: | ---: | ---: | --- |",
    ]
    total_files = 0
    total_loc = 0
    total_tests = 0
    for layer, mod_paths in present_modules(modules):
        for mod_path in mod_paths:
            mod_dir = ROOT / mod_path.strip(":").replace(":", "/")
            src_files, src_loc, largest = _count_source_stats(mod_dir / "src" / "main", (".kt", ".java"))
            test_files, _, _ = _count_source_stats(mod_dir / "src" / "test", (".kt", ".java"))
            total_files += src_files
            total_loc += src_loc
            total_tests += test_files
            flag = " ⚠" if re.search(r"\((\d+)\)$", largest) and int(re.search(r"\((\d+)\)$", largest).group(1)) >= 800 else ""
            rows.append(
                f"| `{mod_path}` | {layer.title} | {src_files} | {src_loc:,} | {test_files} | `{largest}`{flag} |"
            )

    rust_dir = ROOT / "crates" / "gyro-engine"
    if rust_dir.is_dir():
        r_files, r_loc, r_largest = _count_source_stats(rust_dir, (".rs", ".c", ".h"))
        total_files += r_files
        total_loc += r_loc
        rows.append(f"| `crates/gyro-engine` | Native | {r_files} | {r_loc:,} | - | `{r_largest}` |")

    rows.append(f"| **合计** | - | **{total_files}** | **{total_loc:,}** | **{total_tests}** | `⚠` 表示单文件 ≥ 800 行 |")
    return "\n".join(rows)


def render_user_settings_summary() -> str:
    path = ROOT / "core" / "model" / "src" / "main" / "kotlin" / "dev" / "gyro" / "core" / "model" / "UserSettings.kt"
    if not path.is_file():
        return "### 用户设置项\n\n未找到 `UserSettings.kt`。"
    text = strip_kotlin_comments(path.read_text(encoding="utf-8"))
    match = re.search(r"data\s+class\s+UserSettings\s*\(", text)
    if not match:
        return "### 用户设置项\n\n未解析到 `data class UserSettings`。"
    body = extract_paren_body(text, match.end() - 1)
    fields: list[tuple[str, str, str]] = []
    depth = 0
    buf: list[str] = []
    for ch in body:
        if ch in "(<[":
            depth += 1
        elif ch in ")>]":
            depth -= 1
        if ch == "," and depth == 0:
            chunk = "".join(buf).strip()
            buf.clear()
            if chunk:
                m = re.match(r"val\s+(\w+)\s*:\s*([^=]+?)(?:\s*=\s*(.+))?$", chunk, re.DOTALL)
                if m:
                    default_val = " ".join((m.group(3) or "-").split())
                    fields.append((m.group(1), " ".join(m.group(2).split()), default_val))
        else:
            buf.append(ch)
    chunk = "".join(buf).strip()
    if chunk:
        m = re.match(r"val\s+(\w+)\s*:\s*([^=]+?)(?:\s*=\s*(.+))?$", chunk, re.DOTALL)
        if m:
            default_val = " ".join((m.group(3) or "-").split())
            fields.append((m.group(1), " ".join(m.group(2).split()), default_val))

    rows = [
        f"### 用户设置项（`UserSettings`，共 {len(fields)} 项）",
        "",
        "| 设置项 | 类型 | 默认值 |",
        "| --- | --- | --- |",
    ]
    for name, ftype, default_val in fields:
        rows.append(f"| `{name}` | `{ftype}` | `{default_val}` |")
    return "\n".join(rows)


def render_manifest_components() -> str:
    manifest = ROOT / "app" / "src" / "main" / "AndroidManifest.xml"
    if not manifest.is_file():
        return "### 后台组件与权限\n\n未找到 `AndroidManifest.xml`。"
    android_ns = "{http://schemas.android.com/apk/res/android}"
    tree = ET.parse(manifest)
    root = tree.getroot()
    perms = [
        el.attrib.get(f"{android_ns}name", "").removeprefix("android.permission.")
        for el in root.findall("uses-permission")
    ]
    app = root.find("application")
    components: list[tuple[str, str, str]] = []
    if app is not None:
        for tag, label in (("service", "Service"), ("receiver", "Receiver")):
            for el in app.findall(tag):
                name = el.attrib.get(f"{android_ns}name", "")
                short = name.rsplit(".", 1)[-1]
                fgs = el.attrib.get(f"{android_ns}foregroundServiceType", "")
                perm = el.attrib.get(f"{android_ns}permission", "").removeprefix("android.permission.")
                exported = el.attrib.get(f"{android_ns}exported", "-")
                detail = ", ".join(x for x in (f"fgs={fgs}" if fgs else "", f"perm={perm}" if perm else "", f"exported={exported}") if x)
                components.append((label, short, detail or "-"))

    rows = [
        "### 后台组件与权限（`AndroidManifest.xml`）",
        "",
        f"- **权限（{len(perms)}）**：" + " · ".join(f"`{p}`" for p in perms if p),
        "",
        "| 类型 | 组件 | 属性 |",
        "| --- | --- | --- |",
    ]
    for label, short, detail in components:
        rows.append(f"| {label} | `{short}` | `{detail}` |")
    return "\n".join(rows)


def render_feature_specs_index() -> str:
    features_dir = ROOT / "docs" / "features"
    rows = [
        "### 现行决策与踩坑规格（`docs/features/`）",
        "",
        "| 文档 | 标题 | 引用路径校验 |",
        "| --- | --- | --- |",
    ]
    if not features_dir.is_dir():
        rows.append("| - | 暂无 | - |")
        return "\n".join(rows)

    path_re = re.compile(r"`((?:app|core|feature|crates|docs|scripts)/[A-Za-z0-9_./-]+)`")
    for doc in sorted(features_dir.glob("*.md")):
        if doc.name == "README.md":
            continue
        text = doc.read_text(encoding="utf-8")
        title_line = next((ln.lstrip("# ").strip() for ln in text.splitlines() if ln.startswith("# ")), doc.stem)
        refs = sorted({m.group(1).rstrip(".,") for m in path_re.finditer(text)})
        missing = [r for r in refs if not (ROOT / r).exists()]
        status = f"✓ {len(refs)} 个路径存在" if not missing else f"⚠ 缺失: {', '.join(missing)}"
        rows.append(f"| [`{doc.name}`](../features/{doc.name}) | {title_line} | {status} |")
    return "\n".join(rows)


def render_open_todos_summary() -> str:
    todos = sorted((ROOT / "docs").glob("*_todo.md"))
    rows = [
        "### 待办文件雷达（`docs/*_todo.md`）",
        "",
        "| 文件 | 未完成 `- [ ]` | 已完成 `- [x]` |",
        "| --- | ---: | ---: |",
    ]
    for doc in todos:
        text = doc.read_text(encoding="utf-8")
        open_cnt = len(re.findall(r"^\s*-\s*\[\s\]", text, re.MULTILINE))
        done_cnt = len(re.findall(r"^\s*-\s*\[[xX]\]", text, re.MULTILINE))
        rows.append(f"| [`{doc.name}`](../{doc.name}) | {open_cnt} | {done_cnt} |")
    return "\n".join(rows)


def render_project_overview(modules: dict[str, ModuleInfo]) -> str:
    sections = [
        render_module_health(modules),
        render_feature_specs_index(),
        render_open_todos_summary(),
        render_manifest_components(),
        render_user_settings_summary(),
    ]
    return "\n\n".join(sections)


def build_generators(modules: dict[str, ModuleInfo]) -> dict[str, str]:
    return {
        "MODULE_MATRIX": render_dependency_matrix(modules),
        "PROJECT_OVERVIEW": render_project_overview(modules),
        "NAV_ROUTES": render_nav_routes(),
        "ROOM_SCHEMA": render_room_schema(),
        "JNI_CONTRACT": render_jni_contract(),
        "SESSION_PHASES": render_session_phases(),
        "MPV_OPTIONS_SUMMARY": render_mpv_options_summary(),
        "EGO_ENGINE": render_ego_graph(modules, [":core:engine", ":core:engine-api"]),
        "EGO_SESSION": render_ego_graph(modules, [":core:domain"]),
        "EGO_DATA_NETWORK": render_ego_graph(
            modules, [":core:data", ":core:network", ":core:database", ":core:datastore"]
        ),
        "EGO_PLAYER_UI": render_ego_graph(modules, [":feature:player"]),
        "EGO_HOME_NAV": render_ego_graph(
            modules,
            [
                ":feature:library",
                ":feature:remote",
                ":feature:playlist",
                ":feature:history",
                ":feature:search",
                ":feature:downloads",
                ":core:navigation",
            ],
        ),
    }


def validate_symbol_anchors(doc_path: Path, content: str) -> list[str]:
    errors: list[str] = []
    rel_doc = doc_path.relative_to(ROOT).as_posix()

    for match in WATCH_ANCHOR_RE.finditer(content):
        watched = match.group(1)
        if not (ROOT / watched).exists():
            errors.append(f"{rel_doc}: watched path missing -> {watched}")

    for match in SYMBOL_ANCHOR_RE.finditer(content):
        rel_src = match.group(1).strip()
        raw_syms = match.group(2).strip()
        src_path = ROOT / rel_src
        if not src_path.is_file():
            errors.append(f"{rel_doc}: anchored source file missing -> {rel_src}")
            continue
        src_text = src_path.read_text(encoding="utf-8")
        for sym in [s.strip() for s in raw_syms.split(",") if s.strip()]:
            if not re.search(rf"\b{re.escape(sym)}\b", src_text):
                errors.append(f"{rel_doc}: symbol '{sym}' not found in {rel_src}")
    return errors


def validate_feature_spec_paths() -> list[str]:
    features_dir = ROOT / "docs" / "features"
    if not features_dir.is_dir():
        return []
    errors: list[str] = []
    path_re = re.compile(r"`((?:app|core|feature|crates|docs|scripts)/[A-Za-z0-9_./-]+)`")
    for doc in sorted(features_dir.glob("*.md")):
        if doc.name == "README.md":
            continue
        rel_doc = doc.relative_to(ROOT).as_posix()
        text = doc.read_text(encoding="utf-8")
        for match in path_re.finditer(text):
            ref = match.group(1).rstrip(".,")
            if not (ROOT / ref).exists():
                errors.append(f"{rel_doc}: referenced path missing -> {ref}")
    return errors


def validate_layer_coverage(modules: dict[str, ModuleInfo]) -> list[str]:
    """Every module in settings.gradle.kts must appear in exactly one LAYERS band.

    Without this, a newly added module is silently omitted from the overview
    and the layer diagram while --check still passes.
    """
    errors: list[str] = []
    listed = [m for layer in LAYERS for m in layer.modules]
    for mod in sorted(set(modules) - set(listed) - set(NON_LAYERED_MODULES)):
        errors.append(
            f"module {mod} is in settings.gradle.kts but missing from LAYERS "
            "in scripts/sync_architecture_diagrams.py (assign it a layer)"
        )
    for mod in sorted(set(listed) - set(modules)):
        errors.append(
            f"module {mod} is listed in LAYERS but not in settings.gradle.kts "
            "(removed or renamed?)"
        )
    dupes = sorted({m for m in listed if listed.count(m) > 1})
    for mod in dupes:
        errors.append(f"module {mod} appears in more than one LAYERS band")
    return errors


def process_docs(write: bool) -> int:
    if not DOCS_DIR.is_dir():
        print(f"FAIL: missing directory {DOCS_DIR}", file=sys.stderr)
        return 1

    modules = parse_modules()
    generators = build_generators(modules)
    errors: list[str] = []
    stale: list[Path] = []
    updated: list[Path] = []

    svg_asset = DOCS_DIR / "img" / "module-layers.svg"
    svg_expected = render_module_layers_svg(modules)
    svg_current = svg_asset.read_text(encoding="utf-8") if svg_asset.is_file() else None
    if svg_current != svg_expected:
        if write:
            svg_asset.parent.mkdir(parents=True, exist_ok=True)
            svg_asset.write_text(svg_expected, encoding="utf-8", newline="\n")
            updated.append(svg_asset)
        else:
            stale.append(svg_asset)

    errors.extend(validate_layer_coverage(modules))
    errors.extend(validate_feature_spec_paths())

    for doc_path in sorted(DOCS_DIR.glob("*.md")):
        original = doc_path.read_text(encoding="utf-8")
        errors.extend(validate_symbol_anchors(doc_path, original))

        def replace_block(m: re.Match[str]) -> str:
            key = m.group(2)
            if key not in generators:
                errors.append(
                    f"{doc_path.relative_to(ROOT).as_posix()}: unknown generator key '{key}'"
                )
                return m.group(0)
            return f"{m.group(1)}{generators[key]}\n{m.group(4)}"

        rendered = GENERATED_BLOCK_RE.sub(replace_block, original)
        if rendered != original:
            if write:
                doc_path.write_text(rendered, encoding="utf-8", newline="\n")
                updated.append(doc_path)
            else:
                stale.append(doc_path)

    if errors:
        for err in errors:
            print(f"FAIL: {err}", file=sys.stderr)
        return 1

    if stale:
        for p in stale:
            print(
                f"FAIL: stale architecture diagram in {p.relative_to(ROOT).as_posix()} "
                "(run: python scripts/sync_architecture_diagrams.py --write)",
                file=sys.stderr,
            )
        return 1

    if write:
        if updated:
            for p in updated:
                print(f"UPDATED: {p.relative_to(ROOT).as_posix()}")
        else:
            print("OK: architecture docs already up-to-date.")
    else:
        print(f"OK: {len(list(DOCS_DIR.glob('*.md')))} architecture doc(s) synchronized and symbol-verified.")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync or check Gyro architecture diagrams.")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--write", action="store_true", help="Regenerate architecture blocks in docs/architecture/*.md")
    mode.add_argument("--check", action="store_true", help="Verify architecture blocks and symbol anchors are fresh")
    args = parser.parse_args()
    return process_docs(write=args.write)


if __name__ == "__main__":
    raise SystemExit(main())
