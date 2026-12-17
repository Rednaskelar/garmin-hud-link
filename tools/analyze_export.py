"""Cross-check one diagnostics export: nav records (icon story) vs wire direction frames.

Usage:
    python tools/analyze_export.py path/to/extracted-export

The directory must contain `nav-dumps.jsonl` and `hud-packets.log` (unzip a
`garminhud-recon-*.zip` first). The output contains real route data — treat it as
personal data and do not paste it into a public issue without redaction.
"""
import collections
import json
import os
import re
import sys
from datetime import datetime


def t(ms):
    return datetime.fromtimestamp(ms / 1000).strftime("%H:%M:%S")


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        return 1
    d = sys.argv[1]
    records_path = os.path.join(d, "nav-dumps.jsonl")
    packets_path = os.path.join(d, "hud-packets.log")
    if not os.path.isfile(records_path) or not os.path.isfile(packets_path):
        print(f"Missing nav-dumps.jsonl or hud-packets.log in {d}")
        return 1

    recs = [json.loads(line) for line in open(records_path, encoding="utf-8") if line.strip()]
    recs.sort(key=lambda r: r.get("timeMs", 0))
    print(f"records: {len(recs)}  removed: {sum(1 for r in recs if r.get('removed'))}")

    matched = collections.Counter()
    misses = 0
    rows = []
    for r in recs:
        if r.get("removed"):
            continue
        diag = r.get("iconDiag") or ""
        m = re.search(r"matched (\S+) \(iou=([\d.]+)\)", diag)
        b = re.search(r"best (\S+) \(iou=([\d.]+)\)", diag)
        res = r.get("iconResName")
        name = res or (m.group(1) if m else None)
        if m:
            matched[(m.group(1), round(float(m.group(2)), 2))] += 1
        if not m and not res:
            misses += 1
        rows.append(
            (
                r.get("timeMs"),
                r.get("title"),
                (r.get("text") or "")[:44],
                name,
                m.group(2) if m else (b.group(2) if b else "-"),
            )
        )

    print("== matched families (name, iou) x count ==")
    for (n, i), c in matched.most_common():
        print(f"  {c:4d}  {n}  iou={i}")
    print(f"records with no resId and no match: {misses}")
    print()
    print("== per-record timeline (title | text | icon | iou) ==")
    for ms, title, text, name, iou in rows:
        print(f"{t(ms)}  {str(title)[:12]:12s} | {text:44s} | {str(name)[:34]:34s} | {iou}")

    # ---- wire direction frames ----
    print()
    print("== direction frames on the wire (cmd 0x01) ==")
    prev = None
    for line in open(packets_path, encoding="utf-8", errors="replace"):
        m = re.match(r"(\d\d:\d\d:\d\d)\.\d+\s+\[tx\].*?([0-9A-F ]{2,})\s+\((\d+) B\)", line.strip())
        if not m:
            continue
        hexs = m.group(2).split()
        try:
            i = hexs.index("55")
            payload = hexs[i + 2:]  # skip 15
        except ValueError:
            continue
        if not payload or payload[0] != "01":
            continue
        cmd, typ, rb, ang = (payload + ["00"] * 4)[:4]
        sig = (typ, rb, ang)
        if sig != prev:
            print(f"  {m.group(1)}  type=0x{typ} rb=0x{rb} angle=0x{ang}")
            prev = sig
    return 0


if __name__ == "__main__":
    sys.exit(main())
