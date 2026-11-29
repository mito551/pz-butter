"""compare: deltas between benchmark runs with the acceptance rule.

Usage:
    python3 compare.py A.json... --vs B.json...
    python3 compare.py RUN_DIR...            (group by label, first label is the baseline)

Each JSON comes from benchjson.py. Lower is better. A candidate is an
improvement only when p50 improves by at least max(3 %, 2 x the baseline
spread) and p99 does not get worse.
"""

import argparse
import json
import os
import glob
import sys
import statistics

FRAME_METRICS = ("p50", "p95", "p99", "low1")


def _expand(paths):
    out = []
    for p in paths:
        if os.path.isdir(p):
            out.extend(sorted(glob.glob(os.path.join(p, "*.json"))))
        else:
            out.append(p)
    return out


def _load(paths):
    runs = []
    for p in paths:
        with open(p) as f:
            r = json.load(f)
        # A run that never closed its measure window is not a measurement: the driver writes the reason into the
        # end mark, and a run that died early would otherwise look like a short but fast window.
        if r.get("complete") is False:
            print("compare: %s did not finish its window (%s); ignoring it"
                  % (p, r.get("failure") or "no end mark"), file=sys.stderr)
            continue
        runs.append(r)
    return runs


def _groups(runs):
    order, groups = [], {}
    for r in runs:
        label = r.get("label") or "run"
        if label not in groups:
            order.append(label)
            groups[label] = []
        groups[label].append(r)
    return [(label, groups[label]) for label in order]


def _metric_values(run):
    out = {}
    for k in FRAME_METRICS:
        v = run.get("frames", {}).get(k)
        if isinstance(v, (int, float)):
            out[k] = float(v)
    for k, v in (run.get("telemetry") or {}).items():
        if k != "class" and isinstance(v, (int, float)):
            out[k] = float(v)
    return out


def _summary(runs):
    per_run = [_metric_values(r) for r in runs]
    keys = []
    for m in per_run:
        for k in m:
            if k not in keys:
                keys.append(k)
    out = {}
    for k in keys:
        vals = [m[k] for m in per_run if k in m]
        if vals:
            out[k] = (statistics.median(vals), min(vals), max(vals))
    return out


def _overlap(a, b):
    return max(a[1], b[1]) <= min(a[2], b[2])


def _delta(base, cand):
    if base == 0:
        return 0.0
    return (cand - base) / base * 100.0


def _verdict(base, cand):
    if "p50" not in base or "p50" not in cand:
        return "no change", ""
    if _overlap(base["p50"], cand["p50"]):
        return "no change", "noise"
    p50 = _delta(base["p50"][0], cand["p50"][0])
    spread = 0.0
    if base["p50"][0] > 0:
        spread = (base["p50"][2] - base["p50"][1]) / base["p50"][0] * 100.0
    bar = max(3.0, 2.0 * spread)
    note = ""
    p99_worse = "p99" in base and "p99" in cand and cand["p99"][0] > base["p99"][0]
    if p50 <= -bar:
        if p99_worse:
            note = "p99 worsened"
            return "no change", note
        return "improvement", "p50 %+.1f %%" % p50
    if p50 >= bar:
        return "regression", "p50 %+.1f %%" % p50
    return "no change", "p50 %+.1f %% (needs %.1f %%)" % (p50, bar)


def _row(name, base, cand):
    b, c = base[name], cand[name]
    flag = "noise" if _overlap(b, c) else ""
    return "%-12s %-24s %-24s %8.1f%%  %s" % (
        name,
        "%.3f (%.3f-%.3f)" % b,
        "%.3f (%.3f-%.3f)" % c,
        _delta(b[0], c[0]),
        flag,
    )


def _warnings(baseline_runs, candidate_runs):
    out = []
    bset = {r.get("settingsHash") for r in baseline_runs}
    cset = {r.get("settingsHash") for r in candidate_runs}
    if bset != cset:
        out.append("warning: settingsHash differs between the groups")
    bmods = {r.get("modListHash") for r in baseline_runs}
    cmods = {r.get("modListHash") for r in candidate_runs}
    if bmods != cmods:
        out.append("warning: modListHash differs between the groups")
    for r in baseline_runs + candidate_runs:
        if r.get("settled") is False:
            out.append("warning: run not settled: %s" % (r.get("label") or "run"))
    return out


def main(argv=None):
    p = argparse.ArgumentParser(prog="compare")
    p.add_argument("baseline", nargs="+")
    p.add_argument("--vs", nargs="+")
    p.add_argument("--require-improvement", action="store_true")
    a = p.parse_args(argv)

    base_runs = _load(_expand(a.baseline))
    if not base_runs:
        raise SystemExit(2)
    if a.vs:
        cand_runs = _load(_expand(a.vs))
        if not cand_runs:
            raise SystemExit(2)   # every candidate was incomplete: no verdict, not a silent pass
        base_groups = _groups(base_runs)
        if len(base_groups) > 1:
            raise SystemExit("compare: the baseline needs one label, got %s" % ", ".join(g[0] for g in base_groups))
        base_label = base_groups[0][0]
        candidates = _groups(cand_runs)
    else:
        groups = _groups(base_runs)
        base_label, base_runs = groups[0]
        candidates = groups[1:]

    base = _summary(base_runs)
    improved = False
    first = True
    for label, runs in candidates:
        cand = _summary(runs)
        for w in _warnings(base_runs, runs):
            print(w)
        if not first:
            print()
        first = False
        print("== %s vs %s" % (base_label, label))
        for name in list(FRAME_METRICS) + sorted(k for k in base if k not in FRAME_METRICS):
            if name in base and name in cand:
                print(_row(name, base, cand))
        verdict, note = _verdict(base, cand)
        print("verdict: %s%s" % (verdict, " (%s)" % note if note else ""))
        improved = improved or verdict == "improvement"

    if a.require_improvement and not improved:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
