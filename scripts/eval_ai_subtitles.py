#!/usr/bin/env python3
"""Evaluate Gyro AI live subtitle runtime telemetry and optional exported SRT files.

Pure stdlib helper so real-device evaluation works without screenshots or extra deps:
  python scripts/eval_ai_subtitles.py --adb
  python scripts/eval_ai_subtitles.py --log live.txt --srt exported.ai.srt
  python scripts/eval_ai_subtitles.py --srt hyp.srt --ref ref.srt
"""

from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import dataclass
import json
from pathlib import Path
import re
import subprocess
import sys


VAD_RE = re.compile(
    r"stage=vad\s+start_ms=(\d+)\s+end_ms=(\d+)\s+elapsed_ms=(\d+)"
    r"\s+audio_read_ms=(\d+)\s+spans_emitted=(\d+)"
)
ASR_RE = re.compile(
    r"stage=asr\s+start_ms=(\d+)\s+end_ms=(\d+)\s+elapsed_ms=(\d+)"
    r"\s+status=(\w+)\s+cues=(\d+)\s+playhead_ms=(\d+)\s+lead_ms=(-?\d+)"
)
TRN_RE = re.compile(
    r"stage=translation\s+start_ms=(\d+)\s+elapsed_ms=(\d+)"
    r"\s+status=(\w+)\s+requested=(\d+)\s+completed=(\d+)"
    r"\s+playhead_ms=(\d+)\s+lead_ms=(-?\d+)"
)
LLAMA_TURN_RE = re.compile(
    r"turn\s+kv_pos=(\d+)\s+sink=\d+\s+turns=(\d+)\s+eval=(\d+)"
    r"\s+gen=(\d+)\s+shifted=(\d+)\s+prefill_ms=(\d+)\s+decode_ms=(\d+)"
    r"(?:\s+kv_rollback=(\w+))?"
)
SRT_TIME_RE = re.compile(
    r"(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})"
)


@dataclass(frozen=True)
class SrtCue:
    start_ms: int
    end_ms: int
    lines: tuple[str, ...]

    @property
    def duration_ms(self) -> int:
        return max(0, self.end_ms - self.start_ms)


def percentile(values: list[float], p: float) -> float:
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, int(round((len(ordered) - 1) * p))))
    return ordered[idx]


def fmt_stats(label: str, values: list[float], unit: str = "", decimals: int = 1) -> str:
    if not values:
        return f"  {label}: n=0"
    suffix = f" {unit}" if unit else ""
    avg = sum(values) / len(values)
    return (
        f"  {label}: n={len(values)} "
        f"min={min(values):.{decimals}f}{suffix} p50={percentile(values, 0.5):.{decimals}f}{suffix} "
        f"avg={avg:.{decimals}f}{suffix} p90={percentile(values, 0.9):.{decimals}f}{suffix} max={max(values):.{decimals}f}{suffix}"
    )


def analyze_log(text: str) -> None:
    vad_ms = [float(m.group(3)) for m in VAD_RE.finditer(text)]
    vad_read_ms = [float(m.group(4)) for m in VAD_RE.finditer(text)]
    asr_rows = list(ASR_RE.finditer(text))
    asr_ms = [float(m.group(3)) for m in asr_rows]
    asr_status = Counter(m.group(4) for m in asr_rows)
    asr_lead = [float(m.group(7)) for m in asr_rows]
    asr_rtf = [
        float(m.group(3)) / max(1.0, float(int(m.group(2)) - int(m.group(1))))
        for m in asr_rows
        if int(m.group(2)) > int(m.group(1))
    ]
    trn_rows = list(TRN_RE.finditer(text))
    trn_ms = [float(m.group(2)) for m in trn_rows]
    trn_status = Counter(m.group(3) for m in trn_rows)
    trn_lead = [float(m.group(7)) for m in trn_rows]
    llama_rows = list(LLAMA_TURN_RE.finditer(text))
    eval_tok = [float(m.group(3)) for m in llama_rows]
    gen_tok = [float(m.group(4)) for m in llama_rows]
    shifted = [int(m.group(5)) for m in llama_rows if int(m.group(5)) > 0]
    prefill_ms = [float(m.group(6)) for m in llama_rows]
    decode_ms = [float(m.group(7)) for m in llama_rows]
    rollbacks = Counter(m.group(8) or "legacy" for m in llama_rows)
    anomalies = [
        (int(m.group(2)), int(m.group(3)), int(m.group(4)), int(m.group(7)), m.group(8) or "legacy")
        for m in llama_rows
        if int(m.group(3)) > 0 and (int(m.group(4)) / int(m.group(3))) >= 1.6 and int(m.group(4)) >= 12
    ]

    print("=== Runtime Telemetry ===")
    print(fmt_stats("VAD elapsed", vad_ms, "ms"))
    print(fmt_stats("VAD audio read", vad_read_ms, "ms"))
    print(fmt_stats("ASR elapsed", asr_ms, "ms") + f" status={dict(asr_status)}")
    print(fmt_stats("ASR RTF", asr_rtf, decimals=3))
    print(fmt_stats("ASR lead", [x / 1000.0 for x in asr_lead], "s"))
    print(fmt_stats("Translation elapsed", trn_ms, "ms") + f" status={dict(trn_status)}")
    print(fmt_stats("Translation lead", [x / 1000.0 for x in trn_lead], "s"))
    if llama_rows:
        avg_prefill_tok = sum(prefill_ms) / max(1.0, sum(eval_tok))
        avg_decode_tok = sum(decode_ms) / max(1.0, sum(gen_tok))
        print(fmt_stats("Llama eval", eval_tok, "tok"))
        print(fmt_stats("Llama gen", gen_tok, "tok"))
        print(f"  Llama speed: prefill={avg_prefill_tok:.1f} ms/tok, decode={avg_decode_tok:.1f} ms/tok")
        print(f"  KV shifts: count={len(shifted)} tokens={shifted}")
        print(f"  KV rollback: {dict(rollbacks)}")
        print(f"  High gen/eval (>=1.6x and gen>=12): {len(anomalies)}/{len(llama_rows)}")
        for turn, ev, ge, dc, rb in anomalies:
            print(f"    - turn={turn} eval={ev} gen={ge} ratio={ge / ev:.2f}x decode={dc}ms rollback={rb}")


def _to_ms(h: str, m: str, s: str, ms: str) -> int:
    return ((int(h) * 3600) + (int(m) * 60) + int(s)) * 1000 + int(ms)


def parse_srt(raw: str) -> list[SrtCue]:
    blocks = re.split(r"\r?\n\s*\r?\n", raw.strip())
    cues: list[SrtCue] = []
    for block in blocks:
        lines = [line.strip() for line in block.splitlines() if line.strip()]
        if not lines:
            continue
        time_idx = next((i for i, line in enumerate(lines) if SRT_TIME_RE.search(line)), -1)
        if time_idx < 0:
            continue
        match = SRT_TIME_RE.search(lines[time_idx])
        assert match is not None
        start_ms = _to_ms(*match.groups()[:4])
        end_ms = _to_ms(*match.groups()[4:])
        text_lines = tuple(lines[time_idx + 1 :])
        if text_lines:
            cues.append(SrtCue(start_ms=start_ms, end_ms=end_ms, lines=text_lines))
    return cues


def normalize_for_cer(text: str) -> str:
    return re.sub(r"[\s\W_]+", "", text.lower(), flags=re.UNICODE)


def levenshtein(a: str, b: str) -> int:
    if a == b:
        return 0
    if not a:
        return len(b)
    if not b:
        return len(a)
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, start=1):
        curr = [i]
        for j, cb in enumerate(b, start=1):
            cost = 0 if ca == cb else 1
            curr.append(min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost))
        prev = curr
    return prev[-1]


def analyze_srt(cues: list[SrtCue], ref_cues: list[SrtCue] | None = None) -> None:
    print("\n=== Subtitle Quality ===")
    print(f"  Cues: {len(cues)}")
    if not cues:
        return
    durations = [float(c.duration_ms) for c in cues]
    print(fmt_stats("Duration", durations, "ms"))

    overlaps = sum(1 for a, b in zip(cues, cues[1:]) if b.start_ms < a.end_ms)
    dup_consecutive = 0
    untranslated = 0
    ratio_anomalies = 0
    high_cps = 0
    for idx, cue in enumerate(cues):
        primary = cue.lines[0]
        if idx > 0 and primary == cues[idx - 1].lines[0]:
            dup_consecutive += 1
        sec = max(0.001, cue.duration_ms / 1000.0)
        if len(primary) / sec > 20.0:
            high_cps += 1
        if len(cue.lines) >= 2:
            tr, src = cue.lines[0], cue.lines[-1]
            if not tr.strip() or tr.strip() == src.strip():
                untranslated += 1
            if len(src) > 0 and (len(tr) / len(src) > 2.5 or len(tr) / len(src) < 0.2):
                ratio_anomalies += 1

    print(f"  Overlaps: {overlaps}")
    print(f"  Consecutive duplicates: {dup_consecutive}")
    print(f"  High CPS (>20 chars/s): {high_cps}")
    if any(len(c.lines) >= 2 for c in cues):
        print(f"  Untranslated/identical: {untranslated}/{len(cues)}")
        print(f"  Length-ratio anomalies (>2.5x or <0.2x): {ratio_anomalies}/{len(cues)}")

    if ref_cues:
        hyp_text = normalize_for_cer("".join(c.lines[0] for c in cues))
        ref_text = normalize_for_cer("".join(c.lines[0] for c in ref_cues))
        dist = levenshtein(ref_text, hyp_text)
        cer = dist / max(1, len(ref_text))
        print(f"  CER (vs --ref, normalized): {cer:.3f} (edit_dist={dist}, ref_chars={len(ref_text)})")


def read_adb_log(package: str) -> str:
    pid_proc = subprocess.run(
        ["adb", "shell", "pidof", package],
        capture_output=True,
        text=True,
        check=False,
    )
    pid = pid_proc.stdout.strip().split()[0] if pid_proc.stdout.strip() else ""
    cmd = ["adb", "logcat", "-d", "-v", "time"]
    if pid:
        cmd.append(f"--pid={pid}")
    log_proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    lines = [
        line for line in log_proc.stdout.splitlines()
        if "Gyro/AiSubtitle" in line or "Gyro/Llama" in line
    ]
    return "\n".join(lines)


def analyze_eval_jsonl(raw: str, max_samples: int = 12) -> None:
    rows: list[dict] = []
    for line in raw.splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            rows.append(json.loads(line))
        except json.JSONDecodeError:
            continue
    print("\n=== Live Translation Quality (JSONL) ===")
    print(f"  Translated cues: {len(rows)}")
    if not rows:
        return
    elapsed = [float(r.get("elapsed_ms", 0)) for r in rows]
    print(fmt_stats("Elapsed", elapsed, "ms"))

    dup_dst = 0
    same_as_src = 0
    ratio_anomalies: list[tuple[dict, float]] = []
    high_cps = 0
    for idx, row in enumerate(rows):
        src = str(row.get("src", "")).strip()
        dst = str(row.get("dst", "")).strip()
        dur_s = max(0.001, (int(row.get("end_ms", 0)) - int(row.get("start_ms", 0))) / 1000.0)
        if idx > 0 and dst and dst == str(rows[idx - 1].get("dst", "")).strip():
            dup_dst += 1
        if dst and src and dst == src:
            same_as_src += 1
        if dst and len(dst) / dur_s > 20.0:
            high_cps += 1
        if len(src) >= 3:
            ratio = len(dst) / len(src)
            if ratio > 2.0 or ratio < 0.15:
                ratio_anomalies.append((row, ratio))

    print(f"  Consecutive duplicate dst: {dup_dst}")
    print(f"  Identical to src: {same_as_src}")
    print(f"  High CPS (>20 chars/s): {high_cps}")
    print(f"  Length-ratio anomalies (>2.0x or <0.15x, src>=3): {len(ratio_anomalies)}/{len(rows)}")
    if ratio_anomalies:
        print("  Suspicious cues:")
        for row, ratio in ratio_anomalies[:max_samples]:
            t_s = int(row.get("start_ms", 0)) / 1000.0
            print(f"    - [{t_s:7.1f}s] ({ratio:.2f}x) {row.get('src', '')} => {row.get('dst', '')}")
    print(f"  Recent samples (up to {max_samples}):")
    for row in rows[-max_samples:]:
        t_s = int(row.get("start_ms", 0)) / 1000.0
        print(f"    - [{t_s:7.1f}s] {row.get('src', '')} => {row.get('dst', '')}")


def read_adb_eval_jsonl(package: str) -> str:
    proc = subprocess.run(
        ["adb", "shell", f"run-as {package} cat cache/ai_sub_eval/live_cues.jsonl 2>/dev/null"],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return proc.stdout


def main() -> int:
    parser = argparse.ArgumentParser(description="Evaluate Gyro AI live subtitle metrics and SRT quality.")
    parser.add_argument("--adb", action="store_true", help="Pull live Gyro/AiSubtitle & Gyro/Llama logs via adb.")
    parser.add_argument("--package", default="dev.gyro.player.debug", help="Android package name for --adb.")
    parser.add_argument("--log", type=Path, help="Path to saved logcat text file.")
    parser.add_argument("--eval-jsonl", type=Path, help="Path to debug live_cues.jsonl file.")
    parser.add_argument("--srt", type=Path, help="Path to exported .srt file to analyze.")
    parser.add_argument("--ref", type=Path, help="Optional reference .srt file for CER calculation.")
    args = parser.parse_args()

    if not args.adb and not args.log and not args.srt and not args.eval_jsonl:
        parser.error("Provide at least one of --adb, --log, --eval-jsonl, or --srt.")

    if args.adb:
        analyze_log(read_adb_log(args.package))
        raw_jsonl = read_adb_eval_jsonl(args.package)
        if raw_jsonl.strip():
            analyze_eval_jsonl(raw_jsonl)
    elif args.log:
        analyze_log(args.log.read_text(encoding="utf-8", errors="replace"))

    if args.eval_jsonl:
        analyze_eval_jsonl(args.eval_jsonl.read_text(encoding="utf-8", errors="replace"))

    if args.srt:
        cues = parse_srt(args.srt.read_text(encoding="utf-8", errors="replace"))
        ref_cues = parse_srt(args.ref.read_text(encoding="utf-8", errors="replace")) if args.ref else None
        analyze_srt(cues, ref_cues)
    return 0


if __name__ == "__main__":
    sys.exit(main())
