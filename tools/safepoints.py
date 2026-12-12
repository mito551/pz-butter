#!/usr/bin/env python3
"""Safepoints per type from a JVM log written with -Xlog:safepoint (run.sh's gc.log): count, total ms, longest ms.

usage: safepoints.py <gc.log> [--split SECONDS]
--split prints the safepoints before and after that JVM uptime separately (for example boot vs play). C-283 / R-291.
"""
import argparse
import re

LINE = re.compile(r'\]\[([0-9.]+)s\].*Safepoint "(\w+)".*Total: (\d+) ns')


def tally(path, split):
    """Returns (before, after): {type: (count, total_ms, max_ms)}; with split None everything is in before."""
    parts = ({}, {})
    with open(path, errors="replace") as f:
        for line in f:
            m = LINE.search(line)
            if not m:
                continue
            t, kind, ms = float(m.group(1)), m.group(2), int(m.group(3)) / 1e6
            d = parts[1 if split is not None and t >= split else 0]
            n, tot, mx = d.get(kind, (0, 0.0, 0.0))
            d[kind] = (n + 1, round(tot + ms, 4), round(max(mx, ms), 4))
    return parts


def show(title, d):
    print(title)
    for kind, (n, tot, mx) in sorted(d.items(), key=lambda kv: -kv[1][1]):
        print(f"  {kind:28} {n:6}  total {tot:10.1f} ms  max {mx:8.1f} ms")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("log")
    ap.add_argument("--split", type=float)
    a = ap.parse_args()
    before, after = tally(a.log, a.split)
    if a.split is None:
        show("all", before)
    else:
        show(f"before {a.split:g} s", before)
        show(f"after {a.split:g} s", after)


if __name__ == "__main__":
    main()
