#!/usr/bin/env python3
"""MainThread inclusive shares of one run's scene window (C-302 / C-301 reads).
usage: jfr_mainthread.py RUN_DIR [THREAD]   (RUN_DIR has game.jfr and marks.out; THREAD defaults to main)
Uses `jfr print --begin/--end` on the scene.start..scene.end marks, counts jdk.ExecutionSample stacks of the thread, and prints the share of
samples whose stack holds each category pattern, then the top inclusive classes."""
import collections, datetime, re, subprocess, sys
from pathlib import Path

CATEGORIES = [
    ("render prep (FBORenderCell)", r"zombie\.iso\.fboRenderChunk\.FBORenderCell\."),
    ("fog", r"ImprovedFog|FogShader|fogMask"),
    ("translucent / see-through", r"[Tt]ranslucent|SeeThrough|cutaway|Cutaway"),
    ("zombie update scheduler", r"MovingObjectUpdateScheduler"),
    ("lighting", r"LightingJNI|LightingThread|IsoLightSource|LightInfo"),
    ("postupdate", r"postupdate|PostUpdate"),
    ("Lua", r"se\.krka\.kahlua|LuaManager|LuaEventManager"),
    ("model / skinned render", r"zombie\.core\.skinnedmodel|ModelManager|ModelSlot"),
    ("sprite renderer", r"zombie\.core\.SpriteRenderer|SpriteRenderState"),
    ("GL calls", r"org\.lwjgl\.opengl|IndieGL"),
    ("Viewpoint", r"(^|\.)viewpoint\."),
    ("PZ Butter", r"pzbutter\."),
]


def window(run):
    marks = {}
    for line in (run / "marks.out").read_text().splitlines():
        p = line.split()
        if len(p) == 3 and p[0] == "mark": marks[p[1]] = int(p[2])
    a, b = marks["scene.start"], marks["scene.end"]
    local = lambda ms: datetime.datetime.fromtimestamp(ms / 1000)   # `jfr print` shows startTime in the machine's zone
    return local(a), local(b)


def samples(jfr, begin, end, thread):
    out = subprocess.run(["jfr", "print", "--events", "jdk.ExecutionSample", "--stack-depth", "96", str(jfr)],
                         capture_output=True, text=True, check=True).stdout
    for block in out.split("jdk.ExecutionSample {")[1:]:
        m = re.search(r'sampledThread = "([^"]*)"', block)
        if not m or m[1] != thread: continue
        t = re.search(r"startTime = (\d+):(\d+):(\d+)\.(\d+) \((\d+)-(\d+)-(\d+)\)", block)
        when = datetime.datetime(int(t[5]), int(t[6]), int(t[7]), int(t[1]), int(t[2]), int(t[3]), int(t[4]) * 1000)
        if not (begin <= when <= end): continue
        st = block.split("stackTrace = [", 1)[1].split("]", 1)[0]
        yield [l.strip().split(" line:")[0] for l in st.splitlines() if l.strip() and l.strip() != "..."]


def main(argv):
    run = Path(argv[0]); thread = argv[1] if len(argv) > 1 else "main"
    b, e = window(run)
    all_samples = list(samples(run / "game.jfr", b, e, thread))
    n = len(all_samples)
    if not n: print(f"no samples of {thread!r} in {b}..{e}"); return 1
    print(f"{run.name}: {n} samples of {thread!r} in the scene window {b:%H:%M:%S} .. {e:%H:%M:%S}")
    for name, pat in CATEGORIES:
        rx = re.compile(pat)
        k = sum(1 for s in all_samples if any(rx.search(f) for f in s))
        print(f"  {name:32s} {100.0 * k / n:5.1f} %")
    incl = collections.Counter()
    for s in all_samples:
        for cls in {f.rsplit(".", 1)[0] for f in s}: incl[cls] += 1
    print("  top inclusive classes:")
    for cls, k in incl.most_common(25): print(f"    {100.0 * k / n:5.1f} %  {cls}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
