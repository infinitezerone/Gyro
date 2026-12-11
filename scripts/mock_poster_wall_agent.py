#!/usr/bin/env python3
"""
Mock layout agent for the Gyro poster wall.

Stands in for a real LLM-backed agent so the client path can be exercised end to end
without a model, a key, or a network round trip. It speaks the same contract the real
agent will: a small JSON request describing the library's *shape*, a `PosterWallLayout`
JSON response.

Contract
--------
Request  POST /poster-wall
    {
      "schemaVersion": 1,
      "query": "紧凑一点，按文件夹分组",
      "library": {
        "total": 1234,
        "folders": [{"name": "Movies", "count": 120}, ...]
      }
    }

Response 200
    {
      "schemaVersion": 1,
      "columns": 4,
      "sections": [
        {"id": "ai", "title": null, "grouping": "ByFolder",
         "sort": "NameAsc", "limit": null, "showDuration": true}
      ]
    }

Anything the mock cannot map falls back to the shipped default, which is the same thing a
real agent should do rather than inventing a layout it cannot justify.

Usage
-----
    python3 scripts/mock_poster_wall_agent.py            # 0.0.0.0:8787
    python3 scripts/mock_poster_wall_agent.py --port 9000 --delay 0.2

Then point the app at `http://<laptop-lan-ip>:8787/poster-wall`, or on an emulator at
`http://10.0.2.2:8787/poster-wall` (10.0.2.2 is the host loopback).
"""

from __future__ import annotations

import argparse
import json
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DEFAULT_LAYOUT = {
    "schemaVersion": 1,
    "columns": 3,
    "sections": [
        {
            "id": "default",
            "title": None,
            "grouping": "All",
            "sort": "DateModifiedDesc",
            "limit": None,
            "showDuration": True,
        }
    ],
}

# Order matters: the first rule whose keywords match wins, so put the more specific
# intents (density) before the broad ones (grouping).
COLUMN_RULES = [
    ((("紧凑", "密", "小卡", "多列", "compact", "dense"), 5),),
    ((("大图", "大字", "大封面", "宽松", "少列", "hero", "large"), 2),),
]

GROUPING_RULES = (
    ("ByFolder", ("文件夹", "目录", "分组", "按季", "每季", "folder", "group", "season")),
)

SORT_RULES = [
    ("NameAsc", ("名称", "名字", "字母", "name", "alphabet")),
    ("DurationDesc", ("时长", "长度", "duration", "length")),
    ("DateModifiedDesc", ("最新", "最近", "时间", "date", "recent")),
]


def decide(payload: dict) -> tuple[dict, str]:
    """Map a request onto a layout plus a one-line explanation for the log."""
    query = str(payload.get("query") or "")
    folders = (payload.get("library") or {}).get("folders") or []
    haystack = query.lower()

    columns = DEFAULT_LAYOUT["columns"]
    for rules in COLUMN_RULES:
        for keywords, value in rules:
            if any(k.lower() in haystack for k in keywords):
                columns = value
                break

    grouping = "All"
    for value, keywords in GROUPING_RULES:
        if any(k.lower() in haystack for k in keywords):
            grouping = value
            break

    sort = DEFAULT_LAYOUT["sections"][0]["sort"]
    for value, keywords in SORT_RULES:
        if any(k.lower() in haystack for k in keywords):
            sort = value
            break

    # A single-folder library gains nothing from splitting into sections, so the mock
    # declines the request instead of producing one header per one folder.
    if grouping == "ByFolder" and len(folders) < 2:
        grouping = "All"

    # Only label the section when it is a single block; with ByFolder the folder name is
    # already the title and a second one would just repeat it.
    title = None if grouping == "ByFolder" else f"AI · {columns} 列"

    layout = {
        "schemaVersion": 1,
        "columns": columns,
        "sections": [
            {
                "id": "ai",
                "title": title,
                "grouping": grouping,
                "sort": sort,
                "limit": None,
                "showDuration": True,
            }
        ],
    }
    reason = f"columns={columns} grouping={grouping} sort={sort} folders={len(folders)}"
    return layout, reason


class Handler(BaseHTTPRequestHandler):
    delay = 0.0

    def do_GET(self) -> None:  # noqa: N802 - stdlib naming
        if self.path.rstrip("/") in ("/health", ""):
            self._send(200, {"ok": True})
        else:
            self._send(404, {"error": "unknown path"})

    def do_POST(self) -> None:  # noqa: N802 - stdlib naming
        if not self.path.startswith("/poster-wall"):
            self._send(404, {"error": "unknown path"})
            return

        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            payload = json.loads(raw.decode("utf-8"))
        except json.JSONDecodeError as error:
            self._send(400, {"error": f"bad json: {error}"})
            return

        if self.delay:
            time.sleep(self.delay)

        layout, reason = decide(payload)
        print(
            f"  query={payload.get('query')!r} total={payload.get('library', {}).get('total')} -> {reason}",
            flush=True,
        )
        self._send(200, layout)

    def _send(self, status: int, body: dict) -> None:
        encoded = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)

    def log_message(self, fmt: str, *args) -> None:  # keep stdout readable
        return


def main() -> None:
    parser = argparse.ArgumentParser(description="Mock Gyro poster-wall layout agent.")
    parser.add_argument("--host", default="0.0.0.0", help="bind address (default 0.0.0.0)")
    parser.add_argument("--port", type=int, default=8787, help="bind port (default 8787)")
    parser.add_argument(
        "--delay",
        type=float,
        default=0.6,
        help="seconds to stall before answering, so the client's loading state is visible",
    )
    args = parser.parse_args()

    Handler.delay = args.delay
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"mock poster-wall agent listening on http://{args.host}:{args.port}/poster-wall")
    print("  emulator: http://10.0.2.2:%d/poster-wall" % args.port)
    print("  Ctrl-C to stop\n")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nstopped")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
