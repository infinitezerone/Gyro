#!/usr/bin/env python3
"""
Generate a zero-dependency interactive HTML "God-mode overlay" for Gyro.

Modeled after Oxygen Not Included / Factorio overlays:
  1. Health Alerts first (red/yellow/green signals, no vanity KPI walls)
  2. Interactive Explorer ("Follow the wire" across features, files, interfaces/impls, DB, settings, specs)
  3. Dependency Wiring Board with transitive blast radius, smell rules & cross-boundary import details
  4. Temperature Scatter Plot (LOC x jj churn) & module test gap overlay
  5. On-demand Lookup Drawer (specs, todos, Room tables, permissions, routes, settings)

Also supports AI/CI-friendly output modes from the exact same payload:
  python scripts/export_overview_html.py --summary
  python scripts/export_overview_html.py --json
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import sync_architecture_diagrams as sad  # noqa: E402

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = sad.ROOT
DEFAULT_OUT = ROOT / "build" / "reports" / "gyro-overview.html"
DEFAULT_JSON = ROOT / "build" / "reports" / "gyro-overview.json"
EXCLUDE_DIRS = {"build", "target", ".gradle", "ffmpeg-include"}
CODE_SUFFIXES = (".kt", ".java", ".rs", ".c", ".h")
INFRA_MODULES = {":core:database", ":core:datastore", ":core:network", ":core:engine"}
FOUNDATION_EXEMPT_HUBS = {
    ":core:model",
    ":core:common",
    ":core:designsystem",
    ":core:navigation",
    ":core:testing",
}
SENSITIVE_API_TARGETS = INFRA_MODULES | {":core:data", ":core:domain", ":core:ui"}

PKG_RE = re.compile(r"^\s*package\s+([A-Za-z0-9_.]+)", re.M)
TOP_DECL_RE = re.compile(
    r"^(?:(?:public|internal|private|abstract|open|sealed|data|value|enum|annotation|expect|actual|inline|suspend)\s+)*"
    r"(?:class|interface|object|fun|typealias)\s+(?:<[^>]+>\s*)?(?:\w+\.)?([A-Za-z_][A-Za-z0-9_]*)",
    re.M,
)
TYPE_DECL_RE = re.compile(
    r"^(?:(?:public|internal|private|abstract|open|sealed|data|value|enum|annotation)\s+)*"
    r"(class|interface|object)\s+([A-Z][A-Za-z0-9_]*)\b([^\{=]*)",
    re.M,
)
IMPORT_RE = re.compile(r"^\s*import\s+(dev\.gyro\.[A-Za-z0-9_.*]+)", re.M)
IDENT_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]{2,})\b")
MODULE_PKG_MAP = {
    ":app": "dev.gyro.player",
    ":core:engine": "dev.gyro.engine",
    ":core:engine-api": "dev.gyro.engine.api",
}


def _module_for_path(rel_path: str) -> str:
    parts = rel_path.split("/")
    if parts[0] == "app":
        return ":app"
    if parts[0] in ("core", "feature") and len(parts) >= 2:
        return f":{parts[0]}:{parts[1]}"
    if parts[0] == "crates" and len(parts) >= 2:
        return f"crates/{parts[1]}"
    return "other"


def _module_pkg_prefix(mod_path: str) -> str:
    if mod_path in MODULE_PKG_MAP:
        return MODULE_PKG_MAP[mod_path]
    if mod_path.startswith(":"):
        return "dev.gyro." + mod_path.strip(":").replace(":", ".").replace("-", ".")
    return ""


def _normalize_jj_path(raw: str) -> str:
    p = raw.strip().replace("\\", "/")
    if "{" in p and "=>" in p and "}" in p:
        p = re.sub(r"\{[^{}]*?=>\s*([^{}]*?)\}", r"\1", p)
    elif " => " in p:
        p = p.split(" => ", 1)[1].strip()
    return re.sub(r"/{2,}", "/", p)


def collect_jj_churn(commits: int = 120) -> tuple[dict[str, int], int, bool]:
    """Count how many recent jj commits touched each file path."""
    try:
        res = subprocess.run(
            [
                "jj",
                "--no-pager",
                "log",
                "-r",
                "::@",
                "-n",
                str(commits),
                "--no-graph",
                "-T",
                'self.change_id().short() ++ "\\n"',
                "--summary",
            ],
            cwd=ROOT,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=20,
        )
    except (OSError, subprocess.SubprocessError):
        return collect_git_churn(commits)
    if res.returncode != 0:
        return collect_git_churn(commits)

    counter: Counter[str] = Counter()
    seen_commits = 0
    for ln in res.stdout.splitlines():
        if len(ln) > 2 and ln[0] in "AMDR" and ln[1] == " ":
            counter[_normalize_jj_path(ln[2:])] += 1
        elif ln.strip() and " " not in ln.strip():
            seen_commits += 1
    return dict(counter), seen_commits, True


def collect_git_churn(commits: int = 120) -> tuple[dict[str, int], int, bool]:
    """Fallback when jj is unavailable: count files touched by recent git commits."""
    try:
        res = subprocess.run(
            ["git", "log", f"-n{commits}", "--name-only", "--pretty=format:%H"],
            cwd=ROOT, capture_output=True, text=True,
            encoding="utf-8", errors="replace", timeout=20,
        )
    except (OSError, subprocess.SubprocessError):
        return {}, 0, False
    if res.returncode != 0:
        return {}, 0, False
    counter: Counter[str] = Counter()
    seen = 0
    for ln in res.stdout.splitlines():
        ln = ln.strip()
        if not ln:
            continue
        if re.fullmatch(r"[0-9a-f]{40}", ln):
            seen += 1
        else:
            counter[_normalize_jj_path(ln)] += 1
    return dict(counter), seen, seen > 0


def _infer_file_kind(rel: str, name: str) -> str:
    stem = Path(name).stem
    if "/entity/" in rel or stem.endswith("Entity"):
        return "Entity"
    if "/dao/" in rel or stem.endswith("Dao"):
        return "DAO"
    if stem.endswith("Screen") or stem.endswith("Route"):
        return "Screen"
    if stem.endswith("ViewModel"):
        return "ViewModel"
    if stem.endswith("UseCase") or stem.endswith("UseCases"):
        return "UseCase"
    if stem.startswith("Default") and stem.endswith("Repository"):
        return "RepoImpl"
    if stem.endswith("Repository"):
        return "Repository"
    if stem.endswith("Service"):
        return "Service"
    if stem.endswith("Receiver") or stem.endswith("Worker"):
        return "Worker"
    if stem.endswith("Engine") or stem.endswith("Runner") or stem.endswith("Controller"):
        return "Engine"
    if stem.endswith("Module"):
        return "DI"
    if stem.endswith("Sheet") or stem.endswith("Dialog") or stem.endswith("Cards") or stem.endswith("Panel"):
        return "UI"
    if rel.endswith((".rs", ".c", ".h")):
        return "Native"
    return "File"


def _collect_test_map() -> dict[str, list[str]]:
    test_map: dict[str, list[str]] = defaultdict(list)
    for base in (ROOT / "app" / "src" / "test", ROOT / "core", ROOT / "feature"):
        if not base.is_dir():
            continue
        for p in base.rglob("*Test.kt"):
            if any(part in EXCLUDE_DIRS for part in p.parts):
                continue
            if "test" not in p.parts and "androidTest" not in p.parts:
                continue
            rel = p.relative_to(ROOT).as_posix()
            base_name = p.stem
            if base_name.endswith("Test"):
                test_map[base_name[:-4]].append(rel)
    return dict(test_map)


def build_symbol_graph(churn_map: dict[str, int]) -> tuple[dict, list[dict]]:
    """Build file-level dependency graph, interface->impl links, and code file list."""
    test_map = _collect_test_map()
    kt_files: list[Path] = []
    other_files: list[Path] = []
    for base in (
        ROOT / "app" / "src" / "main",
        ROOT / "core",
        ROOT / "feature",
        ROOT / "crates" / "gyro-engine",
    ):
        if not base.is_dir():
            continue
        for p in base.rglob("*"):
            if not p.is_file() or p.suffix not in CODE_SUFFIXES:
                continue
            if any(part in EXCLUDE_DIRS or part in ("test", "androidTest") for part in p.parts):
                continue
            if p.suffix == ".kt":
                kt_files.append(p)
            else:
                other_files.append(p)

    # Pass 1: parse packages, top-level declarations, imports, and supertypes
    sym_to_files: dict[str, list[str]] = defaultdict(list)
    pkg_to_syms: dict[str, dict[str, str]] = defaultdict(dict)
    raw_meta: dict[str, dict] = {}
    simple_to_fqns: dict[str, list[str]] = defaultdict(list)
    interface_names: set[str] = set()
    code_files: list[dict] = []

    for p in sorted(kt_files):
        rel = p.relative_to(ROOT).as_posix()
        raw_text = p.read_text(encoding="utf-8", errors="replace")
        loc = len(raw_text.splitlines())
        churn = churn_map.get(rel, 0)
        mod = _module_for_path(rel)
        stripped = sad.strip_kotlin_comments(raw_text)
        pm = PKG_RE.search(stripped)
        pkg = pm.group(1) if pm else ""

        top_syms: list[str] = []
        for dm in TOP_DECL_RE.finditer(stripped):
            sym = dm.group(1)
            top_syms.append(sym)
            if pkg:
                fqn = f"{pkg}.{sym}"
                if rel not in sym_to_files[fqn]:
                    sym_to_files[fqn].append(rel)
                if len(sym) >= 3 and sym[0].isupper():
                    pkg_to_syms[pkg][sym] = rel
                    if fqn not in simple_to_fqns[sym]:
                        simple_to_fqns[sym].append(fqn)

        supers: list[str] = []
        for tm in TYPE_DECL_RE.finditer(stripped):
            tkind, tname = tm.group(1), tm.group(2)
            if tkind == "interface":
                interface_names.add(tname)
            # Walk forward from end of type name, skipping balanced (...) primary constructor params
            pos = tm.end(2)
            depth = 0
            header_after = []
            while pos < len(stripped):
                ch = stripped[pos]
                if ch == "(":
                    depth += 1
                elif ch == ")":
                    depth = max(0, depth - 1)
                elif depth == 0 and ch in ("{", "\n"):
                    # Keep scanning across newline only if it's just before ':' or ')' or comma continuation
                    if ch == "{":
                        break
                    tail = stripped[pos:].lstrip()
                    if not tail.startswith((":", ",")):
                        break
                elif depth == 0:
                    header_after.append(ch)
                pos += 1
            after_str = "".join(header_after)
            if ":" in after_str:
                after = after_str.split(":", 1)[1]
                for s_match in re.finditer(r"\b([A-Z][A-Za-z0-9_]+)\b", after):
                    cand = s_match.group(1)
                    if cand not in ("String", "Any", "Unit", "Throwable", "Exception", "CoroutineScope", "ViewModel"):
                        supers.append(cand)

        imps = sorted(
            (
                {m.group(1) for m in IMPORT_RE.finditer(stripped) if not m.group(1).endswith(".*")}
                | {
                    m.group(1)
                    for m in re.finditer(r"(?<!package )\b(dev\.gyro\.[a-zA-Z0-9_.]+\.[A-Z][A-Za-z0-9_]*)", stripped)
                }
            )
            - {f"{pkg}.{s}" for s in top_syms if pkg}
        )
        raw_meta[rel] = {
            "name": p.name,
            "stem": p.stem,
            "mod": mod,
            "pkg": pkg,
            "loc": loc,
            "churn": churn,
            "abs": p.as_posix(),
            "kind": _infer_file_kind(rel, p.name),
            "topSyms": sorted(set(top_syms)),
            "imports": imps,
            "supers": sorted(set(supers)),
            "text": stripped,
        }
        if loc >= 150 or churn >= 2:
            code_files.append({
                "path": rel,
                "name": p.name,
                "mod": mod,
                "loc": loc,
                "churn": churn,
                "score": round(loc * (1 + churn * 0.25)),
                "abs": p.as_posix(),
            })

    for p in sorted(other_files):
        rel = p.relative_to(ROOT).as_posix()
        loc = len(p.read_text(encoding="utf-8", errors="replace").splitlines())
        churn = churn_map.get(rel, 0)
        if loc >= 150 or churn >= 2:
            code_files.append({
                "path": rel,
                "name": p.name,
                "mod": _module_for_path(rel),
                "loc": loc,
                "churn": churn,
                "score": round(loc * (1 + churn * 0.25)),
                "abs": p.as_posix(),
            })
    code_files.sort(key=lambda x: (x["score"], x["loc"]), reverse=True)

    # Pass 2: resolve file -> file edges (explicit imports + same-package type refs)
    out_edges: dict[str, set[str]] = defaultdict(set)
    in_edges: dict[str, set[str]] = defaultdict(set)
    impl_of: dict[str, list[str]] = defaultdict(list)  # iface_file -> [impl_file]
    iface_of: dict[str, list[str]] = defaultdict(list)  # impl_file -> [iface_file]

    for rel, meta in raw_meta.items():
        # Explicit imports
        for imp in meta["imports"]:
            for tgt in sym_to_files.get(imp, []):
                if tgt != rel:
                    out_edges[rel].add(tgt)
                    in_edges[tgt].add(rel)

        # Same-package refs (catches DownloadsScreen -> DownloadsViewModel / DownloadsGrouping)
        same_pkg = pkg_to_syms.get(meta["pkg"], {})
        if len(same_pkg) > 1:
            idents = set(IDENT_RE.findall(meta["text"]))
            for sym in idents:
                tgt = same_pkg.get(sym)
                if tgt and tgt != rel:
                    out_edges[rel].add(tgt)
                    in_edges[tgt].add(rel)

        # Interface -> Implementation link
        imp_by_simple = {imp.rsplit(".", 1)[-1]: imp for imp in meta["imports"]}
        for sup in meta["supers"]:
            if sup not in interface_names and not sup.endswith(("Repository", "Store", "Manager", "Provider", "Engine", "Controller", "Fetcher", "Loader", "Client", "Dao")):
                continue
            cand_files: list[str] = []
            if sup in imp_by_simple:
                cand_files.extend(sym_to_files.get(imp_by_simple[sup], []))
            elif sup in same_pkg:
                cand_files.append(same_pkg[sup])
            else:
                for fqn in simple_to_fqns.get(sup, []):
                    cand_files.extend(sym_to_files.get(fqn, []))
            for tgt in sorted(set(cand_files)):
                if tgt != rel and raw_meta.get(tgt, {}).get("kind") in ("Repository", "DAO", "File", "Engine"):
                    # Guard against huge generic interfaces polluting
                    if sup in ("Screen", "StorageBucketProvider"):
                        continue
                    if rel not in impl_of[tgt]:
                        impl_of[tgt].append(rel)
                    if tgt not in iface_of[rel]:
                        iface_of[rel].append(tgt)

    # Compact node dictionary for HTML payload (only keep essential fields to stay tiny)
    vm_class_re = re.compile(r"\bclass\s+\w*ViewModel\b")
    action_re = re.compile(r"^\s{4}(?!private|internal|protected|override)(?:suspend\s+)?fun\s+([a-zA-Z_]\w*)\s*\(", re.M)
    nodes: dict[str, dict] = {}
    for rel, meta in raw_meta.items():
        outs = sorted(out_edges.get(rel, set()))
        ins = sorted(in_edges.get(rel, set()))
        impls = sorted(impl_of.get(rel, []))
        ifaces = sorted(iface_of.get(rel, []))
        actions: list[str] = []
        if meta["kind"] == "ViewModel":
            cm = vm_class_re.search(meta["text"])
            if cm:
                vm_slice = meta["text"][cm.start():]
                seen_act: set[str] = set()
                for am in action_re.finditer(vm_slice):
                    fn = am.group(1)
                    if fn not in ("onCleared",) and not fn.startswith("get") and fn not in seen_act:
                        seen_act.add(fn)
                        actions.append(fn)
                        if len(actions) >= 24:
                            break
        node_obj = {
            "n": meta["name"],
            "m": meta["mod"],
            "k": meta["kind"],
            "l": meta["loc"],
            "c": meta["churn"],
            "a": meta["abs"],
            "s": meta["topSyms"][:6],
            "out": outs,
            "in": ins,
            "impl": impls,
            "iface": ifaces,
            "t": test_map.get(meta["stem"], []),
        }
        if actions:
            node_obj["act"] = actions
        nodes[rel] = node_obj

    # Build cross-module import details for dependency edge inspection
    edge_imports: dict[str, dict[str, list[str]]] = defaultdict(lambda: defaultdict(list))
    for rel, meta in raw_meta.items():
        src_mod = meta["mod"]
        for imp in meta["imports"]:
            for tgt in sym_to_files.get(imp, []):
                tgt_mod = raw_meta[tgt]["mod"]
                if tgt_mod != src_mod:
                    edge_key = f"{src_mod}->{tgt_mod}"
                    if rel not in edge_imports[edge_key][imp]:
                        edge_imports[edge_key][imp].append(rel)

    return {
        "nodes": nodes,
        "edgeImports": {
            ek: [
                {"sym": sym, "files": sorted(flist)}
                for sym, flist in sorted(sym_map.items())
            ]
            for ek, sym_map in edge_imports.items()
        },
        "rawTextByFile": {rel: meta["text"] for rel, meta in raw_meta.items()},
    }, code_files


def _column_for_module(mod_path: str, layer_key: str) -> str:
    if mod_path == ":app":
        return "app"
    if mod_path.startswith(":feature:"):
        return "feature"
    if mod_path in (":core:ui", ":core:domain", ":core:playback", ":core:aisubtitle"):
        return "mid"
    if mod_path == ":core:data":
        return "data"
    if mod_path in INFRA_MODULES or mod_path == ":core:engine-api" or layer_key == "native":
        return "infra"
    if layer_key == "foundation" or mod_path in FOUNDATION_EXEMPT_HUBS:
        return "foundation"
    return "infra"


def collect_modules_and_audit(
    modules: dict[str, sad.ModuleInfo],
    edge_imports: dict[str, list[dict]],
) -> tuple[list[dict], list[dict], dict]:
    deps_map: dict[str, list[str]] = {}
    api_map: dict[str, list[str]] = {}
    impl_map: dict[str, list[str]] = {}
    for k, info in modules.items():
        api_map[k] = sorted(set(info.api_deps))
        impl_map[k] = sorted(set(info.impl_deps) - set(info.api_deps))
        deps_map[k] = sorted(set(info.api_deps) | set(info.impl_deps))

    rev_map: dict[str, list[str]] = {k: [] for k in modules}
    for k, ds in deps_map.items():
        for d in ds:
            if d in rev_map:
                rev_map[d].append(k)
    for k in rev_map:
        rev_map[k].sort()

    def transitive(start: str, graph: dict[str, list[str]]) -> tuple[list[str], dict[str, int]]:
        dist: dict[str, int] = {}
        queue: list[tuple[str, int]] = [(n, 1) for n in graph.get(start, []) if n != start]
        while queue:
            cur, depth = queue.pop(0)
            if cur in dist and dist[cur] <= depth:
                continue
            dist[cur] = depth
            for nxt in graph.get(cur, []):
                if nxt != start and (nxt not in dist or dist[nxt] > depth + 1):
                    queue.append((nxt, depth + 1))
        return sorted(dist.keys()), dist

    cycles: list[list[str]] = []
    color: dict[str, int] = {}
    stack: list[str] = []

    def dfs(u: str) -> None:
        color[u] = 1
        stack.append(u)
        for v in deps_map.get(u, []):
            if v not in modules:
                continue
            c = color.get(v, 0)
            if c == 1:
                idx = stack.index(v)
                cyc = stack[idx:] + [v]
                if cyc not in cycles:
                    cycles.append(cyc)
            elif c == 0:
                dfs(v)
        stack.pop()
        color[u] = 2

    for m in sorted(modules):
        if color.get(m, 0) == 0:
            dfs(m)

    findings: list[dict] = []
    flagged_edges: dict[str, list[dict]] = {}

    def flag_edge(src: str, dst: str, severity: str, rule: str, reason: str) -> None:
        key = f"{src}->{dst}"
        imports = edge_imports.get(key, [])
        flagged_edges.setdefault(key, []).append({
            "severity": severity,
            "rule": rule,
            "reason": reason,
        })
        findings.append({
            "severity": severity,
            "kind": "edge",
            "rule": rule,
            "from": src,
            "to": dst,
            "title": f"{src} → {dst}",
            "detail": reason,
            "imports": imports,
        })

    for src in sorted(modules):
        for dst in deps_map[src]:
            if src.startswith(":feature:") and dst.startswith(":feature:"):
                flag_edge(src, dst, "error", "feature_to_feature", "Feature 之间横向耦合，破坏独立演进")
            if src.startswith(":feature:") and dst in INFRA_MODULES:
                flag_edge(src, dst, "error", "feature_to_infra", "Feature 越级直连底层基础设施模块")
            if src.startswith(":core:") and dst.startswith(":feature:"):
                flag_edge(src, dst, "error", "core_to_feature", "Core 反向依赖 Feature，违反分层方向")
            if src == ":core:ui" and dst in (":core:data", ":core:domain"):
                flag_edge(src, dst, "warn", "ui_to_logic", "共享 UI 层耦合数据/业务层，变动会连带影响依赖它的 Feature")
            if src == ":core:domain" and dst in INFRA_MODULES:
                flag_edge(src, dst, "warn", "domain_to_infra", "Domain 直接依赖底层基础设施，建议确认是否应做依赖倒置（DIP）")
            if src == ":core:domain" and dst == ":core:data":
                flag_edge(src, dst, "info", "domain_to_data", "NiA 风格务实耦合（UseCase 组合 Repository），可接受但留意边界")
            if dst in api_map[src] and dst in SENSITIVE_API_TARGETS and src not in (":app", ":core:testing"):
                flag_edge(src, dst, "warn", "api_leak", f"通过 api(...) 对外暴露了 {dst}，上游会被迫传递依赖")

    for cyc in cycles:
        findings.append({
            "severity": "error",
            "kind": "cycle",
            "rule": "cycle",
            "from": cyc[0],
            "to": cyc[-1],
            "title": "循环依赖：" + " → ".join(cyc),
            "detail": "会拖慢增量编译并锁死重构边界",
            "imports": [],
        })

    rows: list[dict] = []
    for layer, mod_paths in sad.present_modules(modules):
        for mod_path in mod_paths:
            mod_dir = ROOT / mod_path.strip(":").replace(":", "/")
            src_files, src_loc, largest = sad._count_source_stats(mod_dir / "src" / "main", (".kt", ".java"))
            test_files, test_loc, _ = sad._count_source_stats(mod_dir / "src" / "test", (".kt", ".java"))
            up_all, up_dist = transitive(mod_path, rev_map)
            down_all, down_dist = transitive(mod_path, deps_map)
            m = re.search(r"\((\d+)\)$", largest)
            largest_loc = int(m.group(1)) if m else 0
            direct_in = len(rev_map[mod_path])
            is_hub = mod_path not in FOUNDATION_EXEMPT_HUBS and direct_in >= 8
            if is_hub:
                findings.append({
                    "severity": "warn",
                    "kind": "hub",
                    "rule": "hub_module",
                    "from": mod_path,
                    "to": "",
                    "title": f"高扇入枢纽：{mod_path}（被 {direct_in} 个模块直接依赖）",
                    "detail": f"改动直接波及 {direct_in} 个、传递波及 {len(up_all)} 个模块，是全局敏感节点",
                    "imports": [],
                })
            test_ratio = round(test_loc / src_loc * 100, 1) if src_loc > 0 else 0.0
            rows.append({
                "path": mod_path,
                "layer": layer.title,
                "layerKey": layer.key,
                "col": _column_for_module(mod_path, layer.key),
                "files": src_files,
                "loc": src_loc,
                "tests": test_files,
                "testLoc": test_loc,
                "testRatio": test_ratio,
                "largest": largest,
                "largestLoc": largest_loc,
                "apiDeps": api_map[mod_path],
                "implDeps": impl_map[mod_path],
                "deps": deps_map[mod_path],
                "revDeps": rev_map[mod_path],
                "transUp": up_all,
                "transUpDist": up_dist,
                "transDown": down_all,
                "transDownDist": down_dist,
                "isHub": is_hub,
            })

    # Declared-but-unused project dependencies (DAGP-style): explicit
    # project(...) deps in a module's own build file with zero cross-module
    # imports. Convention-plugin defaults are excluded (not explicit), and
    # :app is exempt (composition root wires modules via DI/manifest).
    for src in sorted(modules):
        if src == ":app":
            continue
        build_file = ROOT / src.strip(":").replace(":", "/") / "build.gradle.kts"
        if not build_file.is_file():
            continue
        declared = set(re.findall(
            r'\b(?:api|implementation)\(project\("(:[^"]+)"\)\)',
            build_file.read_text(encoding="utf-8"),
        ))
        src_root = ROOT / src.strip(":").replace(":", "/") / "src"
        src_text = ""
        if src_root.is_dir():
            src_text = "\n".join(
                kt.read_text(encoding="utf-8", errors="replace")
                for kt in src_root.rglob("*.kt")
                if not any(part in EXCLUDE_DIRS for part in kt.parts)
            )
        for dst in sorted(declared):
            # edge_imports misses extension-function imports (no type symbol),
            # so also accept any import under the target module's package prefix.
            prefix = sad.module_import_prefix(dst)
            used = bool(edge_imports.get(f"{src}->{dst}")) or (
                prefix is not None and f"import {prefix}." in src_text
            )
            if dst in modules and not used:
                findings.append({
                    "severity": "warn", "kind": "unused_dep", "rule": "unused_dependency",
                    "from": src, "to": dst,
                    "title": f"{src} 声明了 {dst} 但没有任何 import",
                    "detail": "可能是死依赖（拖慢构建/扩大编译类路径），也可能是反射/DI/资源引用；确认后删除或在此豁免",
                    "imports": [],
                })

    # Martin package metrics: Ca/Ce/Instability/Abstractness/Distance.
    # Abstractness counts interface/abstract declarations in main sources.
    for row in rows:
        mod_path = row["path"]
        ca, ce = len(rev_map[mod_path]), len(deps_map[mod_path])
        instability = ce / (ca + ce) if (ca + ce) else 0.0
        mod_dir = ROOT / mod_path.strip(":").replace(":", "/") / "src" / "main"
        total_types = abstract_types = 0
        if mod_dir.is_dir():
            for kt in mod_dir.rglob("*.kt"):
                if any(part in EXCLUDE_DIRS for part in kt.parts):
                    continue
                text = kt.read_text(encoding="utf-8", errors="replace")
                total_types += len(re.findall(
                    r"^\s*(?:public\s+|internal\s+)?(?:abstract\s+|sealed\s+|open\s+|data\s+|enum\s+|value\s+)?(?:class|interface|object)\s+\w+",
                    text, re.M))
                abstract_types += len(re.findall(
                    r"^\s*(?:public\s+|internal\s+)?(?:abstract\s+class|interface|sealed\s+interface)\s+\w+",
                    text, re.M))
        abstractness = abstract_types / total_types if total_types else 0.0
        distance = abs(abstractness + instability - 1)
        row["ca"], row["ce"] = ca, ce
        row["instability"] = round(instability, 3)
        row["abstractness"] = round(abstractness, 3)
        row["distance"] = round(distance, 3)
        if ca >= 5 and distance >= 0.7 and abstractness < 0.2:
            findings.append({
                "severity": "warn", "kind": "coupling", "rule": "zone_of_pain",
                "from": mod_path, "to": "",
                "title": f"{mod_path} 在痛苦区：Ca={ca} I={instability:.2f} A={abstractness:.2f} D={distance:.2f}",
                "detail": "被很多模块依赖（稳定）却几乎全是具体实现，改动成本最高；考虑抽接口或拆分",
                "imports": [],
            })

    feature_to_data = sorted(m for m in modules if m.startswith(":feature:") and ":core:data" in deps_map[m])
    summary = {
        "cycles": len(cycles),
        "featureToFeature": sum(1 for f in findings if f["rule"] == "feature_to_feature"),
        "featureToInfra": sum(1 for f in findings if f["rule"] == "feature_to_infra"),
        "coreToFeature": sum(1 for f in findings if f["rule"] == "core_to_feature"),
        "apiLeaks": sum(1 for f in findings if f["rule"] == "api_leak"),
        "uiLogic": sum(1 for f in findings if f["rule"] == "ui_to_logic"),
        "domainInfra": sum(1 for f in findings if f["rule"] == "domain_to_infra"),
        "hubs": sum(1 for f in findings if f["rule"] == "hub_module"),
        "unusedDeps": sum(1 for f in findings if f["rule"] == "unused_dependency"),
        "zoneOfPain": sum(1 for f in findings if f["rule"] == "zone_of_pain"),
        "featureToDataCount": len(feature_to_data),
        "featureTotal": sum(1 for m in modules if m.startswith(":feature:")),
        "flaggedEdges": flagged_edges,
    }
    sev_order = {"error": 0, "warn": 1, "info": 2}
    findings.sort(key=lambda f: (sev_order.get(f["severity"], 9), f["rule"], f["title"]))
    return rows, findings, summary


def collect_settings() -> list[dict]:
    path = ROOT / "core" / "model" / "src" / "main" / "kotlin" / "dev" / "gyro" / "core" / "model" / "UserSettings.kt"
    if not path.is_file():
        return []
    text = sad.strip_kotlin_comments(path.read_text(encoding="utf-8"))
    match = re.search(r"data\s+class\s+UserSettings\s*\(", text)
    if not match:
        return []
    body = sad.extract_paren_body(text, match.end() - 1)
    fields: list[dict] = []
    depth = 0
    buf: list[str] = []

    def flush(chunk: str) -> None:
        chunk = chunk.strip()
        if not chunk:
            return
        m = re.match(r"val\s+(\w+)\s*:\s*([^=]+?)(?:\s*=\s*(.+))?$", chunk, re.DOTALL)
        if m:
            fields.append({
                "name": m.group(1),
                "type": " ".join(m.group(2).split()),
                "default": " ".join((m.group(3) or "-").split()),
            })

    for ch in body:
        if ch in "(<[":
            depth += 1
        elif ch in ")>]":
            depth -= 1
        if ch == "," and depth == 0:
            flush("".join(buf))
            buf.clear()
        else:
            buf.append(ch)
    flush("".join(buf))
    return fields


def collect_manifest() -> dict:
    manifest = ROOT / "app" / "src" / "main" / "AndroidManifest.xml"
    if not manifest.is_file():
        return {"permissions": [], "components": []}
    ns = "{http://schemas.android.com/apk/res/android}"
    root = ET.parse(manifest).getroot()
    perms = [
        el.attrib.get(f"{ns}name", "").removeprefix("android.permission.")
        for el in root.findall("uses-permission")
        if el.attrib.get(f"{ns}name")
    ]
    comps = []
    app = root.find("application")
    if app is not None:
        for tag, label in (("activity", "Activity"), ("service", "Service"), ("receiver", "Receiver")):
            for el in app.findall(tag):
                name = el.attrib.get(f"{ns}name", "")
                comps.append({
                    "kind": label,
                    "name": name.rsplit(".", 1)[-1],
                    "fullName": name,
                    "fgs": el.attrib.get(f"{ns}foregroundServiceType", ""),
                    "perm": el.attrib.get(f"{ns}permission", "").removeprefix("android.permission."),
                    "exported": el.attrib.get(f"{ns}exported", "-"),
                })
    return {"permissions": perms, "components": comps}


def collect_routes() -> list[dict]:
    screen_file = ROOT / "core" / "navigation" / "src" / "main" / "kotlin" / "dev" / "gyro" / "core" / "navigation" / "Screen.kt"
    if not screen_file.is_file():
        return []
    text = sad.strip_kotlin_comments(screen_file.read_text(encoding="utf-8"))
    routes = []
    for m in re.finditer(r"data\s+(object|class)\s+(\w+)(?:\s*\(([^)]*)\))?\s*:\s*Screen", text):
        kind, name, params = m.group(1), m.group(2), (m.group(3) or "").strip()
        routes.append({
            "name": f"Screen.{name}",
            "kind": kind,
            "params": " ".join(params.split()) if params else "-",
        })
    return routes


def collect_room_tables() -> list[dict]:
    entity_dir = ROOT / "core" / "database" / "src" / "main" / "kotlin" / "dev" / "gyro" / "core" / "database" / "entity"
    if not entity_dir.is_dir():
        return []
    tables = []
    for p in sorted(entity_dir.glob("*.kt")):
        text = sad.strip_kotlin_comments(p.read_text(encoding="utf-8"))
        for m in re.finditer(r'@Entity\s*\([^)]*tableName\s*=\s*"([^"]+)"[^)]*\)\s*(?:@\w+(?:\([^)]*\))?\s*)*data\s+class\s+(\w+)\s*\(', text):
            table_name, cls_name = m.group(1), m.group(2)
            body = sad.extract_paren_body(text, m.end() - 1)
            cols = re.findall(r"\bval\s+(\w+)\s*:", body)
            tables.append({"table": table_name, "entity": cls_name, "columns": cols, "file": p.relative_to(ROOT).as_posix()})
    return tables


def collect_jni_counts() -> dict:
    kt_file = ROOT / "core" / "engine" / "src" / "main" / "kotlin" / "dev" / "gyro" / "engine" / "GyroNative.kt"
    down, up = 0, 0
    if kt_file.is_file():
        text = sad.strip_kotlin_comments(kt_file.read_text(encoding="utf-8"))
        down = len(re.findall(r"external\s+fun\s+(\w+)\s*\(", text))
        up = len(re.findall(r"@JvmStatic(?:\s+@JvmOverloads)?\s+fun\s+(\w+)\s*\(", text))
    return {"down": down, "up": up}


def collect_feature_specs() -> list[dict]:
    features_dir = ROOT / "docs" / "features"
    if not features_dir.is_dir():
        return []
    path_re = re.compile(r"`((?:app|core|feature|crates|docs|scripts)/[A-Za-z0-9_./-]+)`")
    specs = []
    for doc in sorted(features_dir.glob("*.md")):
        if doc.name == "README.md":
            continue
        text = doc.read_text(encoding="utf-8")
        title = next((ln.lstrip("# ").strip() for ln in text.splitlines() if ln.startswith("# ")), doc.stem)
        refs = sorted({m.group(1).rstrip(".,") for m in path_re.finditer(text)})
        missing = [r for r in refs if not (ROOT / r).exists()]
        highlights = []
        for ln in text.splitlines():
            s = ln.strip()
            if s.startswith("- **") and len(highlights) < 8:
                highlights.append(re.sub(r"\*\*|`", "", s[2:]))
        specs.append({
            "file": doc.relative_to(ROOT).as_posix(),
            "name": doc.name,
            "title": title,
            "refCount": len(refs),
            "refs": refs,
            "missing": missing,
            "highlights": highlights,
        })
    return specs


def collect_todos() -> list[dict]:
    todos = []
    for doc in sorted((ROOT / "docs").glob("*_todo.md")):
        text = doc.read_text(encoding="utf-8")
        open_items = [m.group(1).strip() for m in re.finditer(r"^\s*-\s*\[\s\]\s+(.+)$", text, re.MULTILINE)]
        done_cnt = len(re.findall(r"^\s*-\s*\[[xX]\]", text, re.MULTILINE))
        todos.append({
            "file": doc.relative_to(ROOT).as_posix(),
            "name": doc.name,
            "openItems": [re.sub(r"\*\*|`", "", item) for item in open_items],
            "doneCount": done_cnt,
        })
    return todos


def _build_slices(
    modules: dict[str, sad.ModuleInfo],
    nodes: dict[str, dict],
    raw_text: dict[str, str],
    specs: list[dict],
    todos: list[dict],
    manifest: dict,
    routes: list[dict],
    tables: list[dict],
    settings: list[dict],
) -> list[dict]:
    """Build deterministic clickable feature slices for Tab 2 ('顺藤摸瓜')."""
    feature_mods = sorted(m for m in modules if m.startswith(":feature:"))
    setting_names = [s["name"] for s in settings]
    slices: list[dict] = []

    def expand_slice(seed_files: list[str], max_hops: int = 3) -> tuple[list[str], list[str]]:
        visited = set(seed_files)
        frontier = set(seed_files)
        # Follow Repository -> Impl -> DAO -> Entity without exploding into global utility hubs
        for hop in range(max_hops):
            nxt: set[str] = set()
            for f in frontier:
                n = nodes.get(f)
                if not n:
                    continue
                for impl in n["impl"]:
                    if impl not in visited:
                        nxt.add(impl)
                # Do not fan out from shared generic SettingsRepository into every setting store
                if hop > 0 and n["n"] in ("SettingsRepository.kt", "DefaultSettingsRepository.kt"):
                    continue
                for dep in n["out"]:
                    dn = nodes.get(dep)
                    if not dn or dep in visited:
                        continue
                    if dn["m"] in (":core:model", ":core:common", ":core:designsystem", ":core:navigation"):
                        continue
                    if dn["k"] in ("Repository", "RepoImpl", "DAO", "Entity", "UseCase", "Engine"):
                        nxt.add(dep)
            visited |= nxt
            frontier = nxt
        return sorted(seed_files), sorted(visited - set(seed_files))

    for mod in feature_mods:
        short = mod.split(":")[-1]
        stem = short[:-1] if short.endswith("s") and len(short) > 4 else short
        local_files = sorted(f for f, n in nodes.items() if n["m"] == mod)
        seeds, linked = expand_slice(local_files, max_hops=3)
        all_files = set(seeds) | set(linked)

        # Match specs referencing this feature module OR its key linked files
        matched_specs = [
            s["file"] for s in specs
            if any(r.startswith(f"feature/{short}/") for r in s["refs"])
        ]
        matched_todos = [t["file"] for t in todos if stem in t["name"].lower()]
        matched_routes = [r["name"] for r in routes if stem in r["name"].lower()]
        matched_comps = [
            c["name"] for c in manifest["components"]
            if c["kind"] in ("Service", "Receiver") and stem in c["name"].lower()
        ]
        matched_tables = [
            t["table"] for t in tables
            if t["file"] in all_files or stem in t["table"].lower()
        ]
        # Scan ONLY the feature's own files for UserSettings fields (avoids DefaultSettingsRepository pulling all 71!)
        combined_text = "\n".join(raw_text.get(f, "") for f in seeds)
        matched_settings = sorted({
            sn for sn in setting_names
            if re.search(rf"\b{re.escape(sn)}\b", combined_text)
        })

        # Bucket core pieces cleanly
        entries = [f for f in seeds if nodes[f]["k"] in ("Screen", "ViewModel")]
        ui_parts = [f for f in seeds if f not in entries]
        repos_and_impls = [f for f in linked if nodes[f]["k"] in ("Repository", "RepoImpl")]
        data_layer = [f for f in linked if nodes[f]["k"] in ("DAO", "Entity")]
        logic = [f for f in linked if nodes[f]["k"] in ("UseCase", "Engine")]
        # Top hot files inside this slice
        hot = sorted(
            [f for f in all_files if nodes[f]["l"] >= 450 or nodes[f]["c"] >= 4],
            key=lambda f: nodes[f]["l"] * (1 + nodes[f]["c"] * 0.25),
            reverse=True,
        )[:6]

        slices.append({
            "id": mod,
            "title": short,
            "subtitle": f"{len(seeds)} 页内文件 · {len(linked)} 关联核心 · {len(matched_specs)} 决策",
            "kind": "feature",
            "entries": entries,
            "uiParts": ui_parts,
            "repos": repos_and_impls,
            "logic": logic,
            "data": data_layer,
            "hot": hot,
            "specs": matched_specs,
            "todos": matched_todos,
            "routes": matched_routes,
            "components": matched_comps,
            "tables": sorted(set(matched_tables)),
            "settings": matched_settings[:18],
        })

    # Also add a quick entry slice for each living feature spec not strictly scoped to 1 feature module
    for spec in specs:
        existing_spec_refs = {sp for sl in slices for sp in sl["specs"]}
        if spec["file"] in existing_spec_refs:
            continue
        seed_files = sorted(r for r in spec["refs"] if r in nodes)
        if not seed_files:
            continue
        seeds, linked = expand_slice(seed_files, max_hops=1)
        all_files = set(seeds) | set(linked)
        slices.append({
            "id": spec["file"],
            "title": spec["name"].removesuffix(".md"),
            "subtitle": f"跨模块专题 · {len(seeds)} 锚点文件 · {len(linked)} 关联",
            "kind": "spec",
            "entries": [f for f in seeds if nodes[f]["k"] in ("Screen", "ViewModel", "Engine")],
            "uiParts": [f for f in seeds if nodes[f]["k"] not in ("Screen", "ViewModel", "Engine", "Repository", "RepoImpl", "DAO", "Entity", "UseCase")],
            "repos": [f for f in all_files if nodes[f]["k"] in ("Repository", "RepoImpl")],
            "logic": [f for f in linked if nodes[f]["k"] in ("UseCase", "Engine")],
            "data": [f for f in all_files if nodes[f]["k"] in ("DAO", "Entity")],
            "hot": sorted(all_files, key=lambda f: nodes[f]["l"] * (1 + nodes[f]["c"] * 0.25), reverse=True)[:6],
            "specs": [spec["file"]],
            "todos": [],
            "routes": [],
            "components": [],
            "tables": [],
            "settings": [],
        })

    return slices


NAV_ZONE_DEFS = [
    ("main", "主 Tab 入口", ("Local", "Network", "Playlist", "Settings")),
    ("player", "播放核心", ("Player",)),
    ("downloads", "下载与离线", ("Downloads", "StorageManagement")),
    ("browse", "浏览 & 搜索", ("FolderDetail", "FolderManagement", "Search", "History", "CollectionDetail")),
    ("remote", "远程网络", ("RemoteBrowser", "RemoteSourceEditor", "BackupRestore")),
    ("settings", "设置子系统", ("AudioSettings", "SubtitleSettings", "DanmakuSettings", "SubtitleFonts", "OnlineSubtitleSources", "AiSubtitleSettings", "VideoRenderingSettings", "GestureSettings", "MpvConfigEditor")),
    ("diag", "关于 & 诊断", ("About", "Diagnostics", "DebugMenu")),
]


def collect_nav_map(nodes: dict[str, dict], routes: list[dict]) -> dict:
    nav_file = ROOT / "app" / "src" / "main" / "kotlin" / "dev" / "gyro" / "player" / "navigation" / "GyroNavDisplay.kt"
    if not nav_file.is_file():
        return {"zones": [], "screens": [], "edges": []}
    text = sad.strip_kotlin_comments(nav_file.read_text(encoding="utf-8"))
    route_params = {r["name"].removeprefix("Screen."): r["params"] for r in routes}

    # Build composable symbol -> file lookup from nodes
    sym_file: dict[str, str] = {}
    for fp, n in nodes.items():
        for s in n.get("s", []):
            if s.endswith(("Screen", "Route")) and s not in sym_file:
                sym_file[s] = fp

    matches = list(re.finditer(r"entry<Screen\.([A-Z][A-Za-z0-9_]*)>", text))
    all_names = [m.group(1) for m in matches]
    name_set = set(all_names)
    zone_of = {sname: zkey for zkey, _, names in NAV_ZONE_DEFS for sname in names}

    screens: list[dict] = []
    edges: list[dict] = []
    incoming: dict[str, set[str]] = defaultdict(set)

    for i, m in enumerate(matches):
        name = m.group(1)
        end = matches[i + 1].start() if i + 1 < len(matches) else len(text)
        body = text[m.start() + len(m.group(0)):end]

        targets: set[str] = {
            t for t in re.findall(r"\bScreen\.([A-Z][A-Za-z0-9_]*)", body)
            if t != name and t in name_set
        }
        for nav_fn in re.findall(r"\bnavigateTo([A-Z][A-Za-z0-9_]*)\b", body):
            if nav_fn in name_set and nav_fn != name:
                targets.add(nav_fn)
        if name != "Player" and re.search(r"\b(?:openPlayer|navigateToPlayer|onOpenUri\w*|onPlay\w*)\b", body):
            if "Player" in name_set:
                targets.add("Player")

        # Also handle main tab top-bar / settings navigation exposed via main shell
        ui_calls = re.findall(r"\b([A-Z][A-Za-z0-9_]*(?:Route|Screen))\s*\(", body)
        ui_comp = next((c for c in ui_calls if c in sym_file), ui_calls[0] if ui_calls else "")
        ui_file = sym_file.get(ui_comp, "")
        ui_mod = nodes[ui_file]["m"] if ui_file in nodes else ""

        sorted_targets = sorted(targets)
        for tgt in sorted_targets:
            edges.append({"from": name, "to": tgt})
            incoming[tgt].add(name)

        screens.append({
            "name": name,
            "zone": zone_of.get(name, "diag"),
            "params": route_params.get(name, "-"),
            "composable": ui_comp,
            "file": ui_file,
            "mod": ui_mod,
            "out": sorted_targets,
            "isMain": zone_of.get(name) == "main",
        })

    for sc in screens:
        inc = sorted(incoming.get(sc["name"], set()))
        sc["in"] = inc
        sc["orphan"] = (not sc["isMain"]) and len(inc) == 0

    return {
        "zones": [{"key": k, "title": t} for k, t, _ in NAV_ZONE_DEFS],
        "screens": screens,
        "edges": edges,
    }


def collect_module_internals(modules: dict[str, sad.ModuleInfo], nodes: dict[str, dict], edge_imports: dict[str, list[dict]]) -> dict[str, dict]:
    """Open the black box: group each module's files by subpackage + rank symbols actually imported externally."""
    internals: dict[str, dict] = {}
    ext_usage: dict[str, dict[str, dict]] = defaultdict(dict)  # mod -> sym -> {mods: set, files: set}
    for edge_key, imps in edge_imports.items():
        src_mod, dst_mod = edge_key.split("->", 1)
        for im in imps:
            sym = im["sym"]
            slot = ext_usage[dst_mod].setdefault(sym, {"mods": set(), "files": set()})
            slot["mods"].add(src_mod)
            slot["files"].update(im["files"])

    # Quick sym -> target file path map
    sym_to_target: dict[str, str] = {}
    for fp, n in nodes.items():
        for s in n.get("s", []):
            sym_to_target.setdefault(f"{n['m']}::{s}", fp)

    for mod_path in sorted(modules):
        prefix = _module_pkg_prefix(mod_path)
        buckets: dict[str, dict] = {}
        for fp, n in nodes.items():
            if n["m"] != mod_path:
                continue
            # Extract relative subpackage directory from file path
            m_pkg = re.search(r"/kotlin/(.+)/[^/]+$", fp)
            rel_pkg = m_pkg.group(1).replace("/", ".") if m_pkg else ""
            if prefix and rel_pkg.startswith(prefix):
                sub = rel_pkg[len(prefix):].lstrip(".")
            else:
                sub = rel_pkg.rsplit(".", 1)[-1] if rel_pkg else "root"
            top_sub = sub.split(".", 1)[0] if sub else "(root)"
            b = buckets.setdefault(top_sub, {"name": top_sub, "files": [], "loc": 0, "tests": 0, "churn": 0})
            b["files"].append(fp)
            b["loc"] += n["l"]
            b["tests"] += len(n["t"])
            b["churn"] += n["c"]

        # Count actual test files per subpackage directory (catches BackupRepositoryTest.kt etc.)
        mod_dir = ROOT / mod_path.strip(":").replace(":", "/")
        test_dir = mod_dir / "src" / "test"
        pkg_test_counts: Counter[str] = Counter()
        if test_dir.is_dir():
            for tp in test_dir.rglob("*.kt"):
                if any(part in EXCLUDE_DIRS for part in tp.parts):
                    continue
                t_rel = tp.relative_to(ROOT).as_posix()
                tm_pkg = re.search(r"/kotlin/(.+)/[^/]+$", t_rel)
                t_pkg = tm_pkg.group(1).replace("/", ".") if tm_pkg else ""
                if prefix and t_pkg.startswith(prefix):
                    t_sub = t_pkg[len(prefix):].lstrip(".")
                else:
                    t_sub = t_pkg.rsplit(".", 1)[-1] if t_pkg else ""
                pkg_test_counts[t_sub.split(".", 1)[0] if t_sub else "(root)"] += 1

        sub_list = []
        for b in buckets.values():
            top_files = sorted(b["files"], key=lambda p: (nodes[p]["c"], nodes[p]["l"]), reverse=True)[:5]
            sub_list.append({
                "name": b["name"],
                "count": len(b["files"]),
                "loc": b["loc"],
                "tests": max(b["tests"], pkg_test_counts.get(b["name"], 0)),
                "churn": b["churn"],
                "files": top_files,
            })
        sub_list.sort(key=lambda x: (x["loc"], x["count"]), reverse=True)

        pub = []
        for sym, info in ext_usage.get(mod_path, {}).items():
            simple = sym.rsplit(".", 1)[-1]
            pub.append({
                "sym": sym.removeprefix("dev.gyro."),
                "simple": simple,
                "modCount": len(info["mods"]),
                "fileCount": len(info["files"]),
                "mods": sorted(info["mods"]),
                "target": sym_to_target.get(f"{mod_path}::{simple}", ""),
            })
        pub.sort(key=lambda x: (x["modCount"], x["fileCount"]), reverse=True)
        internals[mod_path] = {"subpackages": sub_list[:12], "publicSurface": pub[:12]}
    return internals


def collect_catalog(modules: dict[str, sad.ModuleInfo], nav_map: dict) -> list[dict]:
    path = ROOT / "docs" / "features" / "catalog.json"
    if not path.is_file():
        return []
    data = json.loads(path.read_text(encoding="utf-8"))
    mod_set = set(modules.keys()) | {"crates/gyro-engine"}
    screen_set = {s["name"] for s in nav_map.get("screens", [])}
    out: list[dict] = []
    for item in data.get("features", []):
        missing: list[str] = []
        for m in item.get("ownerModules", []):
            if m not in mod_set:
                missing.append(f"module:{m}")
        for sc in item.get("screens", []):
            if sc not in screen_set:
                missing.append(f"screen:{sc}")
        for key in ("spec", "todo"):
            if item.get(key) and not (ROOT / item[key]).exists():
                missing.append(f"file:{item[key]}")
        out.append({**item, "missing": missing})
    return out


def collect_repo_spine(nodes: dict[str, dict], raw_text: dict[str, str]) -> list[dict]:
    """Build ViewModel -> UseCase -> Repository -> DataSource matrix for :core:data."""
    repo_files = sorted(
        fp for fp, n in nodes.items()
        if n["m"] == ":core:data"
        and n["n"].endswith("Repository.kt")
        and not n["n"].startswith("Default")
    )
    usecase_files = [
        fp for fp, n in nodes.items()
        if n["m"] == ":core:domain" and (n["k"] in ("UseCase", "Engine") or n["n"].endswith(("UseCase.kt", "UseCases.kt", "Controller.kt", "Session.kt")))
    ]
    vm_files = [fp for fp, n in nodes.items() if n["k"] == "ViewModel"]

    spine: list[dict] = []
    for rfp in repo_files:
        rn = nodes[rfp]
        rname = rn["n"].removesuffix(".kt")
        impls = list(rn.get("impl", []))
        if not impls:
            guess = rfp.replace(f"/{rname}.kt", f"/Default{rname}.kt")
            if guess in nodes:
                impls = [guess]
            elif re.search(rf"\bclass\s+Default{re.escape(rname)}\b", raw_text.get(rfp, "")):
                impls = [rfp]
        impl_fp = impls[0] if impls else ""

        # Data sources backed by impl
        sources: list[dict] = []
        if impl_fp and impl_fp in nodes:
            in_node = nodes[impl_fp]
            in_text = raw_text.get(impl_fp, "")
            # Also peek 1 hop into same-module helpers (e.g. HlsDownloadEngine, MultiPartDownloadRunner)
            helper_outs = list(in_node.get("out", []))
            for dep in list(in_node.get("out", [])):
                dn = nodes.get(dep)
                if dn and dn["m"] == ":core:data" and dn["k"] in ("Engine", "File"):
                    helper_outs.extend(dn.get("out", []))
            all_outs = set(helper_outs)

            daos = sorted({nodes[d]["n"].removesuffix(".kt") for d in all_outs if d in nodes and nodes[d]["m"] == ":core:database"})
            if daos:
                sources.append({"kind": "Room", "detail": ", ".join(daos[:3])})
            if any(d in nodes and nodes[d]["m"] == ":core:datastore" for d in all_outs) or "DataStore" in in_text:
                sources.append({"kind": "DataStore", "detail": "Preferences"})
            nets = sorted({nodes[d]["n"].removesuffix(".kt") for d in all_outs if d in nodes and nodes[d]["m"] == ":core:network"})
            if nets:
                sources.append({"kind": "Network", "detail": ", ".join(nets[:3])})
            if re.search(r"\b(ContentResolver|MediaStore|DocumentFile|FileOutputStream|cacheDir|filesDir|openInputStream)\b", in_text):
                sources.append({"kind": "File/Sys", "detail": "本地文件/系统"})
            if not sources:
                sources.append({"kind": "Memory", "detail": "内存/组合"})

        # UseCases & Domain coordinators consuming this repo
        used_by_uc = sorted(
            ufp for ufp in usecase_files
            if rfp in nodes[ufp].get("out", [])
        )
        uc_set = set(used_by_uc)

        # ViewModels consuming directly OR via one of its UseCases
        vm_direct = []
        vm_via_uc = []
        for vfp in sorted(vm_files):
            vouts = set(nodes[vfp].get("out", []))
            if rfp in vouts:
                vm_direct.append(vfp)
            elif vouts & uc_set:
                vm_via_uc.append(vfp)

        spine.append({
            "name": rname,
            "file": rfp,
            "impl": impl_fp,
            "implName": nodes[impl_fp]["n"].removesuffix(".kt") if impl_fp and impl_fp in nodes else "",
            "implTests": len(nodes[impl_fp]["t"]) if impl_fp and impl_fp in nodes else 0,
            "sources": sources,
            "useCases": [{"name": nodes[u]["n"].removesuffix(".kt"), "file": u} for u in used_by_uc],
            "vmsDirect": [{"name": nodes[v]["n"].removesuffix(".kt"), "file": v} for v in vm_direct],
            "vmsViaUc": [{"name": nodes[v]["n"].removesuffix(".kt"), "file": v} for v in vm_via_uc],
        })
    return spine


def build_payload(commits: int) -> dict:
    modules = sad.parse_modules()
    churn_map, commit_count, jj_ok = collect_jj_churn(commits)
    graph, code_files = build_symbol_graph(churn_map)
    mod_data, findings, audit_summary = collect_modules_and_audit(modules, graph["edgeImports"])
    mod_internals = collect_module_internals(modules, graph["nodes"], graph["edgeImports"])
    repo_spine = collect_repo_spine(graph["nodes"], graph["rawTextByFile"])
    specs = collect_feature_specs()
    todos = collect_todos()
    manifest = collect_manifest()
    routes = collect_routes()
    tables = collect_room_tables()
    settings = collect_settings()
    nav_map = collect_nav_map(graph["nodes"], routes)
    catalog = collect_catalog(modules, nav_map)
    slices = _build_slices(
        modules, graph["nodes"], graph["rawTextByFile"], specs, todos, manifest, routes, tables, settings
    )

    fire_files = [f for f in code_files if f["loc"] >= 600 and f["churn"] >= 4]
    zero_test_mods = [m for m in mod_data if m["loc"] >= 200 and m["tests"] == 0]
    missing_refs = sum(len(s["missing"]) for s in specs) + sum(len(c["missing"]) for c in catalog)
    open_todos = sum(len(t["openItems"]) for t in todos)
    errors = sum(1 for f in findings if f["severity"] == "error")
    warns = sum(1 for f in findings if f["severity"] == "warn")

    return {
        "generatedAt": dt.datetime.now().strftime("%Y-%m-%d %H:%M"),
        "jjOk": jj_ok,
        "commitWindow": commit_count,
        "modules": mod_data,
        "moduleInternals": mod_internals,
        "repoSpine": repo_spine,
        "findings": findings,
        "audit": audit_summary,
        "catalog": catalog,
        "navMap": nav_map,
        "slices": slices,
        "nodes": graph["nodes"],
        "codeFiles": code_files,
        "fireFiles": fire_files,
        "zeroTestMods": [m["path"] for m in zero_test_mods],
        "specs": specs,
        "todos": todos,
        "missingRefs": missing_refs,
        "openTodos": open_todos,
        "settings": settings,
        "manifest": manifest,
        "routes": routes,
        "tables": tables,
        "jni": collect_jni_counts(),
        "status": {
            "errors": errors,
            "warns": warns,
            "fireFiles": len(fire_files),
            "zeroTestMods": len(zero_test_mods),
            "missingRefs": missing_refs,
            "openTodos": open_todos,
        },
    }


def format_summary(payload: dict) -> str:
    st = payload["status"]
    nm = payload.get("navMap", {})
    orphans = [s["name"] for s in nm.get("screens", []) if s.get("orphan")]
    lines = [
        f"Gyro Health Overlay ({payload['generatedAt']}, window={payload['commitWindow']} jj commits)",
        f"Status: errors={st['errors']} warns={st['warns']} fire_files={st['fireFiles']} "
        f"zero_test_mods={st['zeroTestMods']} missing_refs={st['missingRefs']} open_todos={st['openTodos']}",
        f"NavMap: screens={len(nm.get('screens', []))} edges={len(nm.get('edges', []))} orphans={orphans}",
        "",
        "Catalog (docs/features/catalog.json):",
    ]
    for c in payload.get("catalog", []):
        flag = f" [MISSING: {','.join(c['missing'])}]" if c.get("missing") else ""
        lines.append(f"  - {c['id']:20s} {c['name']} -> {', '.join(c['ownerModules'])}{flag}")
    lines.append("")
    lines.append("Findings:")
    for f in payload["findings"]:
        if f["severity"] == "info":
            continue
        lines.append(f"  [{f['severity'].upper():5s}] {f['rule']}: {f['title']}")
        for imp in f.get("imports", [])[:6]:
            lines.append(f"          - {imp['sym']} ({len(imp['files'])} files)")
    lines.append("")
    lines.append("Hub Module Internals:")
    for hub in (":core:data", ":core:domain", ":core:network", ":core:ui"):
        info = payload.get("moduleInternals", {}).get(hub)
        if not info:
            continue
        subs = ", ".join(
            f"{sp['name']}/({sp['loc']}L,{sp['tests']}t)"
            for sp in info.get("subpackages", [])[:5]
        )
        lines.append(f"  {hub:15s}: {subs}")
    lines.append("")
    lines.append(f"Data Layer Spine ({len(payload.get('repoSpine', []))} Repositories: VM -> UC -> Repo -> Source):")
    for r in payload.get("repoSpine", []):
        srcs = ",".join(s["kind"] for s in r["sources"])
        lines.append(
            f"  - {r['name']:28s} [{srcs:18s}] vm={len(r['vmsDirect'])}+{len(r['vmsViaUc'])}uc uc={len(r['useCases'])}"
        )
    lines.append("")
    lines.append("Top Fire Files (LOC x churn):")
    for ff in payload["fireFiles"][:8]:
        lines.append(f"  {ff['loc']:4d}L x {ff['churn']:2d}c (score={ff['score']})  {ff['path']}")
    return "\n".join(lines)


HTML_TEMPLATE = """<!doctype html>
<html lang="zh-CN" data-theme="dark">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Gyro 架构体检台 & 探索器</title>
<style>
  :root {
    --bg: #0c1016;
    --panel: #141a22;
    --panel-2: #1b222c;
    --border: #2a3340;
    --text: #e6edf3;
    --muted: #8b96a5;
    --accent: #58a6ff;
    --up: #39d0d8;
    --down: #b388ff;
    --ok: #3fb950;
    --warn: #e3a008;
    --danger: #f85149;
    --info: #79c0ff;
    --grid: rgba(255,255,255,0.06);
  }
  [data-theme="light"] {
    --bg: #f4f6f9;
    --panel: #ffffff;
    --panel-2: #f0f3f7;
    --border: #d0d7de;
    --text: #1c2128;
    --muted: #57606a;
    --accent: #0969da;
    --up: #0e7c86;
    --down: #6e40c9;
    --ok: #1a7f37;
    --warn: #9a6700;
    --danger: #cf222e;
    --info: #0550ae;
    --grid: rgba(0,0,0,0.06);
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
    background: var(--bg); color: var(--text); line-height: 1.45;
  }
  header {
    position: sticky; top: 0; z-index: 30;
    background: color-mix(in srgb, var(--panel) 94%, transparent);
    backdrop-filter: blur(12px);
    border-bottom: 1px solid var(--border);
    padding: 10px 20px;
  }
  .top-row {
    max-width: 1440px; margin: 0 auto; display: flex; flex-wrap: wrap;
    align-items: center; gap: 12px; justify-content: space-between;
  }
  .brand { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
  .brand h1 { margin: 0; font-size: 16px; letter-spacing: 0.2px; }
  .status-pill {
    font-size: 12px; padding: 3px 10px; border-radius: 999px; font-weight: 600;
    border: 1px solid var(--border); background: var(--panel-2);
  }
  .status-pill.ok { color: var(--ok); border-color: color-mix(in srgb, var(--ok) 45%, var(--border)); }
  .status-pill.warn { color: var(--warn); border-color: color-mix(in srgb, var(--warn) 45%, var(--border)); }
  .status-pill.error { color: var(--danger); border-color: color-mix(in srgb, var(--danger) 50%, var(--border)); }
  .meta-note { font-size: 12px; color: var(--muted); }
  .controls { display: flex; align-items: center; gap: 8px; flex: 1; max-width: 380px; justify-content: flex-end; }
  #search {
    width: 100%; max-width: 280px; padding: 6px 10px; border-radius: 7px;
    border: 1px solid var(--border); background: var(--panel-2); color: var(--text); font-size: 13px;
  }
  #search:focus { outline: none; border-color: var(--accent); }
  .icon-btn {
    border: 1px solid var(--border); background: var(--panel-2); color: var(--text);
    border-radius: 7px; padding: 5px 10px; cursor: pointer; font-size: 12px; white-space: nowrap;
  }
  .icon-btn:hover { border-color: var(--accent); }
  nav { max-width: 1440px; margin: 9px auto 0; display: flex; gap: 6px; flex-wrap: wrap; }
  .tab {
    border: 1px solid transparent; background: transparent; color: var(--muted);
    padding: 6px 12px; border-radius: 7px; cursor: pointer; font-size: 13px; font-weight: 500;
  }
  .tab:hover { color: var(--text); background: var(--panel-2); }
  .tab.active {
    color: var(--text); background: var(--panel-2); border-color: var(--border);
    box-shadow: inset 0 -2px 0 var(--accent);
  }
  .tab .cnt {
    margin-left: 5px; font-size: 11px; padding: 1px 6px; border-radius: 999px;
    background: color-mix(in srgb, var(--warn) 18%, transparent); color: var(--warn);
  }
  .tab .cnt.err { background: color-mix(in srgb, var(--danger) 20%, transparent); color: var(--danger); }
  .tab .cnt.ok { background: color-mix(in srgb, var(--ok) 18%, transparent); color: var(--ok); }
  main { max-width: 1440px; margin: 16px auto 48px; padding: 0 20px; }
  .view { display: none; }
  .view.active { display: block; }
  .card {
    background: var(--panel); border: 1px solid var(--border); border-radius: 10px;
    padding: 15px 16px; margin-bottom: 14px;
  }
  .card h2 {
    margin: 0 0 11px; font-size: 14px; display: flex; align-items: center;
    justify-content: space-between; gap: 8px; flex-wrap: wrap;
  }
  .card h2 small { font-size: 12px; color: var(--muted); font-weight: 400; }
  .grid-2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; }
  .grid-3 { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
  @media (max-width: 980px) { .grid-2, .grid-3 { grid-template-columns: 1fr; } }

  /* Traffic lights */
  .lights { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 10px; }
  .light {
    border: 1px solid var(--border); border-radius: 9px; padding: 11px 13px;
    background: var(--panel-2); cursor: pointer; transition: border-color .15s, transform .1s;
    display: flex; flex-direction: column; gap: 4px;
  }
  .light:hover { border-color: var(--accent); transform: translateY(-1px); }
  .light.ok { border-left: 4px solid var(--ok); }
  .light.warn { border-left: 4px solid var(--warn); }
  .light.error { border-left: 4px solid var(--danger); }
  .light-top { font-size: 12px; color: var(--muted); }
  .light-val { font-size: 20px; font-weight: 700; line-height: 1.2; }
  .light.ok .light-val { color: var(--ok); }
  .light.warn .light-val { color: var(--warn); }
  .light.error .light-val { color: var(--danger); }
  .light-sub { font-size: 12px; color: var(--muted); }

  /* Finding rows */
  .finding {
    display: flex; align-items: flex-start; gap: 10px; padding: 9px 10px;
    border-radius: 7px; border-bottom: 1px solid var(--border); cursor: pointer;
  }
  .finding:last-child { border-bottom: none; }
  .finding:hover { background: var(--panel-2); }
  .sev {
    font-size: 11px; font-weight: 700; padding: 2px 7px; border-radius: 5px;
    white-space: nowrap; flex-shrink: 0; margin-top: 2px;
  }
  .sev.error { background: color-mix(in srgb, var(--danger) 20%, transparent); color: var(--danger); }
  .sev.warn { background: color-mix(in srgb, var(--warn) 20%, transparent); color: var(--warn); }
  .sev.info { background: color-mix(in srgb, var(--info) 16%, transparent); color: var(--info); }
  .finding-body { flex: 1; min-width: 0; }
  .finding-title { font-size: 13px; font-weight: 600; word-break: break-word; }
  .finding-detail { font-size: 12px; color: var(--muted); margin-top: 2px; }

  /* Explorer Layout */
  .explorer { display: grid; grid-template-columns: 235px minmax(0, 1fr); gap: 14px; align-items: start; }
  @media (max-width: 960px) { .explorer { grid-template-columns: 1fr; } }
  .sidebar {
    background: var(--panel); border: 1px solid var(--border); border-radius: 10px;
    padding: 10px; position: sticky; top: 96px; max-height: calc(100vh - 115px); overflow-y: auto;
  }
  .side-title { font-size: 11px; color: var(--muted); font-weight: 700; text-transform: uppercase; letter-spacing: .5px; padding: 4px 6px 6px; }
  .slice-btn {
    width: 100%; text-align: left; border: 1px solid transparent; background: transparent;
    color: var(--text); border-radius: 7px; padding: 7px 9px; cursor: pointer; margin-bottom: 3px;
    display: flex; flex-direction: column; gap: 1px;
  }
  .slice-btn:hover { background: var(--panel-2); }
  .slice-btn.active { background: color-mix(in srgb, var(--accent) 16%, var(--panel-2)); border-color: var(--accent); }
  .slice-btn strong { font-size: 13px; }
  .slice-btn span { font-size: 11px; color: var(--muted); }
  .crumbs {
    display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-bottom: 12px;
    padding: 8px 11px; background: var(--panel); border: 1px solid var(--border); border-radius: 8px;
  }
  .crumb {
    border: 1px solid var(--border); background: var(--panel-2); color: var(--text);
    padding: 3px 8px; border-radius: 5px; font-size: 12px; cursor: pointer;
    font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  }
  .crumb:hover { border-color: var(--accent); }
  .crumb.current { border-color: var(--accent); color: var(--accent); font-weight: 700; }
  .hop-grid { display: grid; grid-template-columns: 1fr 1.1fr 1fr; gap: 12px; align-items: start; }
  @media (max-width: 1120px) { .hop-grid { grid-template-columns: 1fr; } }
  .file-chip {
    display: flex; flex-direction: column; gap: 2px; width: 100%; text-align: left;
    border: 1px solid var(--border); background: var(--panel-2); color: var(--text);
    border-radius: 7px; padding: 7px 9px; margin-bottom: 6px; cursor: pointer;
    transition: border-color .12s, transform .08s;
  }
  .file-chip:hover { border-color: var(--accent); transform: translateX(2px); }
  .file-chip.impl { border-left: 3px solid var(--down); }
  .file-chip.hot { border-left: 3px solid var(--danger); }
  .file-chip-top { display: flex; justify-content: space-between; align-items: center; gap: 6px; }
  .file-chip-name { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 12px; font-weight: 600; word-break: break-all; }
  .file-chip-sub { font-size: 11px; color: var(--muted); display: flex; gap: 6px; flex-wrap: wrap; }
  .focus-box {
    border: 2px solid var(--accent); border-radius: 10px; padding: 14px;
    background: linear-gradient(180deg, color-mix(in srgb, var(--accent) 9%, var(--panel)), var(--panel));
  }
  .focus-title { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 15px; font-weight: 700; word-break: break-all; }
  .kind-pill {
    font-size: 10.5px; padding: 1px 6px; border-radius: 4px; font-weight: 700;
    background: var(--panel); border: 1px solid var(--border); color: var(--info); white-space: nowrap;
  }
  .kind-pill.RepoImpl, .kind-pill.Repository { color: var(--down); }
  .kind-pill.DAO, .kind-pill.Entity { color: var(--ok); }
  .kind-pill.Screen, .kind-pill.ViewModel { color: var(--accent); }
  .kind-pill.Engine, .kind-pill.UseCase { color: var(--warn); }

  /* Wiring Board */
  .board-toolbar { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 10px; }
  .seg-btn {
    border: 1px solid var(--border); background: var(--panel-2); color: var(--muted);
    padding: 4px 10px; border-radius: 6px; font-size: 12px; cursor: pointer;
  }
  .seg-btn.active { color: var(--text); border-color: var(--accent); background: color-mix(in srgb, var(--accent) 16%, var(--panel-2)); }
  .legend { display: flex; gap: 12px; flex-wrap: wrap; font-size: 11.5px; color: var(--muted); margin-left: auto; }
  .dot { display: inline-block; width: 9px; height: 9px; border-radius: 50%; margin-right: 4px; vertical-align: middle; }
  .board-scroll { overflow-x: auto; padding-bottom: 6px; }
  .board {
    position: relative; display: flex; flex-direction: column; gap: 36px;
    padding: 18px 16px; border: 1px solid var(--border); border-radius: 10px;
    background: radial-gradient(var(--grid) 1px, transparent 1px) 0 0 / 20px 20px;
    overflow: hidden;
  }
  .board svg.edges { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; z-index: 1; }
  .layer-row {
    position: relative; z-index: 2; display: flex; align-items: center; gap: 14px;
  }
  .layer-row.foundation-row {
    padding-top: 12px; border-top: 1px dashed var(--border);
  }
  .layer-label {
    width: 112px; flex-shrink: 0; font-size: 11px; font-weight: 700;
    color: var(--muted); letter-spacing: 0.4px; text-align: right; padding-right: 4px;
  }
  .layer-nodes {
    flex: 1; display: flex; flex-wrap: wrap; justify-content: center; gap: 10px;
  }
  .node {
    position: relative; border: 1px solid var(--border); background: var(--panel);
    color: var(--text); border-radius: 8px; padding: 7px 11px; cursor: pointer;
    text-align: left; font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
    font-size: 11.5px; transition: opacity .15s, border-color .15s, box-shadow .15s;
    min-width: 116px;
  }
  .node:hover { border-color: var(--accent); }
  .node-name { display: flex; justify-content: space-between; align-items: center; gap: 8px; font-weight: 600; }
  .node-meta { font-size: 10.5px; color: var(--muted); margin-top: 2px; font-family: sans-serif; display: flex; gap: 6px; align-items: center; }
  .node.dim { opacity: 0.30; }
  .node.selected { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 12%, var(--panel)); box-shadow: 0 0 0 2px color-mix(in srgb, var(--accent) 45%, transparent); opacity: 1; }
  .node.up-1 { border-color: var(--up); box-shadow: 0 0 0 1px var(--up); opacity: 1; }
  .node.up-n { border-color: color-mix(in srgb, var(--up) 65%, var(--border)); border-style: dashed; opacity: 0.88; }
  .node.down-1 { border-color: var(--down); box-shadow: 0 0 0 1px var(--down); opacity: 1; }
  .node.down-n { border-color: color-mix(in srgb, var(--down) 65%, var(--border)); border-style: dashed; opacity: 0.88; }
  .node.hub .node-name::after { content: "枢纽"; font-size: 9.5px; font-family: sans-serif; padding: 0 4px; border-radius: 4px; background: color-mix(in srgb, var(--warn) 24%, transparent); color: var(--warn); }
  .node.has-issue { border-left: 3px solid var(--warn); }
  .node.has-error { border-left: 3px solid var(--danger); }

  /* Common */
  .badge {
    display: inline-flex; align-items: center; gap: 4px; font-size: 11.5px;
    padding: 2px 7px; border-radius: 5px; border: 1px solid var(--border);
    background: var(--panel-2); color: var(--text); margin: 2px 3px 2px 0;
  }
  .badge.click { cursor: pointer; }
  .badge.click:hover { border-color: var(--accent); }
  .badge.up { border-color: color-mix(in srgb, var(--up) 60%, var(--border)); color: var(--up); }
  .badge.down { border-color: color-mix(in srgb, var(--down) 60%, var(--border)); color: var(--down); }
  .badge.ok { border-color: color-mix(in srgb, var(--ok) 55%, var(--border)); color: var(--ok); }
  .badge.warn { border-color: color-mix(in srgb, var(--warn) 60%, var(--border)); color: var(--warn); }
  .badge.danger { border-color: color-mix(in srgb, var(--danger) 65%, var(--border)); color: var(--danger); }
  table { width: 100%; border-collapse: collapse; font-size: 12.5px; }
  th, td { text-align: left; padding: 7px 8px; border-bottom: 1px solid var(--border); vertical-align: top; }
  th { color: var(--muted); font-weight: 600; font-size: 12px; }
  tr:hover td { background: var(--panel-2); }
  code { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 12px; }
  a.ide-link { color: var(--accent); text-decoration: none; font-size: 11.5px; margin-left: 6px; }
  a.ide-link:hover { text-decoration: underline; }
  .scatter-wrap { position: relative; overflow-x: auto; }
  .scatter-wrap svg { width: 100%; height: auto; max-height: 430px; display: block; }
  .tooltip {
    position: fixed; pointer-events: none; z-index: 60; display: none;
    background: var(--panel); border: 1px solid var(--accent); border-radius: 7px;
    padding: 7px 10px; font-size: 12px; box-shadow: 0 8px 24px rgba(0,0,0,0.4);
  }
  .bar-row {
    display: grid; grid-template-columns: 185px 1fr 125px; gap: 10px;
    align-items: center; padding: 5px 4px; border-radius: 6px; cursor: pointer;
  }
  .bar-row:hover { background: var(--panel-2); }
  .bar-name { font-size: 12px; font-family: ui-monospace, SFMono-Regular, Consolas, monospace; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .bar-track { height: 9px; background: var(--panel-2); border-radius: 99px; overflow: hidden; border: 1px solid var(--border); }
  .bar-fill { height: 100%; border-radius: 99px; }
  .bar-meta { font-size: 11.5px; color: var(--muted); text-align: right; white-space: nowrap; }
  .sub-tabs { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; }
  .spec-item { border: 1px solid var(--border); border-radius: 8px; padding: 11px 13px; margin-bottom: 10px; background: var(--panel-2); }
  .spec-item ul { margin: 7px 0 0; padding-left: 18px; font-size: 12.5px; }
  .spec-item li { margin-bottom: 4px; }
  .imp-box { margin-top: 6px; padding: 6px 8px; border-radius: 6px; background: var(--panel); border: 1px solid var(--border); font-size: 11.5px; }
  .empty { color: var(--muted); font-size: 12.5px; padding: 8px 0; }
  /* Nav System Map */
  .nav-board {
    position: relative; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 16px; padding: 14px; border: 1px solid var(--border); border-radius: 10px;
    background: radial-gradient(var(--grid) 1px, transparent 1px) 0 0 / 18px 18px;
  }
  @media (max-width: 980px) { .nav-board { grid-template-columns: 1fr; } }
  .nav-board svg.nav-edges { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; overflow: visible; z-index: 1; }
  .zone {
    position: relative; z-index: 2; border: 1px solid var(--border); border-radius: 9px;
    background: color-mix(in srgb, var(--panel) 88%, transparent); padding: 10px;
  }
  .zone.zone-main { grid-column: 1 / -1; }
  .zone-title { font-size: 11.5px; font-weight: 700; color: var(--muted); letter-spacing: .4px; margin-bottom: 8px; display: flex; justify-content: space-between; }
  .zone-grid { display: flex; flex-wrap: wrap; gap: 7px; }
  .sc-pill {
    border: 1px solid var(--border); background: var(--panel-2); color: var(--text);
    border-radius: 7px; padding: 6px 9px; cursor: pointer; text-align: left;
    font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 11.5px;
    transition: opacity .14s, border-color .14s, box-shadow .14s;
  }
  .sc-pill:hover { border-color: var(--accent); }
  .sc-pill .sc-sub { display: block; font-family: sans-serif; font-size: 10px; color: var(--muted); margin-top: 1px; }
  .sc-pill.dim { opacity: 0.28; }
  .sc-pill.selected { border-color: var(--accent); box-shadow: 0 0 0 2px color-mix(in srgb, var(--accent) 45%, transparent); opacity: 1; }
  .sc-pill.in-1 { border-color: var(--up); box-shadow: 0 0 0 1px var(--up); opacity: 1; }
  .sc-pill.out-1 { border-color: var(--down); box-shadow: 0 0 0 1px var(--down); opacity: 1; }
  .sc-pill.orphan { border-left: 3px solid var(--warn); }

  /* Feature Catalog & Module Internals */
  .cat-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 10px; }
  .cat-card {
    border: 1px solid var(--border); border-radius: 9px; background: var(--panel-2);
    padding: 11px 13px; display: flex; flex-direction: column; gap: 6px;
  }
  .cat-card h3 { margin: 0; font-size: 13.5px; display: flex; justify-content: space-between; align-items: center; gap: 6px; }
  .cat-card p { margin: 0; font-size: 12px; color: var(--muted); }
  .pkg-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(230px, 1fr)); gap: 9px; }
  .pkg-box {
    border: 1px solid var(--border); border-radius: 8px; background: var(--panel-2);
    padding: 9px 11px; display: flex; flex-direction: column; gap: 4px;
  }
  .pkg-box-top { display: flex; justify-content: space-between; align-items: center; font-size: 12.5px; font-weight: 700; }

  /* 4-column interactive Repo Spine Flow Board */
  .spine-wrap { overflow-x: auto; padding-bottom: 4px; }
  .spine-board {
    position: relative; display: grid; grid-template-columns: 1.05fr 1fr 1.05fr 0.72fr;
    gap: 36px; min-width: 820px; padding: 14px 12px;
    border: 1px solid var(--border); border-radius: 10px;
    background: radial-gradient(var(--grid) 1px, transparent 1px) 0 0 / 18px 18px;
    overflow: hidden;
  }
  .spine-board svg.spine-edges { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; z-index: 1; }
  .spine-col { position: relative; z-index: 2; display: flex; flex-direction: column; gap: 6px; }
  .spine-col.src-col { justify-content: center; gap: 16px; }
  .spine-col-title { font-size: 11px; font-weight: 700; color: var(--muted); text-align: center; margin-bottom: 4px; letter-spacing: .4px; }
  .sp-node {
    width: 100%; text-align: left; border: 1px solid var(--border); background: var(--panel);
    color: var(--text); border-radius: 7px; padding: 5px 8px; cursor: pointer;
    font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 11px;
    display: flex; justify-content: space-between; align-items: center; gap: 6px;
    transition: opacity .14s, border-color .14s, box-shadow .14s;
  }
  .sp-node:hover { border-color: var(--accent); }
  .sp-node .sp-tag { font-family: sans-serif; font-size: 9.5px; color: var(--muted); white-space: nowrap; }
  .sp-node.src-big { padding: 11px 12px; font-size: 12.5px; font-weight: 700; flex-direction: column; align-items: flex-start; gap: 3px; }
  .sp-node.src-Room { border-left: 4px solid var(--ok); }
  .sp-node.src-DataStore { border-left: 4px solid var(--up); }
  .sp-node.src-Network { border-left: 4px solid var(--danger); }
  .sp-node.src-File { border-left: 4px solid var(--warn); }
  .sp-node.dim { opacity: 0.22; }
  .sp-node.active-main { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 14%, var(--panel)); box-shadow: 0 0 0 2px color-mix(in srgb, var(--accent) 45%, transparent); opacity: 1; }
  .sp-node.active-up { border-color: var(--up); opacity: 1; }
  .sp-node.active-mid { border-color: var(--warn); opacity: 1; }
  .sp-node.active-down { border-color: var(--down); opacity: 1; }
  .spine-detail {
    margin-top: 10px; padding: 9px 12px; border-radius: 8px;
    background: var(--panel-2); border: 1px solid var(--border);
    font-size: 12px; display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px;
  }

  .toast {
    position: fixed; bottom: 18px; right: 18px; background: var(--panel);
    border: 1px solid var(--accent); color: var(--text); padding: 7px 12px;
    border-radius: 7px; font-size: 12.5px; opacity: 0; transition: opacity .2s; pointer-events: none; z-index: 80;
  }
  .toast.show { opacity: 1; }
</style>
</head>
<body>
<header>
  <div class="top-row">
    <div class="brand">
      <h1>Gyro 架构体检台 & 探索器</h1>
      <span id="status-pill" class="status-pill"></span>
      <span id="gen-time" class="meta-note"></span>
    </div>
    <div class="controls">
      <input id="search" type="search" placeholder="搜索功能 / 页面 / 文件 / 类 / 设置 (按 /)" />
      <button class="icon-btn" id="theme-toggle">暗/亮</button>
    </div>
  </div>
  <nav>
    <button class="tab active" data-tab="alerts">1. 警报总览<span class="cnt" id="cnt-alerts"></span></button>
    <button class="tab" data-tab="navmap">2. 导航系统图</button>
    <button class="tab" data-tab="explorer">3. 顺藤摸瓜</button>
    <button class="tab" data-tab="deps">4. 依赖体检 & 波及</button>
    <button class="tab" data-tab="hotspots">5. 热区 & 盲区<span class="cnt" id="cnt-hot"></span></button>
    <button class="tab" data-tab="lookup">6. 按需查询</button>
  </nav>
</header>
<main>
  <section class="view active" id="view-alerts"></section>
  <section class="view" id="view-navmap"></section>
  <section class="view" id="view-explorer"></section>
  <section class="view" id="view-deps"></section>
  <section class="view" id="view-hotspots"></section>
  <section class="view" id="view-lookup"></section>
</main>
<div class="tooltip" id="tooltip"></div>
<div class="toast" id="toast">已复制</div>

<script id="gyro-data" type="application/json">__PAYLOAD__</script>
<script>
const DATA = JSON.parse(document.getElementById("gyro-data").textContent);
let activeTab = "alerts";
let selectedMod = ":core:domain";
let edgeMode = "focus"; // focus | trans | issues
let showFoundationEdges = false;
let spineFocus = { col: "repo", id: "DownloadRepository" };
let lookupTab = "docs";
let query = "";

// Explorer state ("follow the wire")
let currentSliceId = ":feature:downloads";
let currentNodePath = null; // null = slice overview, string = focused file
let trail = []; // [{type: 'slice'|'file', id: string, label: string}]

const COLS = [
  { key: "app", title: "入口 App" },
  { key: "feature", title: "Feature 页面" },
  { key: "mid", title: "UI / Domain" },
  { key: "data", title: "Data 枢纽" },
  { key: "infra", title: "Infra / Engine" },
  { key: "foundation", title: "Foundation 叶子" },
];

function esc(s) {
  return String(s).replace(/[&<>"']/g, c => ({ "&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;" }[c]));
}
function toast(msg) {
  const el = document.getElementById("toast");
  el.textContent = msg;
  el.classList.add("show");
  setTimeout(() => el.classList.remove("show"), 1300);
}
function copyText(txt) {
  navigator.clipboard?.writeText(txt).then(() => toast("已复制: " + txt)).catch(() => toast(txt));
}
function matchQ(text) {
  return !query || String(text).toLowerCase().includes(query);
}
function shortMod(p) {
  return p.replace(/^:feature:/, "f:").replace(/^:core:/, "c:");
}
function jumpToMod(mod) {
  selectedMod = mod;
  switchTab("deps");
}
function openSlice(sliceId) {
  currentSliceId = sliceId;
  currentNodePath = null;
  const sl = DATA.slices.find(s => s.id === sliceId);
  trail = [{ type: "slice", id: sliceId, label: sl ? sl.title : sliceId }];
  switchTab("explorer");
  renderExplorer();
}
function openFileNode(path, reset = false) {
  const n = DATA.nodes[path];
  if (!n) { copyText(path); return; }
  currentNodePath = path;
  if (reset) {
    trail = [{ type: "file", id: path, label: n.n.replace(/\\.kt$/, "") }];
  } else {
    const idx = trail.findIndex(x => x.type === "file" && x.id === path);
    if (idx >= 0) trail = trail.slice(0, idx + 1);
    else trail.push({ type: "file", id: path, label: n.n.replace(/\\.kt$/, "") });
  }
  if (activeTab !== "explorer") switchTab("explorer");
  renderExplorer();
  window.scrollTo({ top: 0, behavior: "smooth" });
}
function goBackCrumb() {
  if (trail.length <= 1) return;
  trail.pop();
  const prev = trail[trail.length - 1];
  if (prev.type === "slice") { currentSliceId = prev.id; currentNodePath = null; }
  else { currentNodePath = prev.id; }
  renderExplorer();
}
function jumpCrumb(idx) {
  trail = trail.slice(0, idx + 1);
  const item = trail[idx];
  if (item.type === "slice") { currentSliceId = item.id; currentNodePath = null; }
  else { currentNodePath = item.id; }
  renderExplorer();
}

function renderFileChip(path, extraClass = "", note = "") {
  const n = DATA.nodes[path];
  if (!n) return "";
  const isHot = n.l >= 600 && n.c >= 4;
  return `
    <button class="file-chip ${extraClass} ${isHot ? 'hot' : ''}" onclick="openFileNode('${esc(path)}')">
      <div class="file-chip-top">
        <span class="file-chip-name">${esc(n.n)}</span>
        <span class="kind-pill ${esc(n.k)}">${esc(n.k)}</span>
      </div>
      <div class="file-chip-sub">
        <span>${esc(shortMod(n.m))}</span>
        <span>${n.l} 行</span>
        ${n.c ? `<span>${n.c} 改</span>` : ""}
        ${n.t.length ? `<span style="color:var(--ok)">✓ ${n.t.length} 测</span>` : ""}
        ${note ? `<span style="color:var(--down)">${esc(note)}</span>` : ""}
      </div>
    </button>
  `;
}

function renderHeaderStatus() {
  const st = DATA.status;
  const pill = document.getElementById("status-pill");
  if (st.errors > 0) {
    pill.className = "status-pill error";
    pill.textContent = `${st.errors} 硬性异常 · ${st.warns} 提醒`;
  } else if (st.warns > 0 || st.fireFiles > 0) {
    pill.className = "status-pill warn";
    pill.textContent = `无硬性异常 · ${st.warns} 架构提醒 · ${st.fireFiles} 着火文件`;
  } else {
    pill.className = "status-pill ok";
    pill.textContent = "全部绿灯";
  }
  const churnNote = DATA.jjOk ? `基于近 ${DATA.commitWindow} 次 jj 提交` : "未检测到 jj 历史";
  document.getElementById("gen-time").textContent = `${DATA.generatedAt} · ${churnNote}`;

  const cAlerts = document.getElementById("cnt-alerts");
  const alertTotal = st.errors + st.warns;
  cAlerts.textContent = alertTotal;
  cAlerts.className = "cnt " + (st.errors ? "err" : alertTotal ? "" : "ok");

  const cHot = document.getElementById("cnt-hot");
  cHot.textContent = st.fireFiles;
  cHot.className = "cnt " + (st.fireFiles ? "" : "ok");
}

function renderAlerts() {
  const a = DATA.audit;
  const st = DATA.status;
  const lights = [
    { cls: a.cycles ? "error" : "ok", label: "模块循环依赖", val: a.cycles === 0 ? "0 · 通过" : `${a.cycles} 处`, sub: a.cycles ? "必须拆解" : "无环 DAG", go: () => { edgeMode = "issues"; switchTab("deps"); } },
    { cls: a.featureToFeature ? "error" : "ok", label: "Feature 横向耦合", val: a.featureToFeature === 0 ? "0 · 通过" : `${a.featureToFeature} 条`, sub: a.featureToFeature ? "feature 互依" : "Feature 相互隔离", go: () => { edgeMode = "issues"; switchTab("deps"); } },
    { cls: a.featureToInfra ? "error" : "ok", label: "越级直连 Infra", val: a.featureToInfra === 0 ? "0 · 通过" : `${a.featureToInfra} 条`, sub: "Feature → DB/DS/Net/Engine", go: () => { edgeMode = "issues"; switchTab("deps"); } },
    { cls: (a.uiLogic + a.domainInfra + a.apiLeaks) ? "warn" : "ok", label: "可疑接线组合", val: `${a.uiLogic + a.domainInfra + a.apiLeaks} 条`, sub: `UI→逻辑 ${a.uiLogic} · Domain→Infra ${a.domainInfra} · api泄漏 ${a.apiLeaks}`, go: () => { edgeMode = "issues"; switchTab("deps"); } },
    { cls: a.hubs ? "warn" : "ok", label: "高扇入枢纽节点", val: `${a.hubs} 个`, sub: `${a.featureToDataCount}/${a.featureTotal} 个 Feature 直连 :core:data`, go: () => jumpToMod(":core:data") },
    { cls: st.fireFiles ? "warn" : "ok", label: "着火热点文件", val: `${st.fireFiles} 个`, sub: "LOC ≥ 600 且近期改动 ≥ 4 次", go: () => switchTab("hotspots") },
    { cls: st.zeroTestMods ? "error" : "ok", label: "零测试模块盲区", val: st.zeroTestMods === 0 ? "0 · 通过" : `${st.zeroTestMods} 个`, sub: "主代码 ≥ 200 行且无单测", go: () => switchTab("hotspots") },
    { cls: st.missingRefs ? "error" : st.openTodos ? "warn" : "ok", label: "文档漂移 / 待办", val: st.missingRefs ? `失链 ${st.missingRefs}` : `待办 ${st.openTodos}`, sub: st.missingRefs ? "含失效路径" : "全部决策路径有效", go: () => { lookupTab = "docs"; switchTab("lookup"); } },
  ];

  const findings = DATA.findings.filter(f => matchQ(f.title + " " + f.detail + " " + f.rule));
  const actionFindings = findings.filter(f => f.severity !== "info");
  const infoFindings = findings.filter(f => f.severity === "info");

  document.getElementById("view-alerts").innerHTML = `
    <div class="card">
      <h2>全局健康灯 <small>点击卡片直达对应图层</small></h2>
      <div class="lights" id="lights-grid"></div>
    </div>
    <div class="card">
      <h2>App 核心功能归属目录（${(DATA.catalog || []).length}） <small>来源于 docs/features/catalog.json · 自动校验模块/页面/文档引用</small></h2>
      <div class="cat-grid">
        ${(DATA.catalog || []).filter(c => matchQ(c.name + " " + c.summary + " " + c.capabilities.join(" ") + " " + c.ownerModules.join(" "))).map(c => `
          <div class="cat-card">
            <h3>
              <span>${esc(c.name)}</span>
              ${c.missing && c.missing.length ? `<span class="badge danger">失效 ${c.missing.length}</span>` : c.spec ? `<span class="badge ok">有决策</span>` : ""}
            </h3>
            <p>${esc(c.summary)}</p>
            <div>${(c.capabilities || []).map(cap => `<span class="badge">${esc(cap)}</span>`).join("")}</div>
            <div style="margin-top:2px;font-size:11px;color:var(--muted)">归属模块：</div>
            <div>${(c.ownerModules || []).map(m => m.startsWith(":") ? `<span class="badge click down" onclick="jumpToMod('${esc(m)}')">${esc(shortMod(m))}</span>` : `<span class="badge warn">${esc(m)}</span>`).join("")}</div>
            <div style="font-size:11px;color:var(--muted)">入口页面：${(c.screens || []).map(sc => `<a class="ide-link" style="margin-left:4px;cursor:pointer" onclick="selectedScreen='${esc(sc)}';switchTab('navmap')">${esc(sc)}</a>`).join("")}</div>
          </div>
        `).join("")}
      </div>
    </div>
    <div class="grid-2">
      <div class="card">
        <h2>需要关注的架构信号（${actionFindings.length}） <small>直接展示引了什么类</small></h2>
        ${actionFindings.map(f => `
          <div class="finding" onclick="jumpToMod('${esc(f.from)}')">
            <span class="sev ${f.severity}">${f.severity === 'error' ? '异常' : '提醒'}</span>
            <div class="finding-body">
              <div class="finding-title"><code>${esc(f.title)}</code></div>
              <div class="finding-detail">${esc(f.detail)}</div>
              ${f.imports && f.imports.length ? `
                <div class="imp-box" onclick="event.stopPropagation()">
                  ${f.imports.slice(0, 6).map(im => `
                    <div style="margin:2px 0">
                      <code>${esc(im.sym.replace(/^dev\\.gyro\\./, ""))}</code>
                      <span style="color:var(--muted)">←</span>
                      ${im.files.slice(0, 2).map(fp => `<a class="ide-link" style="margin-left:3px;cursor:pointer" onclick="openFileNode('${esc(fp)}', true)">${esc(fp.split('/').pop())}</a>`).join("")}
                      ${im.files.length > 2 ? `<span style="color:var(--muted)">+${im.files.length - 2}</span>` : ""}
                    </div>
                  `).join("")}
                  ${f.imports.length > 6 ? `<div style="color:var(--muted)">… 共 ${f.imports.length} 个跨边界 import</div>` : ""}
                </div>
              ` : ""}
            </div>
          </div>
        `).join("") || '<div class="empty">没有任何异常或提醒。</div>'}
        ${infoFindings.length ? `
          <details style="margin-top:10px">
            <summary style="cursor:pointer;font-size:12px;color:var(--muted)">查看 ${infoFindings.length} 条已知务实妥协（Info）</summary>
            ${infoFindings.map(f => `
              <div class="finding" onclick="jumpToMod('${esc(f.from)}')">
                <span class="sev info">说明</span>
                <div class="finding-body">
                  <div class="finding-title"><code>${esc(f.title)}</code></div>
                  <div class="finding-detail">${esc(f.detail)}</div>
                </div>
              </div>
            `).join("")}
          </details>
        ` : ""}
      </div>
      <div class="card">
        <h2>最该留意的着火文件 Top 6 <small>点一下直接跳进顺藤摸瓜</small></h2>
        ${DATA.fireFiles.slice(0, 6).filter(f => matchQ(f.path)).map(f => `
          <div class="finding" onclick="openFileNode('${esc(f.path)}', true)">
            <span class="sev ${f.loc >= 1000 && f.churn >= 8 ? 'error' : 'warn'}">${f.churn} 次</span>
            <div class="finding-body">
              <div class="finding-title"><code>${esc(f.name)}</code> <span class="badge">${f.loc} 行</span><a class="ide-link" href="vscode://file/${esc(f.abs)}" onclick="event.stopPropagation()">VS Code</a></div>
              <div class="finding-detail">${esc(f.path)}</div>
            </div>
          </div>
        `).join("") || '<div class="empty">近期没有又大又常改的着火文件。</div>'}
      </div>
    </div>
  `;
  const grid = document.getElementById("lights-grid");
  lights.forEach(item => {
    const div = document.createElement("div");
    div.className = `light ${item.cls}`;
    div.innerHTML = `<div class="light-top"><span>${esc(item.label)}</span></div><div class="light-val">${esc(item.val)}</div><div class="light-sub">${esc(item.sub)}</div>`;
    div.addEventListener("click", item.go);
    grid.appendChild(div);
  });
}

function renderExplorer() {
  if (!trail.length) {
    const sl = DATA.slices.find(s => s.id === currentSliceId) || DATA.slices[0];
    if (sl) trail = [{ type: "slice", id: sl.id, label: sl.title }];
  }
  const sideHtml = `
    <div class="sidebar">
      <div class="side-title">功能模块入口</div>
      ${DATA.slices.filter(s => s.kind === "feature").map(s => `
        <button class="slice-btn ${!currentNodePath && currentSliceId === s.id ? 'active' : ''}" onclick="openSlice('${esc(s.id)}')">
          <strong>🧩 ${esc(s.title)}</strong>
          <span>${esc(s.subtitle)}</span>
        </button>
      `).join("")}
      <div class="side-title" style="margin-top:10px">跨模块专题（决策）</div>
      ${DATA.slices.filter(s => s.kind === "spec").map(s => `
        <button class="slice-btn ${!currentNodePath && currentSliceId === s.id ? 'active' : ''}" onclick="openSlice('${esc(s.id)}')">
          <strong>📖 ${esc(s.title)}</strong>
          <span>${esc(s.subtitle)}</span>
        </button>
      `).join("")}
      ${query ? `
        <div class="side-title" style="margin-top:10px">搜索直达文件</div>
        ${Object.entries(DATA.nodes).filter(([p, n]) => matchQ(p + " " + n.s.join(" "))).slice(0, 12).map(([p, n]) => `
          <button class="slice-btn ${currentNodePath === p ? 'active' : ''}" onclick="openFileNode('${esc(p)}', true)">
            <strong>${esc(n.n)}</strong>
            <span>${esc(shortMod(n.m))} · ${n.l} 行</span>
          </button>
        `).join("")}
      ` : ""}
    </div>
  `;

  const crumbsHtml = `
    <div class="crumbs">
      <button class="icon-btn" onclick="goBackCrumb()" ${trail.length <= 1 ? "disabled style='opacity:.4'" : ""}>← 后退</button>
      ${trail.map((tr, i) => `
        ${i > 0 ? '<span style="color:var(--muted)">›</span>' : ""}
        <button class="crumb ${i === trail.length - 1 ? 'current' : ''}" onclick="jumpCrumb(${i})">${esc(tr.label)}</button>
      `).join("")}
      <span style="margin-left:auto;font-size:11.5px;color:var(--muted)">点任意卡片继续顺藤摸瓜</span>
    </div>
  `;

  let contentHtml = "";
  if (currentNodePath && DATA.nodes[currentNodePath]) {
    const p = currentNodePath;
    const n = DATA.nodes[p];
    const isHot = n.l >= 600 && n.c >= 4;
    const relSpecs = DATA.specs.filter(sp => sp.refs.includes(p));
    const relTables = DATA.tables.filter(t => t.file === p);
    contentHtml = `
      <div class="hop-grid">
        <div class="card">
          <h2>← 谁依赖/调用它（${n.in.length}）</h2>
          ${n.in.map(fp => renderFileChip(fp)).join("") || '<div class="empty">无已知入边（可能是入口 / DI / 顶层 Screen）</div>'}
          ${n.iface.length ? `
            <div style="margin-top:10px;border-top:1px solid var(--border);padding-top:8px">
              <div style="font-size:11.5px;color:var(--down);font-weight:700;margin-bottom:4px">实现的接口：</div>
              ${n.iface.map(fp => renderFileChip(fp, "impl")).join("")}
            </div>
          ` : ""}
        </div>

        <div class="focus-box">
          <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:6px">
            <span class="kind-pill ${esc(n.k)}">${esc(n.k)}</span>
            <div>
              <button class="icon-btn" onclick="copyText('${esc(p)}')">复制路径</button>
              <a class="icon-btn" style="text-decoration:none" href="vscode://file/${esc(n.a)}">VS Code</a>
            </div>
          </div>
          <div class="focus-title">${esc(n.n)}</div>
          <div style="font-size:11.5px;color:var(--muted);margin:4px 0 10px;word-break:break-all">${esc(p)}</div>
          <div>
            <span class="badge click" onclick="jumpToMod('${esc(n.m)}')">模块 ${esc(n.m)}</span>
            <span class="badge ${isHot ? 'danger' : ''}">${n.l} 行</span>
            <span class="badge ${n.c >= 4 ? 'warn' : ''}">近改 ${n.c} 次</span>
            ${n.t.length ? `<span class="badge ok">单测 ${n.t.length}</span>` : '<span class="badge">无同名 *Test.kt</span>'}
          </div>
          ${n.s.length ? `<div style="margin-top:10px;font-size:12px"><strong>主要符号：</strong> ${n.s.map(sym => `<span class="badge"><code>${esc(sym)}</code></span>`).join("")}</div>` : ""}
          ${n.act && n.act.length ? `<div style="margin-top:10px;border-top:1px solid var(--border);padding-top:8px;font-size:12px"><strong>可触发动作（ViewModel 公开方法，${n.act.length}）：</strong><div style="margin-top:4px">${n.act.map(a => `<span class="badge"><code>${esc(a)}()</code></span>`).join("")}</div></div>` : ""}
          ${n.impl.length ? `
            <div style="margin-top:12px;border-top:1px solid var(--border);padding-top:8px">
              <div style="font-size:12px;color:var(--down);font-weight:700;margin-bottom:4px">↓ 具体实现（点进去继续摸）：</div>
              ${n.impl.map(fp => renderFileChip(fp, "impl")).join("")}
            </div>
          ` : ""}
          ${n.t.length ? `
            <div style="margin-top:10px;border-top:1px solid var(--border);padding-top:8px">
              <div style="font-size:12px;color:var(--ok);font-weight:700;margin-bottom:4px">对应测试：</div>
              ${n.t.map(tp => `<div class="badge click ok" onclick="copyText('${esc(tp)}')"><code>${esc(tp.split('/').pop())}</code></div>`).join("")}
            </div>
          ` : ""}
          ${relTables.length ? `
            <div style="margin-top:10px;border-top:1px solid var(--border);padding-top:8px">
              <div style="font-size:12px;font-weight:700;margin-bottom:4px">Room 表：</div>
              ${relTables.map(t => `<div style="font-size:12px"><code>${esc(t.table)}</code> · ${t.columns.map(c => `<span class="badge"><code>${esc(c)}</code></span>`).join("")}</div>`).join("")}
            </div>
          ` : ""}
          ${relSpecs.length ? `
            <div style="margin-top:10px;border-top:1px solid var(--border);padding-top:8px">
              <div style="font-size:12px;font-weight:700;margin-bottom:4px">相关决策记录：</div>
              ${relSpecs.map(sp => `<button class="badge click ok" onclick="lookupTab='docs';switchTab('lookup')">📖 ${esc(sp.title)}</button>`).join("")}
            </div>
          ` : ""}
        </div>

        <div class="card">
          <h2>它依赖/调用谁（${n.out.length}） →</h2>
          ${n.out.map(fp => renderFileChip(fp)).join("") || '<div class="empty">无内部 Kotlin 依赖（叶子文件）</div>'}
        </div>
      </div>
    `;
  } else {
    const sl = DATA.slices.find(s => s.id === currentSliceId) || DATA.slices[0];
    if (sl) {
      const slSpecs = DATA.specs.filter(sp => sl.specs.includes(sp.file));
      const slTodos = DATA.todos.filter(t => sl.todos.includes(t.file));
      const slTables = DATA.tables.filter(t => sl.tables.includes(t.table));
      contentHtml = `
        <div class="card">
          <h2>
            <span>${sl.kind === 'spec' ? '📖' : '🧩'} ${esc(sl.title)} <small>${esc(sl.id)}</small></span>
            ${sl.id.startsWith(":") ? `<button class="icon-btn" onclick="jumpToMod('${esc(sl.id)}')">查看模块依赖波及</button>` : ""}
          </h2>
          <div style="margin-bottom:8px">
            ${sl.routes.map(r => `<span class="badge">路由 <code>${esc(r)}</code></span>`).join("")}
            ${sl.components.map(c => `<span class="badge warn">后台 <code>${esc(c)}</code></span>`).join("")}
            ${slTables.map(t => `<span class="badge click ok" onclick="openFileNode('${esc(t.file)}')">表 <code>${esc(t.table)}</code></span>`).join("")}
            ${sl.settings.map(st => `<span class="badge click" onclick="document.getElementById('search').value='${esc(st)}';query='${esc(st.toLowerCase())}';lookupTab='settings';switchTab('lookup')">设置 <code>${esc(st)}</code></span>`).join("")}
          </div>
          ${(() => {
            const vmActs = [];
            const seen = new Set();
            (sl.entries || []).forEach(fp => {
              const nd = DATA.nodes[fp];
              if (nd && nd.act) nd.act.forEach(a => { if (!seen.has(a)) { seen.add(a); vmActs.push(a); } });
            });
            return vmActs.length ? `<div style="margin:6px 0 8px;font-size:12px"><span style="color:var(--muted)">本功能公开操作（ViewModel）：</span>${vmActs.slice(0, 16).map(a => `<span class="badge"><code>${esc(a)}()</code></span>`).join("")}${vmActs.length > 16 ? `<span class="badge">+${vmActs.length - 16}</span>` : ""}</div>` : "";
          })()}
          ${slSpecs.map(sp => `
            <div class="spec-item" style="margin:8px 0 0">
              <div style="display:flex;justify-content:space-between;align-items:center;gap:8px">
                <strong>📖 ${esc(sp.title)}</strong>
                <span class="badge ${sp.missing.length ? 'danger' : 'ok'}">${sp.missing.length ? '失效 ' + sp.missing.length : '✓ 路径有效'}</span>
              </div>
              <ul>${sp.highlights.slice(0, 5).map(h => `<li>${esc(h)}</li>`).join("")}</ul>
            </div>
          `).join("")}
          ${slTodos.map(t => t.openItems.length ? `
            <div class="spec-item" style="margin:8px 0 0">
              <strong>待办（${esc(t.name)} · 剩余 ${t.openItems.length}）</strong>
              <ul>${t.openItems.slice(0, 5).map(i => `<li>${esc(i)}</li>`).join("")}</ul>
            </div>
          ` : "").join("")}
        </div>

        <div class="grid-3">
          <div class="card">
            <h2>1. 页面入口（${sl.entries.length}）</h2>
            ${sl.entries.filter(f => matchQ(f)).map(f => renderFileChip(f)).join("") || '<div class="empty">无</div>'}
            ${sl.uiParts.length ? `
              <h2 style="margin-top:12px">页内组件（${sl.uiParts.length}）</h2>
              ${sl.uiParts.filter(f => matchQ(f)).slice(0, 12).map(f => renderFileChip(f)).join("")}
            ` : ""}
          </div>
          <div class="card">
            <h2>2. 仓库 & 实现（${sl.repos.length}）</h2>
            ${sl.repos.filter(f => matchQ(f)).map(f => renderFileChip(f, DATA.nodes[f].k === 'RepoImpl' ? 'impl' : '')).join("") || '<div class="empty">无</div>'}
            ${sl.logic.length ? `
              <h2 style="margin-top:12px">用例 / 引擎（${sl.logic.length}）</h2>
              ${sl.logic.filter(f => matchQ(f)).slice(0, 12).map(f => renderFileChip(f)).join("")}
            ` : ""}
          </div>
          <div class="card">
            <h2>3. DAO / 实体（${sl.data.length}）</h2>
            ${sl.data.filter(f => matchQ(f)).map(f => renderFileChip(f)).join("") || '<div class="empty">无直接关联表</div>'}
            ${sl.hot.length ? `
              <h2 style="margin-top:12px">本功能最热文件</h2>
              ${sl.hot.map(f => renderFileChip(f)).join("")}
            ` : ""}
          </div>
        </div>
      `;
    }
  }

  document.getElementById("view-explorer").innerHTML = `<div class="explorer">${sideHtml}<div>${crumbsHtml}${contentHtml}</div></div>`;
}

function renderDeps() {
  const mods = DATA.modules;
  const modMap = Object.fromEntries(mods.map(m => [m.path, m]));
  const current = modMap[selectedMod] || mods[0];
  if (!current) return;

  const issueByMod = {};
  DATA.findings.forEach(f => {
    if (f.severity === "info") return;
    if (!issueByMod[f.from]) issueByMod[f.from] = f.severity;
    else if (f.severity === "error") issueByMod[f.from] = "error";
  });

  const upDist = current.transUpDist || {};
  const downDist = current.transDownDist || {};

  const colsHtml = COLS.map(col => {
    const items = mods.filter(m => m.col === col.key);
    if (!items.length) return "";
    return `
      <div class="layer-row ${col.key === 'foundation' ? 'foundation-row' : ''}">
        <div class="layer-label">${esc(col.title)}</div>
        <div class="layer-nodes">
          ${items.map(m => {
            const isSel = m.path === current.path;
            const ud = upDist[m.path];
            const dd = downDist[m.path];
            const cls = ["node"];
            if (isSel) cls.push("selected");
            else if (ud === 1) cls.push("up-1");
            else if (ud > 1) cls.push("up-n");
            else if (dd === 1) cls.push("down-1");
            else if (dd > 1) cls.push("down-n");
            else cls.push("dim");
            if (m.isHub) cls.push("hub");
            if (issueByMod[m.path] === "error") cls.push("has-error");
            else if (issueByMod[m.path] === "warn") cls.push("has-issue");
            const tag = isSel ? "当前" : ud === 1 ? "↑直接影响" : ud > 1 ? `↑${ud}跳波及` : dd === 1 ? "↓直接依赖" : dd > 1 ? `↓${dd}跳依赖` : "";
            return `
              <button class="${cls.join(" ")}" data-mod="${esc(m.path)}" onclick="selectedMod='${esc(m.path)}';renderDeps()">
                <div class="node-name"><span>${esc(shortMod(m.path))}</span></div>
                <div class="node-meta">
                  <span>↑${m.revDeps.length} · ↓${m.deps.length}</span>
                  ${tag ? `<span style="color:var(${ud ? '--up' : dd ? '--down' : '--accent'});font-weight:700">${tag}</span>` : ""}
                </div>
              </button>
            `;
          }).join("")}
        </div>
      </div>
    `;
  }).join("");

  const outgoingIssues = DATA.findings.filter(f => f.from === current.path || f.to === current.path);
  const directUp = current.revDeps;
  const indirectUp = current.transUp.filter(u => !directUp.includes(u));
  const directDown = current.deps;
  const indirectDown = current.transDown.filter(d => !directDown.includes(d));

  document.getElementById("view-deps").innerHTML = `
    <div class="card">
      <div class="board-toolbar">
        <button class="seg-btn ${edgeMode === 'focus' ? 'active' : ''}" onclick="edgeMode='focus';renderDeps()">直连 + 异常（清爽）</button>
        <button class="seg-btn ${edgeMode === 'trans' ? 'active' : ''}" onclick="edgeMode='trans';renderDeps()">含传递虚线</button>
        <button class="seg-btn ${edgeMode === 'issues' ? 'active' : ''}" onclick="edgeMode='issues';renderDeps()">只看异常边</button>
        <label style="font-size:12px;color:var(--muted);display:flex;align-items:center;gap:5px;cursor:pointer;margin-left:6px">
          <input type="checkbox" ${showFoundationEdges ? 'checked' : ''} onchange="showFoundationEdges=this.checked;drawEdges()" />
          显示底座连线
        </label>
        ${current.path.startsWith(":feature:") ? `<button class="icon-btn" onclick="openSlice('${esc(current.path)}')">🧩 顺藤摸瓜看此功能</button>` : ""}
        <button class="icon-btn" onclick="selectedMod=':core:data';renderDeps();setTimeout(()=>document.getElementById('repo-spine')?.scrollIntoView({behavior:'smooth'}),60)">📊 查看 ${(DATA.repoSpine || []).length} 个 Repo 数据链路</button>
        <div class="legend">
          <span><i class="dot" style="background:var(--up)"></i>上游调用方</span>
          <span><i class="dot" style="background:var(--down)"></i>下游被依赖</span>
          <span><i class="dot" style="background:var(--warn)"></i>可疑接线</span>
        </div>
      </div>
      <div class="board-scroll">
        <div class="board" id="wiring-board">
          <svg class="edges" id="wiring-edges"></svg>
          ${colsHtml}
        </div>
      </div>
    </div>
    <div class="grid-2">
      <div class="card">
        <h2><code>${esc(current.path)}</code> 体检详情 <small>${current.files} 文件 · ${current.loc.toLocaleString()} 行 · ${current.tests} 测试 (${current.testRatio}%)</small></h2>
        <div style="margin-bottom:8px">
          <div style="font-size:12px;font-weight:600;margin-bottom:3px">它直接依赖（${directDown.length}） · 区分 api / impl：</div>
          ${current.apiDeps.map(d => `<span class="badge click warn" onclick="selectedMod='${esc(d)}';renderDeps()">api → ${esc(d)}</span>`).join("")}
          ${current.implDeps.map(d => `<span class="badge click down" onclick="selectedMod='${esc(d)}';renderDeps()">impl → ${esc(d)}</span>`).join("")}
          ${!directDown.length ? '<span class="badge ok">叶子模块（无下游依赖）</span>' : ""}
        </div>
        ${indirectDown.length ? `
          <div style="margin-bottom:8px">
            <div style="font-size:12px;color:var(--muted);margin-bottom:3px">传递下游（+${indirectDown.length}）：</div>
            ${indirectDown.map(d => `<span class="badge click" onclick="selectedMod='${esc(d)}';renderDeps()">${esc(d)}</span>`).join("")}
          </div>
        ` : ""}
        ${outgoingIssues.length ? `
          <div style="margin-top:10px;border-top:1px solid var(--border);padding-top:8px">
            <div style="font-size:12px;font-weight:600;margin-bottom:4px">相关体检记录 & 具体跨边界 import：</div>
            ${outgoingIssues.map(f => `
              <div style="font-size:12px;margin:6px 0">
                <span class="sev ${f.severity}">${f.severity === 'error' ? '异常' : f.severity === 'warn' ? '提醒' : '说明'}</span>
                <code>${esc(f.title)}</code> — ${esc(f.detail)}
                ${f.imports && f.imports.length ? `
                  <div class="imp-box">
                    ${f.imports.slice(0, 10).map(im => `
                      <div style="margin:2px 0">
                        <code>${esc(im.sym.replace(/^dev\\.gyro\\./, ""))}</code>
                        <span style="color:var(--muted)">←</span>
                        ${im.files.map(fp => `<a class="ide-link" style="cursor:pointer" onclick="openFileNode('${esc(fp)}', true)">${esc(fp.split('/').pop())}</a>`).join("")}
                      </div>
                    `).join("")}
                    ${f.imports.length > 10 ? `<div style="color:var(--muted)">… 共 ${f.imports.length} 条</div>` : ""}
                  </div>
                ` : ""}
              </div>
            `).join("")}
          </div>
        ` : '<div style="margin-top:10px;font-size:12px;color:var(--ok)">✓ 此模块当前无架构告警</div>'}
      </div>
      <div class="card">
        <h2>改动波及半径 <small>动它可能影响 ${current.transUp.length} 个模块</small></h2>
        <div style="margin-bottom:10px">
          <div style="font-size:12px;font-weight:600;margin-bottom:4px">直接波及（1 跳，${directUp.length}）：</div>
          ${directUp.map(u => `<span class="badge click up" onclick="selectedMod='${esc(u)}';renderDeps()">${esc(u)}</span>`).join("") || '<span class="badge ok">顶层/叶子，无人依赖它</span>'}
        </div>
        <div>
          <div style="font-size:12px;font-weight:600;margin-bottom:4px">间接波及（2+ 跳传递，${indirectUp.length}）：</div>
          ${indirectUp.map(u => `<span class="badge click" style="border-style:dashed;color:var(--up)" onclick="selectedMod='${esc(u)}';renderDeps()">${esc(u)}</span>`).join("") || '<span class="badge">无额外间接波及</span>'}
        </div>
      </div>
    </div>
    ${(() => {
      const info = (DATA.moduleInternals || {})[current.path];
      if (!info) return "";
      const subs = info.subpackages || [];
      const pubs = info.publicSurface || [];
      return `
        <div class="grid-2">
          <div class="card">
            <h2>打开黑盒子：内部产线（${subs.length} 个子包） <small>点文件直接进顺藤摸瓜</small></h2>
            <div class="pkg-grid">
              ${subs.map(sp => `
                <div class="pkg-box">
                  <div class="pkg-box-top">
                    <code>${esc(sp.name)}/</code>
                    <span class="badge" style="margin:0">${sp.count} 文件 · ${sp.loc} 行</span>
                  </div>
                  <div style="font-size:11px;color:var(--muted)">${sp.tests} 测 · 近改 ${sp.churn} 次</div>
                  <div>${sp.files.map(fp => {
                    const nd = DATA.nodes[fp];
                    return nd ? `<span class="badge click" onclick="openFileNode('${esc(fp)}', true)">${esc(nd.n.replace(/\\.kt$/, ''))}</span>` : "";
                  }).join("")}</div>
                </div>
              `).join("") || '<div class="empty">无 Kotlin 子包</div>'}
            </div>
          </div>
          <div class="card">
            <h2>真实对外暴露面（被其他模块引用 Top ${pubs.length}） <small>一眼看清真正被外部依赖的类</small></h2>
            ${pubs.length ? `
              <table><thead><tr><th>符号</th><th>引用方</th></tr></thead><tbody>
                ${pubs.map(pb => `
                  <tr ${pb.target ? `onclick="openFileNode('${esc(pb.target)}', true)" style="cursor:pointer"` : ""}>
                    <td><code>${esc(pb.simple)}</code><div style="font-size:10.5px;color:var(--muted)">${esc(pb.sym)}</div></td>
                    <td><span class="badge up">${pb.modCount} 模块 · ${pb.fileCount} 文件</span><div>${pb.mods.map(m => `<span class="badge" style="font-size:10.5px">${esc(shortMod(m))}</span>`).join("")}</div></td>
                  </tr>
                `).join("")}
              </tbody></table>
            ` : '<div class="empty">当前未被其他模块直接 import（可能是入口 / 叶子模块）</div>'}
          </div>
        </div>
      `;
    })()}
    ${current.path === ":core:data" && (DATA.repoSpine || []).length ? renderSpineSectionHtml() : ""}
  `;
  requestAnimationFrame(() => {
    drawEdges();
    if (current.path === ":core:data") drawSpineEdges();
  });
}

function _buildSpineGraph() {
  const repos = DATA.repoSpine || [];
  const vmMap = new Map();
  const ucMap = new Map();
  const srcMap = new Map();
  const edges = []; // { fromCol, fromId, toCol, toId, kind: 'direct'|'uc'|'src' }

  const srcOrder = ["Room", "DataStore", "Network", "File/Sys"];
  const srcCount = {};
  repos.forEach(r => {
    r.vmsDirect.forEach(v => {
      vmMap.set(v.name, { id: v.name, label: v.name.replace(/ViewModel$/, "VM"), file: v.file });
      edges.push({ fromCol: "vm", fromId: v.name, toCol: "repo", toId: r.name, kind: "direct" });
    });
    r.vmsViaUc.forEach(v => {
      vmMap.set(v.name, { id: v.name, label: v.name.replace(/ViewModel$/, "VM"), file: v.file });
    });
    r.useCases.forEach(u => {
      ucMap.set(u.name, { id: u.name, label: u.name.replace(/UseCase$/, ""), file: u.file });
      edges.push({ fromCol: "uc", fromId: u.name, toCol: "repo", toId: r.name, kind: "uc" });
      // Link ViewModels that import this UseCase
      const uNode = DATA.nodes[u.file];
      if (uNode) {
        uNode.in.forEach(caller => {
          const cn = DATA.nodes[caller];
          if (cn && cn.k === "ViewModel") {
            const vname = cn.n.replace(/\\.kt$/, "");
            vmMap.set(vname, { id: vname, label: vname.replace(/ViewModel$/, "VM"), file: caller });
            edges.push({ fromCol: "vm", fromId: vname, toCol: "uc", toId: u.name, kind: "uc" });
          }
        });
      }
    });
    r.sources.forEach(s => {
      srcCount[s.kind] = (srcCount[s.kind] || 0) + 1;
      srcMap.set(s.kind, { id: s.kind, label: s.kind, count: srcCount[s.kind] });
      edges.push({ fromCol: "repo", fromId: r.name, toCol: "src", toId: s.kind, kind: "src" });
    });
  });

  // Deduplicate edges
  const seenE = new Set();
  const uniqEdges = edges.filter(e => {
    const k = `${e.fromCol}:${e.fromId}->${e.toCol}:${e.toId}`;
    if (seenE.has(k)) return false;
    seenE.add(k); return true;
  });

  // Sort repos grouped by primary source so curves flow cleanly
  const rank = r => {
    const first = r.sources[0]?.kind || "Z";
    const i = srcOrder.indexOf(first);
    return i >= 0 ? i : 9;
  };
  const sortedRepos = [...repos].sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name));
  const sortedVms = [...vmMap.values()].sort((a, b) => a.label.localeCompare(b.label));
  const sortedUcs = [...ucMap.values()].sort((a, b) => a.label.localeCompare(b.label));
  const sortedSrcs = srcOrder.filter(k => srcMap.has(k)).map(k => srcMap.get(k));

  return { repos: sortedRepos, vms: sortedVms, ucs: sortedUcs, srcs: sortedSrcs, edges: uniqEdges };
}

function _computeActiveSpineSet(g) {
  const act = { vm: new Set(), uc: new Set(), repo: new Set(), src: new Set(), edges: new Set() };
  const { col, id } = spineFocus;
  if (!id) return act;
  const key = (c, i) => `${c}:${i}`;
  act[col].add(id);

  // Build adjacency for forward (col -> right) & backward (col -> left)
  const fwd = new Map();
  const bwd = new Map();
  g.edges.forEach((e, idx) => {
    const fk = key(e.fromCol, e.fromId), tk = key(e.toCol, e.toId);
    if (!fwd.has(fk)) fwd.set(fk, []);
    if (!bwd.has(tk)) bwd.set(tk, []);
    fwd.get(fk).push({ col: e.toCol, id: e.toId, idx });
    bwd.get(tk).push({ col: e.fromCol, id: e.fromId, idx });
  });

  const walk = (adj) => {
    const q = [{ col, id }];
    const vis = new Set([key(col, id)]);
    while (q.length) {
      const cur = q.shift();
      (adj.get(key(cur.col, cur.id)) || []).forEach(nxt => {
        act.edges.add(nxt.idx);
        act[nxt.col].add(nxt.id);
        const nk = key(nxt.col, nxt.id);
        if (!vis.has(nk)) { vis.add(nk); q.push({ col: nxt.col, id: nxt.id }); }
      });
    }
  };
  walk(fwd);
  walk(bwd);
  return act;
}

function focusSpine(col, id) {
  spineFocus = { col, id };
  renderDeps();
  document.getElementById("repo-spine")?.scrollIntoView({ block: "nearest" });
}

function renderSpineSectionHtml() {
  const g = _buildSpineGraph();
  const act = _computeActiveSpineSet(g);
  const f = spineFocus;
  const clsFor = (col, id, extra = "") => {
    if (f.col === col && f.id === id) return `sp-node ${extra} active-main`;
    if (act[col].has(id)) {
      const c = col === "vm" ? "active-up" : col === "uc" ? "active-mid" : "active-down";
      return `sp-node ${extra} ${c}`;
    }
    return `sp-node ${extra} dim`;
  };

  let detailHtml = "";
  if (f.col === "repo") {
    const r = g.repos.find(x => x.name === f.id);
    if (r) {
      detailHtml = `
        <div>
          <strong><code>${esc(r.name)}</code></strong>
          ${r.implName ? ` ↔ <code>${esc(r.implName)}</code>` : ""}
          ${r.implTests ? `<span class="badge ok">✓ ${r.implTests} 测</span>` : ""}
          <span class="badge up">VM ${act.vm.size}</span>
          <span class="badge warn">UC ${r.useCases.length}</span>
          ${r.sources.map(s => `<span class="badge">${esc(s.kind)}: ${esc(s.detail)}</span>`).join("")}
        </div>
        <div>
          <button class="icon-btn" onclick="openFileNode('${esc(r.file)}', true)">摸接口</button>
          ${r.impl ? `<button class="icon-btn" onclick="openFileNode('${esc(r.impl)}', true)">摸实现</button>` : ""}
        </div>
      `;
    }
  } else if (f.col === "vm") {
    const v = g.vms.find(x => x.id === f.id);
    if (v) {
      detailHtml = `
        <div><strong><code>${esc(v.id)}</code></strong> <span class="badge down">关联 ${act.repo.size} 个 Repo</span> <span class="badge">${esc([...act.src].join(" · "))}</span></div>
        <button class="icon-btn" onclick="openFileNode('${esc(v.file)}', true)">🧩 顺藤摸瓜看此 ViewModel</button>
      `;
    }
  } else if (f.col === "uc") {
    const u = g.ucs.find(x => x.id === f.id);
    if (u) {
      detailHtml = `
        <div><strong><code>${esc(u.id)}</code></strong> <span class="badge up">被 ${act.vm.size} VM 用</span> <span class="badge down">调 ${act.repo.size} Repo</span></div>
        <button class="icon-btn" onclick="openFileNode('${esc(u.file)}', true)">🧩 顺藤摸瓜看此 UseCase</button>
      `;
    }
  } else if (f.col === "src") {
    detailHtml = `<div><strong>数据源：<code>${esc(f.id)}</code></strong> <span class="badge down">支撑 ${act.repo.size} 个 Repo</span> <span class="badge up">影响 ${act.vm.size} 个 ViewModel</span></div>`;
  }

  return `
    <div class="card" id="repo-spine">
      <h2>
        <span>数据链路流图：ViewModel → UseCase → Repository → 数据源 <small>点任意节点，只点亮它自己的完整链路</small></span>
        <span class="badge">当前：${esc(f.col.toUpperCase())} · ${esc(f.id)}</span>
      </h2>
      <div class="spine-wrap">
        <div class="spine-board" id="spine-board">
          <svg class="spine-edges" id="spine-edges"></svg>
          <div class="spine-col">
            <div class="spine-col-title">ViewModel (${g.vms.length})</div>
            ${g.vms.map(v => `<button class="${clsFor('vm', v.id)}" data-sp="vm:${esc(v.id)}" onclick="focusSpine('vm','${esc(v.id)}')"><span>${esc(v.label)}</span></button>`).join("")}
          </div>
          <div class="spine-col">
            <div class="spine-col-title">UseCase / 协调器 (${g.ucs.length})</div>
            ${g.ucs.map(u => `<button class="${clsFor('uc', u.id)}" data-sp="uc:${esc(u.id)}" onclick="focusSpine('uc','${esc(u.id)}')"><span>${esc(u.label)}</span></button>`).join("")}
          </div>
          <div class="spine-col">
            <div class="spine-col-title">Repository (${g.repos.length})</div>
            ${g.repos.map(r => `<button class="${clsFor('repo', r.name)}" data-sp="repo:${esc(r.name)}" onclick="focusSpine('repo','${esc(r.name)}')"><span>${esc(r.name.replace(/Repository$/, ''))}</span><span class="sp-tag">${r.implTests ? '✓' + r.implTests : ''}</span></button>`).join("")}
          </div>
          <div class="spine-col src-col">
            <div class="spine-col-title">底层数据源</div>
            ${g.srcs.map(s => `<button class="${clsFor('src', s.id, 'src-big src-' + s.id.replace('/Sys',''))}" data-sp="src:${esc(s.id)}" onclick="focusSpine('src','${esc(s.id)}')"><span>${esc(s.label)}</span><span class="sp-tag">${s.count} 个 Repo</span></button>`).join("")}
          </div>
        </div>
      </div>
      <div class="spine-detail">${detailHtml}</div>
    </div>
  `;
}

function drawSpineEdges() {
  const board = document.getElementById("spine-board");
  const svg = document.getElementById("spine-edges");
  if (!board || !svg) return;
  const g = _buildSpineGraph();
  const act = _computeActiveSpineSet(g);
  const bRect = board.getBoundingClientRect();
  svg.setAttribute("viewBox", `0 0 ${bRect.width} ${bRect.height}`);
  const els = {};
  board.querySelectorAll("[data-sp]").forEach(el => {
    const r = el.getBoundingClientRect();
    els[el.dataset.sp] = {
      lx: r.left - bRect.left, rx: r.right - bRect.left,
      cy: r.top - bRect.top + r.height / 2,
    };
  });
  const defs = `
    <defs>
      <marker id="sp-arr-up" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--up)"/></marker>
      <marker id="sp-arr-warn" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--warn)"/></marker>
      <marker id="sp-arr-down" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5" markerHeight="5" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--down)"/></marker>
    </defs>
  `;
  const paths = [];
  g.edges.forEach((e, idx) => {
    if (!act.edges.has(idx)) return;
    const a = els[`${e.fromCol}:${e.fromId}`];
    const b = els[`${e.toCol}:${e.toId}`];
    if (!a || !b) return;
    const isDirectSkip = e.fromCol === "vm" && e.toCol === "repo";
    const stroke = e.kind === "src" ? "var(--down)" : e.kind === "uc" ? "var(--warn)" : "var(--up)";
    const marker = e.kind === "src" ? "sp-arr-down" : e.kind === "uc" ? "sp-arr-warn" : "sp-arr-up";
    const ctrl = Math.max(36, Math.abs(b.lx - a.rx) * 0.42);
    const d = `M${a.rx.toFixed(1)},${a.cy.toFixed(1)} C${(a.rx + ctrl).toFixed(1)},${a.cy.toFixed(1)} ${(b.lx - ctrl).toFixed(1)},${b.cy.toFixed(1)} ${b.lx.toFixed(1)},${b.cy.toFixed(1)}`;
    paths.push(`<path d="${d}" fill="none" stroke="${stroke}" stroke-width="${isDirectSkip ? 1.6 : 1.9}" stroke-opacity="0.88" ${isDirectSkip ? 'stroke-dasharray="4 3"' : ""} marker-end="url(#${marker})" />`);
  });
  svg.innerHTML = defs + paths.join("");
}

function drawEdges() {
  const board = document.getElementById("wiring-board");
  const svg = document.getElementById("wiring-edges");
  if (!board || !svg) return;
  const bRect = board.getBoundingClientRect();
  svg.setAttribute("viewBox", `0 0 ${bRect.width} ${bRect.height}`);
  const nodeEls = {};
  board.querySelectorAll(".node[data-mod]").forEach(el => {
    const r = el.getBoundingClientRect();
    nodeEls[el.dataset.mod] = {
      top: r.top - bRect.top,
      bottom: r.bottom - bRect.top,
      lx: r.left - bRect.left,
      rx: r.right - bRect.left,
      cx: r.left - bRect.left + r.width / 2,
      cy: r.top - bRect.top + r.height / 2,
    };
  });

  const modMap = Object.fromEntries(DATA.modules.map(m => [m.path, m]));
  const current = modMap[selectedMod];
  const upSet = new Set(current ? [current.path, ...current.transUp] : []);
  const downSet = new Set(current ? [current.path, ...current.transDown] : []);
  const flagged = DATA.audit.flaggedEdges || {};

  const defs = `
    <defs>
      <marker id="arr-up" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--up)"/></marker>
      <marker id="arr-down" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--down)"/></marker>
      <marker id="arr-warn" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--warn)"/></marker>
      <marker id="arr-err" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M0,1 L10,5 L0,9 z" fill="var(--danger)"/></marker>
    </defs>
  `;

  const paths = [];
  DATA.modules.forEach(src => {
    src.deps.forEach(dst => {
      const a = nodeEls[src.path], b = nodeEls[dst];
      if (!a || !b) return;
      const flags = flagged[`${src.path}->${dst}`] || [];
      const severe = flags.find(x => x.severity === "error") ? "error" : flags.find(x => x.severity === "warn") ? "warn" : "";
      const isDirectSel = current && (src.path === current.path || dst === current.path);
      const isFoundationEdge = (modMap[dst] && modMap[dst].col === "foundation") || (modMap[src.path] && modMap[src.path].col === "foundation");
      if (!showFoundationEdges && !severe && isFoundationEdge && (!current || current.col !== "foundation")) return;

      const isUpEdge = current && upSet.has(src.path) && upSet.has(dst);
      const isDownEdge = current && downSet.has(src.path) && downSet.has(dst);

      let show = false, stroke = "var(--muted)", width = 1.2, opacity = 0.25, dash = "", marker = "";
      if (edgeMode === "issues") {
        if (severe) { show = true; stroke = severe === "error" ? "var(--danger)" : "var(--warn)"; marker = severe === "error" ? "arr-err" : "arr-warn"; width = 2.4; opacity = 0.95; }
      } else if (edgeMode === "focus") {
        if (severe) { show = true; stroke = severe === "error" ? "var(--danger)" : "var(--warn)"; marker = severe === "error" ? "arr-err" : "arr-warn"; width = 2.3; opacity = isDirectSel ? 0.95 : 0.8; }
        else if (isDirectSel) {
          show = true;
          const isOut = src.path === current.path;
          stroke = isOut ? "var(--down)" : "var(--up)";
          marker = isOut ? "arr-down" : "arr-up";
          width = 2.0; opacity = 0.9;
        }
      } else {
        if (severe) { show = true; stroke = severe === "error" ? "var(--danger)" : "var(--warn)"; marker = severe === "error" ? "arr-err" : "arr-warn"; width = 2.3; opacity = 0.9; }
        else if (isDirectSel) {
          show = true;
          const isOut = src.path === current.path;
          stroke = isOut ? "var(--down)" : "var(--up)";
          marker = isOut ? "arr-down" : "arr-up";
          width = 2.0; opacity = 0.9;
        } else if (isUpEdge || isDownEdge) {
          show = true; stroke = isUpEdge ? "var(--up)" : "var(--down)"; marker = isUpEdge ? "arr-up" : "arr-down";
          width = 1.2; opacity = 0.4; dash = "4 4";
        }
      }
      if (!show) return;

      let d;
      if (Math.abs(a.cy - b.cy) < 12) {
        // Same layer horizontal arc (loops above nodes so it never cuts text)
        const lift = 22;
        d = `M${a.cx.toFixed(1)},${a.top.toFixed(1)} Q${((a.cx + b.cx) / 2).toFixed(1)},${(a.top - lift).toFixed(1)} ${b.cx.toFixed(1)},${b.top.toFixed(1)}`;
      } else {
        const goingDown = a.cy < b.cy;
        const y1 = goingDown ? a.bottom : a.top;
        const y2 = goingDown ? b.top : b.bottom;
        const dy = Math.abs(y2 - y1);
        const ctrl = Math.max(24, dy * 0.45);
        d = `M${a.cx.toFixed(1)},${y1.toFixed(1)} C${a.cx.toFixed(1)},${(goingDown ? y1 + ctrl : y1 - ctrl).toFixed(1)} ${b.cx.toFixed(1)},${(goingDown ? y2 - ctrl : y2 + ctrl).toFixed(1)} ${b.cx.toFixed(1)},${y2.toFixed(1)}`;
      }
      paths.push(`<path d="${d}" fill="none" stroke="${stroke}" stroke-width="${width}" stroke-opacity="${opacity}" ${dash ? `stroke-dasharray="${dash}"` : ""} ${marker ? `marker-end="url(#${marker})"` : ""} />`);
    });
  });
  svg.innerHTML = defs + paths.join("");
}

function renderHotspots() {
  const files = DATA.codeFiles.filter(f => matchQ(f.path));
  const W = 860, H = 370, PL = 58, PR = 26, PT = 22, PB = 42;
  const maxX = Math.max(8, ...files.map(f => f.churn));
  const maxY = Math.max(1000, ...files.map(f => f.loc));
  const sx = x => PL + (x / maxX) * (W - PL - PR);
  const sy = y => H - PB - (y / maxY) * (H - PT - PB);
  const fx = sx(4), fy = sy(600);

  const circles = files.slice(0, 120).map(f => {
    const cx = sx(f.churn), cy = sy(f.loc);
    const isFire = f.loc >= 600 && f.churn >= 4;
    const isBig = f.loc >= 800;
    const fill = isFire ? "var(--danger)" : f.churn >= 4 ? "var(--warn)" : isBig ? "var(--muted)" : "var(--info)";
    const r = isFire ? 6.5 : 4.2;
    return `<circle cx="${cx.toFixed(1)}" cy="${cy.toFixed(1)}" r="${r}" fill="${fill}" fill-opacity="${isFire ? 0.9 : 0.65}" stroke="var(--bg)" stroke-width="1" style="cursor:pointer"
      data-path="${esc(f.path)}" data-loc="${f.loc}" data-churn="${f.churn}" data-score="${f.score}"
      onmouseenter="showTip(event,this)" onmouseleave="hideTip()" onclick="openFileNode('${esc(f.path)}', true)" />`;
  }).join("");

  const labels = files.filter(f => f.loc >= 750 && f.churn >= 4).slice(0, 8).map(f => {
    const cx = sx(f.churn), cy = sy(f.loc);
    const anchor = cx > W - 180 ? "end" : "start";
    const dx = anchor === "end" ? -9 : 9;
    return `<text x="${(cx + dx).toFixed(1)}" y="${(cy + 4).toFixed(1)}" text-anchor="${anchor}" fill="var(--text)" font-size="10.5" font-family="ui-monospace,Consolas,monospace">${esc(f.name.replace(/\\.kt$|\\.rs$/,''))}</text>`;
  }).join("");

  const modTests = [...DATA.modules].filter(m => m.loc >= 100 && matchQ(m.path)).sort((a, b) => a.testRatio - b.testRatio);
  const maxRatio = Math.max(25, ...modTests.map(m => m.testRatio));

  document.getElementById("view-hotspots").innerHTML = `
    <div class="card">
      <h2>代码温度散点图 <small>点圆点直接跳进「顺藤摸瓜」看它的上下游</small></h2>
      <div class="scatter-wrap">
        <svg viewBox="0 0 ${W} ${H}">
          <rect x="${fx}" y="${PT}" width="${W - PR - fx}" height="${fy - PT}" fill="rgba(248,81,73,0.10)" />
          <line x1="${PL}" y1="${fy}" x2="${W - PR}" y2="${fy}" stroke="var(--border)" stroke-dasharray="4 4" />
          <line x1="${fx}" y1="${PT}" x2="${fx}" y2="${H - PB}" stroke="var(--border)" stroke-dasharray="4 4" />
          <line x1="${PL}" y1="${H - PB}" x2="${W - PR}" y2="${H - PB}" stroke="var(--border)" />
          <line x1="${PL}" y1="${PT}" x2="${PL}" y2="${H - PB}" stroke="var(--border)" />
          <text x="${W - PR - 8}" y="${PT + 16}" text-anchor="end" fill="var(--danger)" font-size="11.5" font-weight="700">着火区（又大又常改 · 优先拆分）</text>
          <text x="${PL + 8}" y="${PT + 16}" fill="var(--muted)" font-size="11">稳定大文件（先别慌）</text>
          <text x="${W - PR - 8}" y="${H - PB - 8}" text-anchor="end" fill="var(--warn)" font-size="11">高频小文件（核心枢纽）</text>
          <text x="${PL + 8}" y="${H - PB - 8}" fill="var(--muted)" font-size="11">冷门小文件</text>
          <text x="${(PL + W - PR) / 2}" y="${H - 10}" text-anchor="middle" fill="var(--muted)" font-size="12">最近改动次数 (jj log)</text>
          <text x="16" y="${(PT + H - PB) / 2}" text-anchor="middle" fill="var(--muted)" font-size="12" transform="rotate(-90 16 ${(PT + H - PB) / 2})">代码行数 (LOC)</text>
          <text x="${PL - 6}" y="${sy(600) + 4}" text-anchor="end" fill="var(--muted)" font-size="10.5">600</text>
          <text x="${PL - 6}" y="${sy(maxY) + 4}" text-anchor="end" fill="var(--muted)" font-size="10.5">${maxY}</text>
          <text x="${fx}" y="${H - PB + 16}" text-anchor="middle" fill="var(--muted)" font-size="10.5">4</text>
          <text x="${sx(maxX)}" y="${H - PB + 16}" text-anchor="middle" fill="var(--muted)" font-size="10.5">${maxX}</text>
          ${circles}
          ${labels}
        </svg>
      </div>
    </div>
    <div class="grid-2">
      <div class="card">
        <h2>热度排行 Top 15 <small>点击进入探索器</small></h2>
        <table><thead><tr><th>文件</th><th>行数</th><th>改动</th><th>热度</th></tr></thead><tbody>
          ${files.slice(0, 15).map(f => `
            <tr onclick="openFileNode('${esc(f.path)}', true)" style="cursor:pointer">
              <td><code>${esc(f.name)}</code><a class="ide-link" href="vscode://file/${esc(f.abs)}" onclick="event.stopPropagation()">VS Code</a><div style="font-size:11px;color:var(--muted)">${esc(f.path)}</div></td>
              <td>${f.loc}</td>
              <td>${f.churn} 次</td>
              <td><span class="badge ${f.loc >= 600 && f.churn >= 4 ? 'danger' : f.loc >= 800 ? 'warn' : ''}">${f.score}</span></td>
            </tr>
          `).join("")}
        </tbody></table>
      </div>
      <div class="card">
        <h2>模块测试密度（按低→高排） <small>点击跳到模块依赖</small></h2>
        ${modTests.map(m => {
          const col = m.tests === 0 && m.loc >= 200 ? "var(--danger)" : m.testRatio < 10 ? "var(--warn)" : "var(--ok)";
          return `
            <div class="bar-row" onclick="jumpToMod('${esc(m.path)}')">
              <div class="bar-name">${esc(shortMod(m.path))}</div>
              <div class="bar-track"><div class="bar-fill" style="width:${Math.max(2, Math.min(100, m.testRatio / maxRatio * 100)).toFixed(1)}%;background:${col}"></div></div>
              <div class="bar-meta">${m.tests} 测 · ${m.testRatio}%</div>
            </div>
          `;
        }).join("")}
      </div>
    </div>
  `;
}

function showTip(ev, el) {
  const tip = document.getElementById("tooltip");
  tip.style.display = "block";
  tip.innerHTML = `<strong>${esc(el.dataset.path)}</strong><br/>行数: ${el.dataset.loc} · 改动: ${el.dataset.churn} 次 · 热度: ${el.dataset.score}`;
  tip.style.left = Math.min(window.innerWidth - 280, ev.clientX + 12) + "px";
  tip.style.top = (ev.clientY + 12) + "px";
}
function hideTip() { document.getElementById("tooltip").style.display = "none"; }

function renderLookup() {
  const btns = [
    ["docs", "决策与待办"],
    ["db", `Room 表 (${DATA.tables.length})`],
    ["runtime", `权限 & 组件 (${DATA.manifest.permissions.length})`],
    ["routes", `路由 (${DATA.routes.length})`],
    ["settings", `设置项 (${DATA.settings.length})`],
  ];
  let body = "";
  if (lookupTab === "docs") {
    body = `
      <div class="card">
        <h2>决策与踩坑规格（docs/features/） <small>自动校验引用路径是否失效</small></h2>
        ${DATA.specs.filter(s => matchQ(s.title + " " + s.file + " " + s.highlights.join(" "))).map(s => `
          <div class="spec-item">
            <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap">
              <strong>${esc(s.title)}</strong>
              <div>
                <span class="badge ${s.missing.length ? 'danger' : 'ok'}">${s.missing.length ? '失效 ' + s.missing.length + ' 路径' : '✓ ' + s.refCount + ' 路径有效'}</span>
                <button class="icon-btn" onclick="copyText('${esc(s.file)}')">复制路径</button>
              </div>
            </div>
            ${s.missing.length ? `<div style="margin-top:6px;font-size:12px;color:var(--danger)">失效：${s.missing.map(m => `<code>${esc(m)}</code>`).join(" ")}</div>` : ""}
            <ul>${s.highlights.map(h => `<li>${esc(h)}</li>`).join("")}</ul>
          </div>
        `).join("")}
      </div>
      <div class="card">
        <h2>未完成待办（docs/*_todo.md）</h2>
        ${DATA.todos.map(t => `
          <div class="spec-item">
            <div style="display:flex;justify-content:space-between;align-items:center">
              <code>${esc(t.file)}</code>
              <span class="badge ${t.openItems.length ? 'warn' : 'ok'}">剩余 ${t.openItems.length} · 已完 ${t.doneCount}</span>
            </div>
            ${t.openItems.length ? `<ul>${t.openItems.filter(matchQ).map(i => `<li>${esc(i)}</li>`).join("")}</ul>` : '<p style="margin:6px 0 0;color:var(--ok);font-size:12.5px">全部完成</p>'}
          </div>
        `).join("")}
      </div>
    `;
  } else if (lookupTab === "db") {
    body = `
      <div class="card">
        <h2>Room 数据库表 <small>JNI 契约由 :verifyJniContract 守卫（${DATA.jni.down} 下行 / ${DATA.jni.up} 上行）</small></h2>
        <table><thead><tr><th>表名</th><th>Entity</th><th>列（点击钻进 Entity）</th></tr></thead><tbody>
          ${DATA.tables.filter(t => matchQ(t.table + " " + t.entity + " " + t.columns.join(" "))).map(t => `
            <tr onclick="openFileNode('${esc(t.file)}', true)" style="cursor:pointer">
              <td><code>${esc(t.table)}</code></td><td><code>${esc(t.entity)}</code></td>
              <td>${t.columns.map(c => `<span class="badge"><code>${esc(c)}</code></span>`).join("")}</td>
            </tr>
          `).join("")}
        </tbody></table>
      </div>
    `;
  } else if (lookupTab === "runtime") {
    body = `
      <div class="grid-2">
        <div class="card">
          <h2>后台组件 & 入口</h2>
          <table><thead><tr><th>类型</th><th>组件</th><th>属性</th></tr></thead><tbody>
            ${DATA.manifest.components.filter(c => matchQ(c.kind + " " + c.name + " " + c.fgs + " " + c.perm)).map(c => `
              <tr><td>${esc(c.kind)}</td><td><code>${esc(c.name)}</code></td><td><code>${esc([c.fgs && 'fgs=' + c.fgs, c.perm && 'perm=' + c.perm, 'exported=' + c.exported].filter(Boolean).join(', '))}</code></td></tr>
            `).join("")}
          </tbody></table>
        </div>
        <div class="card">
          <h2>Android 权限清单（${DATA.manifest.permissions.length}）</h2>
          <div>${DATA.manifest.permissions.filter(matchQ).map(p => `<span class="badge"><code>${esc(p)}</code></span>`).join("")}</div>
        </div>
      </div>
    `;
  } else if (lookupTab === "routes") {
    body = `
      <div class="card">
        <h2>Navigation 3 路由</h2>
        <table><thead><tr><th>路由</th><th>类型</th><th>参数</th></tr></thead><tbody>
          ${DATA.routes.filter(r => matchQ(r.name + " " + r.params)).map(r => `<tr><td><code>${esc(r.name)}</code></td><td>${esc(r.kind)}</td><td><code>${esc(r.params)}</code></td></tr>`).join("")}
        </tbody></table>
      </div>
    `;
  } else {
    const list = DATA.settings.filter(s => matchQ(s.name + " " + s.type + " " + s.default));
    body = `
      <div class="card">
        <h2>UserSettings 字典（${list.length} / ${DATA.settings.length}）</h2>
        <table><thead><tr><th>设置项</th><th>类型</th><th>默认值</th></tr></thead><tbody>
          ${list.map(s => `<tr><td><code>${esc(s.name)}</code></td><td><code>${esc(s.type)}</code></td><td><code>${esc(s.default)}</code></td></tr>`).join("")}
        </tbody></table>
      </div>
    `;
  }
  document.getElementById("view-lookup").innerHTML = `
    <div class="sub-tabs">${btns.map(([k, lbl]) => `<button class="seg-btn ${lookupTab === k ? 'active' : ''}" onclick="lookupTab='${k}';renderLookup()">${esc(lbl)}</button>`).join("")}</div>
    ${body}
  `;
}

let selectedScreen = "Downloads";
let navEdgeMode = "focus"; // focus | all

function renderNavMap() {
  const nm = DATA.navMap || { zones: [], screens: [], edges: [] };
  const scMap = Object.fromEntries(nm.screens.map(s => [s.name, s]));
  const cur = scMap[selectedScreen] || nm.screens[0];
  if (!cur) {
    document.getElementById("view-navmap").innerHTML = '<div class="card"><div class="empty">未解析到 Navigation 3 路由。</div></div>';
    return;
  }
  const inSet = new Set(cur.in || []);
  const outSet = new Set(cur.out || []);

  const zonesHtml = nm.zones.map(z => {
    const items = nm.screens.filter(s => s.zone === z.key && matchQ(s.name + " " + s.composable + " " + s.mod));
    if (!items.length) return "";
    return `
      <div class="zone ${z.key === 'main' ? 'zone-main' : ''}">
        <div class="zone-title"><span>${esc(z.title)}</span><span>${items.length} 页</span></div>
        <div class="zone-grid">
          ${items.map(s => {
            const cls = ["sc-pill"];
            if (s.name === cur.name) cls.push("selected");
            else if (inSet.has(s.name)) cls.push("in-1");
            else if (outSet.has(s.name)) cls.push("out-1");
            else cls.push("dim");
            if (s.orphan) cls.push("orphan");
            const tag = s.name === cur.name ? "当前" : inSet.has(s.name) ? "← 入口" : outSet.has(s.name) ? "→ 跳转" : `入${s.in.length}·出${s.out.length}`;
            return `
              <button class="${cls.join(" ")}" data-screen="${esc(s.name)}" onclick="selectedScreen='${esc(s.name)}';renderNavMap()">
                ${esc(s.name)}
                <span class="sc-sub">${esc(tag)}${s.orphan ? ' · 无静态入边' : ''}</span>
              </button>
            `;
          }).join("")}
        </div>
      </div>
    `;
  }).join("");

  const orphans = nm.screens.filter(s => s.orphan);
  document.getElementById("view-navmap").innerHTML = `
    <div class="card">
      <div class="board-toolbar">
        <button class="seg-btn ${navEdgeMode === 'focus' ? 'active' : ''}" onclick="navEdgeMode='focus';renderNavMap()">选中页面动线</button>
        <button class="seg-btn ${navEdgeMode === 'all' ? 'active' : ''}" onclick="navEdgeMode='all';renderNavMap()">全部动线（淡显）</button>
        ${orphans.length ? `<span class="badge warn">⚠ ${orphans.length} 个页面无静态入边</span>` : '<span class="badge ok">✓ 所有非主 Tab 页均有入口</span>'}
        <div class="legend">
          <span><i class="dot" style="background:var(--up)"></i>从哪进来</span>
          <span><i class="dot" style="background:var(--down)"></i>能跳去哪</span>
        </div>
      </div>
      <div class="nav-board" id="nav-board">
        <svg class="nav-edges" id="nav-edges"></svg>
        ${zonesHtml}
      </div>
    </div>
    <div class="grid-2">
      <div class="card">
        <h2>
          <span><code>Screen.${esc(cur.name)}</code></span>
          <div>
            ${cur.file ? `<button class="icon-btn" onclick="openFileNode('${esc(cur.file)}', true)">🧩 顺藤摸瓜看此页</button>` : ""}
            ${cur.mod ? `<button class="icon-btn" onclick="jumpToMod('${esc(cur.mod)}')">模块波及</button>` : ""}
          </div>
        </h2>
        <p style="font-size:12.5px;margin:0 0 6px">参数：<code>${esc(cur.params)}</code></p>
        <p style="font-size:12.5px;margin:0 0 6px">UI 入口：<code>${esc(cur.composable || "-")}</code> ${cur.file && DATA.nodes[cur.file] ? `<a class="ide-link" href="vscode://file/${esc(DATA.nodes[cur.file].a)}">VS Code</a>` : ""}</p>
        ${cur.file ? `<p style="font-size:11.5px;color:var(--muted);margin:0">${esc(cur.file)}</p>` : ""}
        ${cur.orphan ? `<p style="font-size:12px;color:var(--warn);margin:8px 0 0">提示：未在 GyroNavDisplay 里发现其他页面直接跳它（可能是动态深链 / 回调 / 历史遗留）。</p>` : ""}
      </div>
      <div class="card">
        <h2>页面动线关系</h2>
        <div style="margin-bottom:10px">
          <div style="font-size:12px;font-weight:600;margin-bottom:4px">← 从哪能进来（${cur.in.length}）：</div>
          ${cur.in.map(x => `<span class="badge click up" onclick="selectedScreen='${esc(x)}';renderNavMap()">${esc(x)}</span>`).join("") || '<span class="badge">主 Tab 入口 / 无静态入边</span>'}
        </div>
        <div>
          <div style="font-size:12px;font-weight:600;margin-bottom:4px">能跳去哪 →（${cur.out.length}）：</div>
          ${cur.out.map(x => `<span class="badge click down" onclick="selectedScreen='${esc(x)}';renderNavMap()">${esc(x)}</span>`).join("") || '<span class="badge">终端页面（无继续跳转）</span>'}
        </div>
      </div>
    </div>
  `;
  requestAnimationFrame(drawNavEdges);
}

function drawNavEdges() {
  const board = document.getElementById("nav-board");
  const svg = document.getElementById("nav-edges");
  if (!board || !svg) return;
  const bRect = board.getBoundingClientRect();
  svg.setAttribute("viewBox", `0 0 ${bRect.width} ${bRect.height}`);
  const els = {};
  board.querySelectorAll(".sc-pill[data-screen]").forEach(el => {
    const r = el.getBoundingClientRect();
    els[el.dataset.screen] = {
      cx: r.left - bRect.left + r.width / 2,
      cy: r.top - bRect.top + r.height / 2,
    };
  });
  const edges = (DATA.navMap && DATA.navMap.edges) || [];
  const paths = [];
  edges.forEach(e => {
    const a = els[e.from], b = els[e.to];
    if (!a || !b) return;
    const isIn = e.to === selectedScreen;
    const isOut = e.from === selectedScreen;
    if (navEdgeMode === "focus" && !isIn && !isOut) return;
    const stroke = isIn ? "var(--up)" : isOut ? "var(--down)" : "var(--muted)";
    const width = (isIn || isOut) ? 2.0 : 1.0;
    const opacity = (isIn || isOut) ? 0.85 : 0.14;
    const mx = (a.cx + b.cx) / 2;
    const my = (a.cy + b.cy) / 2 - Math.min(36, Math.abs(a.cx - b.cx) * 0.08 + 14);
    paths.push(`<path d="M${a.cx.toFixed(1)},${a.cy.toFixed(1)} Q${mx.toFixed(1)},${my.toFixed(1)} ${b.cx.toFixed(1)},${b.cy.toFixed(1)}" fill="none" stroke="${stroke}" stroke-width="${width}" stroke-opacity="${opacity}" />`);
  });
  svg.innerHTML = paths.join("");
}

function renderAll() {
  renderHeaderStatus();
  renderAlerts();
  renderNavMap();
  renderExplorer();
  renderDeps();
  renderHotspots();
  renderLookup();
}

function switchTab(name) {
  activeTab = name;
  document.querySelectorAll(".tab").forEach(b => b.classList.toggle("active", b.dataset.tab === name));
  document.querySelectorAll(".view").forEach(v => v.classList.toggle("active", v.id === "view-" + name));
  if (name === "deps") requestAnimationFrame(drawEdges);
  if (name === "navmap") requestAnimationFrame(drawNavEdges);
}

document.querySelectorAll(".tab").forEach(btn => btn.addEventListener("click", () => switchTab(btn.dataset.tab)));
document.getElementById("search").addEventListener("input", e => {
  query = e.target.value.trim().toLowerCase();
  renderAll();
});
document.getElementById("theme-toggle").addEventListener("click", () => {
  const el = document.documentElement;
  el.dataset.theme = el.dataset.theme === "dark" ? "light" : "dark";
});
window.addEventListener("resize", () => {
  if (activeTab === "deps") { drawEdges(); drawSpineEdges(); }
  if (activeTab === "navmap") drawNavEdges();
});
window.addEventListener("keydown", e => {
  if (e.key === "/" && document.activeElement.id !== "search") {
    e.preventDefault();
    document.getElementById("search").focus();
  } else if (document.activeElement.id !== "search") {
    const map = { "1": "alerts", "2": "navmap", "3": "explorer", "4": "deps", "5": "hotspots", "6": "lookup" };
    if (map[e.key]) switchTab(map[e.key]);
  }
});

renderAll();
</script>
</body>
</html>
"""


def main() -> int:
    parser = argparse.ArgumentParser(description="Export Gyro architecture health overlay & explorer.")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="Output HTML file path")
    parser.add_argument("--commits", type=int, default=120, help="Number of recent jj commits for churn")
    parser.add_argument("--summary", action="store_true", help="Print concise AI/CI-readable summary and exit")
    parser.add_argument("--check", action="store_true", help="Fitness gate: print summary, exit 1 if any error-severity finding")
    parser.add_argument("--json", dest="json_out", nargs="?", const=str(DEFAULT_JSON), help="Write JSON payload (optionally specify path)")
    args = parser.parse_args()

    payload = build_payload(commits=args.commits)
    if args.check:
        print(format_summary(payload))
        return 1 if payload["status"]["errors"] > 0 else 0
    if args.summary:
        print(format_summary(payload))
        return 0
    if args.json_out:
        out_p = Path(args.json_out)
        out_p.parent.mkdir(parents=True, exist_ok=True)
        out_p.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8", newline="\n")
        print(f"GENERATED JSON: {out_p} ({out_p.stat().st_size:,} bytes)")
        return 0

    encoded = json.dumps(payload, ensure_ascii=False).replace("</", "<\\/")
    output = HTML_TEMPLATE.replace("__PAYLOAD__", encoded)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(output, encoding="utf-8", newline="\n")
    st = payload["status"]
    print(f"GENERATED: {args.out} ({args.out.stat().st_size:,} bytes)")
    print(
        f"  errors={st['errors']} warns={st['warns']} fire_files={st['fireFiles']} "
        f"slices={len(payload['slices'])} nodes={len(payload['nodes'])} "
        f"missing_refs={st['missingRefs']} open_todos={st['openTodos']}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
