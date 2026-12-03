"""benchjson: one JSON per benchmark run.

Usage: python3 benchjson.py RUN_DIR --label L [--definition FILE]

Stdlib only. The run folder comes from tools/run.sh. Frame statistics are
taken between measure.start and measure.end, telemetry medians over the same
window. Output is deterministic: sorted keys, no timestamp of its own.
"""

import argparse
import csv
import hashlib
import json
import math
import os
import re
import statistics
import sys

import frames


def _read_frames(path):
    rows = []
    try:
        with open(path) as f:
            for line in f:
                p = line.split()
                if len(p) < 3:
                    continue
                try:
                    rows.append((int(p[0]), float(p[2])))
                except ValueError:
                    continue
    except OSError:
        pass
    return rows


def _window(marks):
    for name in ("measure", "scene"):
        start = None
        for i, m in enumerate(marks):
            if m[0] == name + ".start":
                start = i
        if start is None:
            continue
        end = None
        for m in marks[start + 1:]:
            if m[0] == name + ".end":
                end = m[1]
                break
        if end is None:
            continue          # a run that never closed its window is not a window
        return marks[start][1], end
    return None, None


def _failure(marks):
    """The reason a run ended early, when the driver wrote one into a window's end mark."""
    for m in marks:
        if m[0] in ("measure.end", "scene.end") and len(m) > 2 and m[2] and "failed" in m[2]:
            return m[2]
    return None


def frame_stats(rows, start, end):
    vals = [v for (e, v) in rows if (start is None or e >= start) and (end is None or e <= end) and v > 0]
    vals.sort()
    n = len(vals)
    if n == 0:
        return {"n": 0, "p50": 0.0, "p95": 0.0, "p99": 0.0, "low1": 0.0, "max": 0.0}
    slow = max(1, int(math.ceil(n * 0.01)))
    return {
        "n": n,
        "p50": frames._nearest_rank(vals, 50),
        "p95": frames._nearest_rank(vals, 95),
        "p99": frames._nearest_rank(vals, 99),
        "low1": sum(vals[n - slow:]) / slow,
        "max": vals[-1],
    }


def _number(text):
    try:
        return float(text)
    except (TypeError, ValueError):
        return None


def telemetry(path, start, end):
    try:
        with open(path, newline="") as f:
            r = csv.reader(f)
            header = next(r)
            rows = [dict(zip(header, row)) for row in r if len(row) == len(header)]   # a cut-off last line is dropped
    except (OSError, StopIteration):
        return None
    rows = [row for row in rows
            if (start is None or _number(row.get("epoch_ms")) is None or _number(row["epoch_ms"]) >= start)
            and (end is None or _number(row.get("epoch_ms")) is None or _number(row["epoch_ms"]) <= end)]
    if not rows:
        return None
    out = {}
    for col in header:
        if col in ("epoch_ms", "class"):
            continue
        vals = [x for x in (_number(row.get(col)) for row in rows) if x is not None]
        if vals:
            out[col] = statistics.median(vals)
    classes = {}
    for row in rows:
        c = row.get("class")
        if c:
            classes[c] = classes.get(c, 0) + 1
    if classes:
        out["class"] = sorted(classes, key=lambda c: (-classes[c], c))[0]
    return out


def header(text):
    for line in text.splitlines():
        line = line.strip()
        if "run: " not in line:
            continue
        body = line.split("run: ", 1)[1]
        out = {"revision": None, "java": None, "gc": None, "heapMaxMb": None,
               "os": None, "gpu": None, "driver": None, "resolution": None}
        for part in body.split(", "):
            part = part.strip()
            if part.startswith("revision "):
                out["revision"] = part[len("revision "):]
            elif part.startswith("java "):
                out["java"] = part[len("java "):]
            elif part.startswith("gc "):
                out["gc"] = part[len("gc "):]
            elif part.startswith("heap max "):
                m = re.search(r"\d+", part)
                out["heapMaxMb"] = int(m.group(0)) if m else None
            elif part.startswith("os "):
                out["os"] = part[len("os "):]
            elif part.startswith("gpu "):
                out["gpu"] = part[len("gpu "):]
            elif re.match(r"^\d+x\d+$", part):
                out["resolution"] = part
        return out
    return None


def _digest(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def _expand_overrides(line):
    """The overrides line (Plan 38) as id=value entries, so a key hashes the same in it or on its own line."""
    if not line.startswith("overrides="):
        return [line]
    out = []
    for tok in line[len("overrides="):].replace(",", " ").split():
        if "=" in tok:
            out.append(tok)
        elif len(tok) > 1 and tok[0] in "+-":
            out.append(tok[1:] + ("=true" if tok[0] == "+" else "=false"))
    return out


def settings_hash(path, skip=()):
    try:
        with open(path) as f:
            lines = [line.strip() for line in f]
    except OSError:
        return None
    lines = [line for line in lines if line and not line.startswith("#") and not line.startswith("!")]
    lines = [entry for line in lines for entry in _expand_overrides(line)]
    lines = [line for line in lines if line.split("=", 1)[0].strip() not in skip]
    return _digest("\n".join(sorted(lines)))


def mod_list_hash(path):
    try:
        with open(path) as f:
            for line in f:
                if line.startswith("chosen_mods="):
                    ids = sorted(x.strip() for x in line[len("chosen_mods="):].split(",") if x.strip())
                    return _digest("\n".join(ids))
    except OSError:
        pass
    return None


def switches(path):
    out = {}
    if not path:
        return out
    try:
        with open(path) as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#") or line.startswith("!"):
                    continue
                if "=" in line:
                    k, v = line.split("=", 1)
                    k = k.strip()
                    if k.startswith("set."):
                        out[k[len("set."):]] = v.strip()
    except OSError:
        pass
    return out


def _note_value(marks, name, key):
    for m in reversed(marks):
        if m[0] == name and m[2]:
            for part in m[2].split():
                if part.startswith(key + "="):
                    return part[len(key) + 1:]
    return None


def build(run_dir, label, definition):
    marks = frames.read_marks(_read_lines(os.path.join(run_dir, "marks.out")))
    start, end = _window(marks)
    failure = _failure(marks)
    rows = _read_frames(os.path.join(run_dir, "frames.out"))
    complete = start is not None and failure is None
    if start is None and rows:
        start, end = rows[0][0], rows[-1][0]
    text = _read_text(os.path.join(run_dir, "console.txt")) or _read_text(os.path.join(run_dir, "game-stdout.log"))
    settled = _note_value(marks, "settle.done", "settled")
    sw = switches(definition)
    return {
        "header": header(text),
        "frames": frame_stats(rows, start, end),
        "telemetry": telemetry(os.path.join(run_dir, "telemetry.csv"), start, end),
        "settled": None if settled is None else settled == "true",
        "complete": complete,
        "failure": failure,
        "label": label,
        "settingsHash": settings_hash(os.path.join(run_dir, "PZButter.properties"), set(sw)),
        "modListHash": mod_list_hash(os.path.join(run_dir, "run.opts")),
        "switches": sw,
        "definition": os.path.basename(definition) if definition else None,
    }


def _read_lines(path):
    try:
        with open(path) as f:
            return f.readlines()
    except OSError:
        return []


def _read_text(path):
    try:
        with open(path) as f:
            return f.read()
    except OSError:
        return ""


def main(argv=None):
    p = argparse.ArgumentParser(prog="benchjson")
    p.add_argument("run_dir")
    p.add_argument("--label", required=True)
    p.add_argument("--definition")
    a = p.parse_args(argv)
    data = build(a.run_dir, a.label, a.definition)
    if data["frames"]["n"] == 0:
        sys.stderr.write("benchjson: no frames in the measure window\n")
        raise SystemExit(2)
    sys.stdout.write(json.dumps(data, sort_keys=True, indent=2) + "\n")


if __name__ == "__main__":
    main()
