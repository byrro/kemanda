#!/usr/bin/env python3
"""Summarizes cover latency from the prototype's event log (events.jsonl)."""
import json
import statistics
import sys


def pct(xs, p):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(round(p / 100 * (len(xs) - 1))))]


events = [json.loads(l) for l in open(sys.argv[1]) if l.strip()]
by_kind = {}
for e in events:
    if e["type"] == "cover_shown":
        by_kind.setdefault(e["kind"], []).append(e)
detected = [e["eventToDetectedMs"] for e in events if e["type"] == "detected"]
if detected:
    print(f"detected   n={len(detected)} median={statistics.median(detected):.0f} ms "
          f"p90={pct(detected, 90)} max={max(detected)}")
for kind, es in by_kind.items():
    shown = [e["eventToShownMs"] for e in es]
    print(f"{kind:8s}   n={len(shown)} median={statistics.median(shown):.0f} ms "
          f"p90={pct(shown, 90)} max={max(shown)}  (app opened -> cover drawn)")
for t in ("screen_error", "overlay_error", "poll_error", "fgs_start_error"):
    n = sum(1 for e in events if e["type"] == t)
    if n:
        print(f"{t}: {n}")
