#!/usr/bin/env python3
"""C-241 layer 2: read the console of ONE launch with PZ Butter and Lugli (and Chad when present) and check that neither side is broken.
usage: compat_runtime.py RUN_DIR [--alone RUN_DIR_OF_LUGLI_ALONE] [--chad-aside FILE]
RUN_DIR holds console.txt (tools/run.sh copies it). Exit 1 on any FAIL; WARN lines are advice.
Checks: (1) no PZ Butter guard tripped ("off after repeated failures"), no ZombieBuddy transform error on a pzbutter class;
(2) every Lugli part the coordination table gives to Lugli (Side.LUGLI) logs `[FastLoading/<part>] ok`, never `off`;
(3) every part given to PZ Butter (Side.PZB) logs `off` on Lugli's side and our `lugliCoord ... Lugli parts off:` line names it;
(4) with --alone: every part that logged ok in the Lugli-alone run still logs ok here;
(5) Chad's aside file (chad-optimizer-aside.txt) is empty, else listed as WARN."""
import re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE_ZB_ERRORS = {"viewpoint.interact.LootTargets"}   # a known Viewpoint addon error, present without PZ Butter's help


def table_sides(path=None):
    """part -> 'LUGLI' | 'PZB' | 'OFF' | 'KEEP' for every LugliCoord.TABLE row (default sides; devLugliSide pairings change them per run),
    from build/coord-sides.tsv (Dump coord, written by build.sh)."""
    out = {}
    for line in (path or ROOT / "build" / "coord-sides.tsv").read_text().splitlines():
        who, part, side = line.split("\t")
        if who == "lugli":
            out[part] = side
    return out


def fastloading(console):
    """part -> last 'ok' or 'off' the Lugli Fast Loading line said."""
    out = {}
    for m in re.finditer(r"\[FastLoading/(\w+)\] (ok|off)\b", console):
        out[m[1]] = m[2]
    return out


def check(console, sides, alone_console=None, aside=""):
    fails, warns = [], []
    for m in re.finditer(r"(\w+) off after repeated failures", console):
        fails.append(f"PZ Butter guard tripped: {m[0]}")
    for m in re.finditer(r"ERROR transforming ([\w.$]+):", console):
        cls = m[1]
        if "pzbutter" in cls: fails.append(f"ZombieBuddy transform error on our class {cls}")
        elif cls not in BASELINE_ZB_ERRORS: warns.append(f"ZombieBuddy transform error on {cls} (not in the known baseline)")
    fl = fastloading(console)
    if not fl: warns.append("no [FastLoading/...] line at all: Lugli Fast Loading is not loaded in this run")
    offs = set()
    for m in re.finditer(r"Lugli parts off: ([\w.,]*)", console):
        offs |= {p.replace("fastloading.", "") for p in m[1].split(",") if p}
    for part, side in sorted(sides.items()):
        got = fl.get(part)
        if side == "LUGLI" and got == "off": fails.append(f"{part}: given to Lugli but Lugli says off (we or its crash guard stood it aside)")
        if side == "PZB" and fl and got == "ok": fails.append(f"{part}: given to PZ Butter but Lugli still runs it (both on, or the off value came too late)")
        if side == "PZB" and part not in offs and fl: warns.append(f"{part}: PZB side, but our 'Lugli parts off' line does not name it")
    if alone_console is not None:
        alone = fastloading(alone_console)
        for part, v in sorted(alone.items()):
            if v == "ok" and sides.get(part) == "LUGLI" and fl.get(part) != "ok": fails.append(f"{part}: ok with Lugli alone, not ok with both")
    if aside.strip(): warns.append("Chad's aside file is not empty: " + " ".join(aside.split())[:200])
    return fails, warns


def main(argv):
    if not argv: print(__doc__); return 2
    run = Path(argv[0]); alone = aside = None
    i = 1
    while i < len(argv):
        if argv[i] == "--alone": alone = (Path(argv[i + 1]) / "console.txt").read_text(errors="replace"); i += 2
        elif argv[i] == "--chad-aside": aside = Path(argv[i + 1]).read_text(errors="replace") if Path(argv[i + 1]).exists() else ""; i += 2
        else: i += 1
    console = (run / "console.txt").read_text(errors="replace")
    fails, warns = check(console, table_sides(), alone, aside or "")
    for w in warns: print("WARN ", w)
    for f in fails: print("FAIL ", f)
    print(f"compat runtime: {len(fails)} fail, {len(warns)} warn")
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
