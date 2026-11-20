#!/usr/bin/env python3
"""Read Zomboid/pzbutter/bootstacks.out (BootSampler): per window between marks, the wall seconds, the most frequent
leaf frames and the most frequent frames anywhere on the stack. Usage: bootstacks.py FILE [--top N]"""
import argparse
from collections import Counter


def analyze(lines, top):
    """One dict per window between two marks: name, seconds, samples, leaves, anywhere (share = count / samples)."""
    windows, cur = [], None
    for line in lines:
        kind, _, rest = line.rstrip("\n").partition(" ")
        if kind == "m":
            ms, _, name = rest.partition(" ")
            ms = int(ms)
            if cur is not None:
                cur["end"], cur["name"] = ms, cur["name"] + ">" + name
                windows.append(cur)
            cur = {"name": name, "start": ms, "samples": 0, "leaf": Counter(), "any": Counter()}
        elif kind == "s" and cur is not None:
            _, _, stack = rest.partition(" ")
            frames = [f for f in stack.split(";") if f]
            cur["samples"] += 1
            if frames:
                cur["leaf"][frames[0]] += 1
            cur["any"].update(list(dict.fromkeys(frames)))   # once per sample, first-seen order
    out = []
    for w in windows:
        out.append({"name": w["name"], "seconds": round((w["end"] - w["start"]) / 1000, 3), "samples": w["samples"],
                    "leaves": w["leaf"].most_common(top), "anywhere": w["any"].most_common(top)})
    return out


def report(lines, top):
    for w in analyze(lines, top):
        print(f"{w['name']} {w['seconds']:g} s ({w['samples']} samples)")
        for label, rows in (("leaf", w["leaves"]), ("anywhere", w["anywhere"])):
            for frame, n in rows:
                print(f"  {label:8} {frame} {100 * n / w['samples']:.0f}%")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("file")
    ap.add_argument("--top", type=int, default=10)
    a = ap.parse_args()
    with open(a.file) as f:
        report(f.read().splitlines(), a.top)
