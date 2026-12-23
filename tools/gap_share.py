#!/usr/bin/env python3
"""Share of the main thread's time per method pattern, read from a run's JFR recording.

usage: gap_share.py RUN_DIR [--top N] [--stacks FILE]     RUN_DIR holds game.jfr and marks.out; FILE gets one line per sample, innermost call first
Reads the main thread's execution samples over 45 s, from 100 s after scene.start. Never run it while a game run measures.
"""
import collections, datetime, pathlib, re, subprocess, sys

PATTERNS = {
    "recipes known": r"isRecipeKnown|getKnownRecipes", "animation recorder": r"isAnimationRecorderActive|updateAnimationRecorder",
    "vehicle chat": r"BaseVehicle\.renderlast", "fake dead": r"IsoZombie\.isFakeDead", "chunk edge": r"ProcessChunkPos",
    "inventory weight": r"getInventoryWeight|getContentsWeight", "food update": r"types\.Food\.update", "lua pairs": r"TableLib\.pairs|KahluaTableImpl\.iterator",
    "loot rolls": r"ItemPickerJava", "map grid": r"IsoMetaGrid", "tile shader starts": r"startTileDepthShader", "tile draws": r"FBORenderCell\.render",
    "game windows": r"UIManager\.(render|update)", "zombie sight": r"IsoZombie\.(updateLOS|spotted)", "scheduler": r"MovingObjectUpdateScheduler",
}


def scene_start(run):
    for line in (run / "marks.out").read_text().splitlines():
        if "scene.start" in line:
            m = re.search(r"\b(1[6-9]\d{11})\b", line)
            if m: return int(m[1]) / 1000
            m = re.search(r"\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d", line)
            if m: return datetime.datetime.fromisoformat(m[0].replace(" ", "T")).timestamp()
    sys.exit(f"no scene.start with a time in {run}/marks.out")


def main():
    run = pathlib.Path(sys.argv[1]); top = int(sys.argv[sys.argv.index("--top") + 1]) if "--top" in sys.argv else 0
    stacks = open(sys.argv[sys.argv.index("--stacks") + 1], "w") if "--stacks" in sys.argv else None
    start = scene_start(run) + 100; day = datetime.datetime.fromtimestamp(start).date()
    out = subprocess.Popen(["jfr", "print", "--events", "jdk.ExecutionSample", "--stack-depth", "64", str(run / "game.jfr")], stdout=subprocess.PIPE, text=True)
    total, hits, own, seen = 0, collections.Counter(), collections.Counter(), collections.Counter()
    frames, when, thread, in_stack = [], None, "", False
    for line in out.stdout:
        s = line.strip()
        if s.startswith("jdk.ExecutionSample"): frames, when, thread = [], None, ""
        elif s.startswith("startTime"):
            t = re.search(r"(\d\d):(\d\d):(\d\d)(?:\.(\d+))?", s)
            if t:
                when = datetime.datetime.combine(day, datetime.time(*map(int, t.groups()[:3]))).timestamp()
                if when < start - 43200: when += 86400
        elif s.startswith("sampledThread"): thread = s
        elif s.startswith("stackTrace"): in_stack = True
        elif in_stack and s.startswith("]"):
            in_stack = False
            if '"MainThread"' in thread and when and start <= when < start + 45:
                total += 1; text = "\n".join(frames)
                for k, p in PATTERNS.items():
                    if re.search(p, text): hits[k] += 1
                names = [f.split("(")[0] for f in frames]
                if stacks: stacks.write(";".join(names) + "\n")
                if names: own[names[0]] += 1
                seen.update(set(names))
        elif in_stack: frames.append(s)
    if not total: sys.exit("no main thread samples in the window")
    print(f"{run.parent.name}/{run.name}: {total} main thread samples")
    for k in PATTERNS: print(f"  {k}: {100 * hits[k] / total:.2f} %")
    if top:
        print("  own time:"); [print(f"    {100 * n / total:5.2f} %  {m}") for m, n in own.most_common(top)]
        print("  with callees:"); [print(f"    {100 * n / total:5.2f} %  {m}") for m, n in seen.most_common(top * 3)]


if __name__ == "__main__": main()
