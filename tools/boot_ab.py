#!/usr/bin/env python3
"""Plan 30 Task 8: boot A/B summary. DIR holds one folder per arm, each with run folders that hold bootstacks.out and console.txt
(`tools/boot-ab.sh` makes them; arms named cold-* are warm-up runs and are not counted).
Per arm: the median wall seconds of each window between marks and of the whole boot, the change against the arm named `off`,
whether the `listhash` / `luahash` lines equal the off arm's, and the verify `differ` count from the `bootDirCache:` log line.
Usage: boot_ab.py DIR"""
import os
import re
import statistics
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rundir

WINDOWS = ["premain>game.loadMods", "game.loadMods>zb.loadMods", "zb.loadMods>lua.loadDirBase", "lua.loadDirBase>menu", "menu>world.enter"]
NAMES = ["premain", "game.loadMods", "zb.loadMods", "lua.loadDirBase", "menu", "world.enter"]


def marks(path):
    m = {}
    if not os.path.exists(path):   # a run still in progress
        return m
    for line in open(path, encoding="utf-8", errors="replace"):
        if line.startswith("m "):
            _, ms, name = line.split()
            m[name] = int(ms)
    return m


def _hashes_lines(lines):
    return [re.sub(r"^.*\[PZButter\] ", "", l.rstrip("\n")) for l in lines if re.search(r"\[PZButter\] (listhash|luahash) ", l)]


def _differ_lines(lines):
    n = 0
    for l in lines:
        m = re.search(r"bootDirCache: \d+ answers, \d+ verified, (\d+) differ", l)
        if m:
            n += int(m.group(1))
    return n


def hashes(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return _hashes_lines(f)


def differ(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return _differ_lines(f)


def summarize(root):
    arms = {}
    for arm in sorted(os.listdir(root)):
        if arm.startswith("cold-") or arm.startswith("warm-") or not os.path.isdir(os.path.join(root, arm)):
            continue
        runs = sorted(os.path.join(root, arm, r) for r in os.listdir(os.path.join(root, arm)))
        per = {w: [] for w in WINDOWS + ["total"]}
        hs, d, failed = [], 0, 0
        for r in runs:
            m = marks(os.path.join(r, "bootstacks.out"))
            if "world.enter" not in m:   # the game died before the world: counted, not averaged
                failed += 1
                continue
            for i, w in enumerate(WINDOWS):
                if NAMES[i] in m and NAMES[i + 1] in m:   # a run from before the menu mark has no menu windows
                    per[w].append((m[NAMES[i + 1]] - m[NAMES[i]]) / 1000)
            per["total"].append(m["world.enter"] / 1000)
            console = rundir.RunDir(r).console_lines()
            hs.append(_hashes_lines(console))
            d += _differ_lines(console)
        if len(runs) == failed:   # nothing finished yet (or every run died): no row
            continue
        arms[arm] = {"windows": {w: round(statistics.median(v), 3) for w, v in per.items() if v}, "runs": len(runs) - failed, "failed": failed, "hashes": hs, "differ": d}
    base = arms.get(os.environ.get("BOOT_AB_BASE", "off"))   # lugli-ab.sh scores against lugli-only
    for a in arms.values():
        a["delta"], a["pct"] = {}, {}
        ids = {l.split()[1] for l in base["hashes"][0] if l.startswith("listhash ")} if base and base["hashes"] else set()
        # an arm that adds a mod has that mod's listhash line too: compare only the mods the stock arm has (and luahash)
        keep = lambda h: [l for l in h if not l.startswith("listhash ") or l.split()[1] in ids]
        a["vacuous"] = all(re.search(r" n=0$", l) for h in a["hashes"] for l in h) if any(a["hashes"]) else True
        a["parity"] = base is not None and bool(base["hashes"]) and all(keep(h) == base["hashes"][0] for h in a["hashes"])
        if base:
            for w, v in a["windows"].items():
                a["delta"][w] = round(v - base["windows"][w], 3)
                a["pct"][w] = round(100 * (v - base["windows"][w]) / base["windows"][w], 1) if base["windows"][w] else 0.0
    return arms


def report(root):
    res = summarize(root)
    cols = [c for c in WINDOWS + ["total"] if any(c in a["windows"] for a in res.values())]
    print("arm".ljust(8), "runs", *[c.split(">")[-1][:14].rjust(15) for c in cols], " parity differ failed")
    for arm, a in res.items():
        cells = [f"{a['windows'].get(c, 0):7.1f} {a['pct'].get(c, 0):+5.1f}%" for c in cols]
        print(arm.ljust(8), str(a["runs"]).rjust(4), *cells, "  ", ("VACUOUS" if a.get("vacuous") else "ok" if a["parity"] else "DIFF"), "  ", a["differ"], "  ", a["failed"])


if __name__ == "__main__":
    report(sys.argv[1])
