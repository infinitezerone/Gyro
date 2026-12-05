#!/usr/bin/env python3
"""Capture N cold "enter player" traces and gate first-frame latency.

Cross-platform (Windows / Linux / macOS): only Python 3 and adb are required.

For each run: force-stop the app, start a device-side perfetto session, launch
the player through ACTION_VIEW with a MediaStore video URI, stop after --wait-ms,
pull the trace and query it with trace_processor. Writes a JSON summary under
--output-dir (never into the repository) and exits non-zero when a threshold in
scripts/perf/thresholds.json is violated.

The measurement anchor is the device clock (`date +%s%3N`) taken immediately
before `am start`, so the reported value covers intent dispatch, process start,
player composition and the first real video frame.

Usage:
    python scripts/perf/capture_enter_player.py --runs 5
    python3 scripts/perf/capture_enter_player.py --runs 3 --video-uri content://media/external/video/media/123

Requirements:
    - adb in PATH with one authorised device (or pass --serial)
    - trace_processor from the android-profiler skill (`android skills update --all`)
"""

import argparse
import json
import re
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path

TRACE_PROCESSOR_CANDIDATES = (
    Path.home() / ".android-studio/skills/android-profiler/references/perfetto/bin/trace_processor",
    Path.home() / ".claude/skills/android-profiler/references/perfetto/bin/trace_processor",
    Path.home() / ".agents/skills/android-profiler/references/perfetto/bin/trace_processor",
)


def run(cmd):
    return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")


def percentile(values, p):
    """Linear-interpolated percentile; `statistics.quantiles` wants n=100 buckets."""
    if len(values) < 2:
        return float(values[0])
    return statistics.quantiles(values, n=100, method="inclusive")[p - 1]


def adb(serial, *args):
    return run(["adb", "-s", serial, *args])


def adb_shell(serial, command):
    return run(["adb", "-s", serial, "shell", command])


def pick_serial(explicit):
    if explicit:
        return explicit
    out = run(["adb", "devices"]).stdout
    devices = [
        line.split()[0]
        for line in out.splitlines()
        if re.match(r"^\S+\s+device$", line.strip())
    ]
    if len(devices) != 1:
        sys.exit(f"expected exactly one connected device, found {len(devices)}; pass --serial")
    return devices[0]


def pick_trace_processor(explicit):
    if explicit:
        return Path(explicit)
    for candidate in TRACE_PROCESSOR_CANDIDATES:
        if candidate.exists():
            return candidate
    sys.exit("trace_processor not found; install it with: android skills update --all")


def newest_video_uri(serial):
    out = adb_shell(
        serial,
        "content query --uri content://media/external/video/media "
        "--projection _id --sort 'date_modified DESC'",
    ).stdout
    match = re.search(r"_id=(\d+)", out)
    if not match:
        sys.exit("no video found on the device; pass --video-uri")
    return f"content://media/external/video/media/{match.group(1)}"


def query_trace(trace_processor, trace, sql):
    if trace_processor.suffix.lower() == ".exe":
        cmd = [str(trace_processor), "query", str(trace), sql]
    else:
        cmd = [sys.executable, str(trace_processor), "query", str(trace), sql]
    return run(cmd).stdout


def capture(serial, package, video_uri, wait_ms, runs, out_dir, config_path):
    captures = []
    for index in range(1, runs + 1):
        adb_shell(serial, f"am force-stop {package}")
        adb_shell(serial, "logcat -c")

        remote = f"/data/misc/perfetto-traces/gyro_run_{index}.perfetto-trace"
        started = adb_shell(
            serial,
            f"perfetto --txt -c /data/misc/perfetto-configs/gyro_run.pftxt "
            f"-o {remote} --background",
        ).stdout
        perf_pid = next(
            (line.strip() for line in reversed(started.splitlines()) if line.strip().isdigit()),
            None,
        )
        if not perf_pid:
            sys.exit(f"perfetto failed to start: {started}")

        launch = adb_shell(
            serial,
            f"date +%s%3N; am start -a android.intent.action.VIEW -d {video_uri} "
            f"-t video/mp4 -n {package}/.MainActivity --grant-read-uri-permission "
            f"--ei position 0 --es title benchmark",
        ).stdout
        anchor_text = launch.splitlines()[0].strip() if launch.splitlines() else ""
        if not anchor_text.isdigit():
            sys.exit(f"could not read the device clock before am start: {anchor_text!r}")

        time.sleep(wait_ms / 1000.0)
        adb_shell(serial, f"kill -TERM {perf_pid}")
        time.sleep(2)

        local = out_dir / f"run_{index}.perfetto-trace"
        adb(serial, "pull", remote, str(local))

        alive = bool(re.search(re.escape(package), adb_shell(serial, "ps -A").stdout))
        fallback = "load: render context" in adb_shell(
            serial, "logcat -d -s MediaLoadCoordinator:I"
        ).stdout
        captures.append(
            {
                "run": index,
                "anchor_ms": int(anchor_text),
                "trace": str(local),
                "alive": alive,
                "timeout_fallback": fallback,
            }
        )
        print(f"run {index}: anchor={anchor_text} alive={alive} fallback={fallback}", flush=True)
        time.sleep(1)
    return captures


def measure(trace_processor, captures):
    metrics = []
    for capture in captures:
        anchor_ms = capture["anchor_ms"]
        window_start = anchor_ms * 1_000_000
        window_end = (anchor_ms + 3000) * 1_000_000
        sql = (
            "SELECT "
            f"COALESCE((SELECT ROUND((to_realtime(MIN(ts))-{anchor_ms}*1000000)/1e6,1) "
            "FROM slice WHERE name='draw_frame_native' AND dur>5000000),'NULL') || '|' || "
            f"COALESCE((SELECT ROUND((to_realtime(MIN(ts))-{anchor_ms}*1000000)/1e6,1) "
            "FROM slice WHERE name='draw_frame_native' AND dur>0),'NULL') || '|' || "
            "COALESCE((SELECT COUNT(*) FROM actual_frame_timeline_slice "
            "WHERE layer_name LIKE '%SurfaceView%' "
            f"AND to_realtime(ts)<{window_end}),0) || '|' || "
            "COALESCE((SELECT SUM(CASE WHEN jank_type!='None' THEN 1 ELSE 0 END) "
            "FROM actual_frame_timeline_slice WHERE layer_name LIKE '%SurfaceView%' "
            f"AND to_realtime(ts)<{window_end}),0) AS row"
        )
        raw = query_trace(trace_processor, capture["trace"], sql)
        row_line = next((line for line in reversed(raw.splitlines()) if "|" in line), None)
        if not row_line:
            sys.exit(f"trace_processor returned no row for run {capture['run']}: {raw}")
        values = row_line.strip().strip('"').split("|")
        if len(values) < 4 or values[0] == "NULL":
            sys.exit(f"run {capture['run']}: no rendered video frame inside the trace ({row_line})")
        frame_ms = float(values[0])

        # Recompose is measured over the enter window alone: from the launch anchor to the first
        # rendered frame. A fixed 3 s tail folds steady-state recomposition into a number that is
        # supposed to describe startup, which made it unusable for exactly the question it exists
        # to answer.
        #
        # The slice name is matched exactly. `LIKE '%recompose%'` also catches the nested
        # `Compose:recompose` slices, double-counting the same work: 183.4 ms reported against
        # 134.7 ms of actual `Recomposer:recompose` on the same trace (+36%).
        recompose_sql = (
            "SELECT COUNT(*), ROUND(SUM(dur)/1e6,1), ROUND(MAX(dur)/1e6,2) FROM slice "
            "WHERE name='Recomposer:recompose' "
            f"AND to_realtime(ts) BETWEEN {window_start} "
            f"AND {(anchor_ms + int(frame_ms)) * 1_000_000}"
        )
        recompose_raw = query_trace(trace_processor, capture["trace"], recompose_sql)
        recompose_line = next(
            (line for line in reversed(recompose_raw.splitlines()) if "," in line), None
        )
        recompose_count, recompose_ms, recompose_max_ms = 0, None, None
        if recompose_line:
            fields = [field.strip().strip('"') for field in recompose_line.split(",")]
            if len(fields) >= 3:
                recompose_count = int(fields[0]) if fields[0].isdigit() else 0
                recompose_ms = None if fields[1] == "NULL" else float(fields[1])
                recompose_max_ms = None if fields[2] == "NULL" else float(fields[2])

        metrics.append(
            {
                "run": capture["run"],
                "frame_ms": frame_ms,
                "draw_ms": None if values[1] == "NULL" else float(values[1]),
                "recompose_ms": recompose_ms,
                "recompose_max_ms": recompose_max_ms,
                "recompose_count": recompose_count,
                "alive": capture["alive"],
                "timeout_fallback": capture["timeout_fallback"],
            }
        )
    return metrics


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial", default="", help="adb serial; defaults to the only connected device")
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--video-uri", default="", help="content:// URI; defaults to the newest MediaStore video")
    parser.add_argument("--package", default="dev.gyro.player")
    parser.add_argument("--wait-ms", type=int, default=4000, help="time between launch and trace stop")
    parser.add_argument(
        "--output-dir",
        default=str(Path(tempfile.gettempdir()) / "gyro-perf" / "results"),
        help="where traces and the JSON summary are written",
    )
    parser.add_argument("--trace-processor", default="", help="perfetto trace_processor wrapper or executable")
    parser.add_argument(
        "--thresholds",
        default=str(Path(__file__).resolve().parent / "thresholds.json"),
    )
    parser.add_argument("--keep-device-files", action="store_true")
    args = parser.parse_args()

    serial = pick_serial(args.serial)
    trace_processor = pick_trace_processor(args.trace_processor)
    # Debug and release share one applicationId, so `--package` cannot tell them apart. The
    # package flags are the only reliable check, and a debug number must never be compared to a
    # release baseline: the same code measures 678 ms debug against 316 ms release.
    package_flags = adb_shell(
        serial, f"dumpsys package {args.package} | grep 'pkgFlags=' | head -1"
    ).stdout
    debuggable = "DEBUGGABLE" in package_flags
    video_uri = args.video_uri or newest_video_uri(serial)
    out_dir = Path(args.output_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    config = (Path(__file__).resolve().parent / "gyro_enter.pftxt").read_text(encoding="utf-8")
    config = config.replace("dev.gyro.player", args.package)
    config = config.replace("duration_ms: 15000", f"duration_ms: {args.wait_ms + 6000}")
    local_config = Path(tempfile.gettempdir()) / "gyro-perf" / "gyro_run.pftxt"
    local_config.parent.mkdir(parents=True, exist_ok=True)
    local_config.write_text(config, encoding="utf-8", newline="\n")
    adb(serial, "push", str(local_config), "/data/misc/perfetto-configs/gyro_run.pftxt")

    print(
        f"device={serial} package={args.package} debuggable={debuggable} "
        f"video={video_uri} runs={args.runs}",
        flush=True,
    )
    captures = capture(serial, args.package, video_uri, args.wait_ms, args.runs, out_dir, local_config)
    metrics = measure(trace_processor, captures)

    frames = [item["frame_ms"] for item in metrics]
    p50 = statistics.median(frames)
    p90 = percentile(frames, 90)
    p95 = percentile(frames, 95)
    max_frame = max(frames)

    thresholds = json.loads(Path(args.thresholds).read_text(encoding="utf-8"))
    failures = []
    if thresholds.get("requireAllRunsAlive") and any(not item["alive"] for item in metrics):
        failures.append("the player process died during at least one run")
    if thresholds.get("forbidTimeoutFallback") and any(item["timeout_fallback"] for item in metrics):
        failures.append("the render-context 600 ms fallback was used")
    if thresholds.get("requireNonDebuggable") and debuggable:
        failures.append(
            "the installed package is debuggable; the baseline was measured on a release build"
        )
    if p50 > thresholds["p50MaxMs"]:
        failures.append(f"P50 {p50:.1f} ms > {thresholds['p50MaxMs']} ms")
    if max_frame > thresholds["maxMs"]:
        failures.append(f"max {max_frame:.1f} ms > {thresholds['maxMs']} ms")

    summary = {
        "device": adb_shell(serial, "getprop ro.product.model").stdout.strip(),
        "package": args.package,
        "debuggable": debuggable,
        "video_uri": video_uri,
        "runs": metrics,
        "p50_frame_ms": round(p50, 1),
        "p90_frame_ms": round(p90, 1),
        "p95_frame_ms": round(p95, 1),
        "max_frame_ms": round(max_frame, 1),
        "passed": not failures,
        "failures": failures,
    }
    summary_path = out_dir / f"summary-{time.strftime('%Y%m%d-%H%M%S')}.json"
    summary_path.write_text(json.dumps(summary, indent=2), encoding="utf-8", newline="\n")

    print(
        f"{'run':>3} {'frame_ms':>9} {'draw_ms':>8} {'recomp_ms':>10} {'max_ms':>7} {'n':>3} "
        "alive fallback"
    )
    for item in metrics:
        draw = "-" if item["draw_ms"] is None else f"{item['draw_ms']:.1f}"
        recompose = "-" if item["recompose_ms"] is None else f"{item['recompose_ms']:.1f}"
        recompose_max = "-" if item["recompose_max_ms"] is None else f"{item['recompose_max_ms']:.1f}"
        print(
            f"{item['run']:>3} {item['frame_ms']:>9.1f} {draw:>8} {recompose:>10} "
            f"{recompose_max:>7} {item['recompose_count']:>3} "
            f"{str(item['alive']):>5} {item['timeout_fallback']}"
        )
    print(
        f"P50={summary['p50_frame_ms']} ms  P90={summary['p90_frame_ms']} ms  "
        f"P95={summary['p95_frame_ms']} ms  max={summary['max_frame_ms']} ms  "
        f"summary={summary_path}"
    )

    if not args.keep_device_files:
        adb_shell(serial, "rm -f /data/misc/perfetto-traces/gyro_run_*.perfetto-trace")
        adb_shell(serial, "rm -f /data/misc/perfetto-configs/gyro_run.pftxt")

    if failures:
        for failure in failures:
            print(f"FAIL: {failure}")
        return 1
    print("PASS: all thresholds satisfied.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
