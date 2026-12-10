#!/usr/bin/env python3
"""Whole-process stalls against the host (C-152).

usage: stalls.py <run dir> [--over MS] [--window S]

Reads frames.out (<epoch ms> <frame no> <ms since the last frame started> <ms in the frame step> <main-thread CPU ms>) and
host.log (<epoch ms> <MemAvailable MB> <SwapFree MB> <psi memory some avg10> <psi memory full avg10> <psi io some avg10> <load1>,
written once a second by play.sh). Lists every frame interval over --over ms (250) with the nearest host sample, then counts the
stalls with memory pressure (psi memory `some` above 5) or swap-free dropping in the --window seconds (5) before them.
"""
import bisect
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rundir

SWAP_DROP_MB = 50   # a fall of swap-free this big in the window counts as swapping


def read(path, n):
    rows = []
    with open(path) as f:
        for line in f:
            p = line.split()
            if len(p) >= n:
                try:
                    rows.append([float(x) for x in p[:n]])
                except ValueError:
                    pass
    return rows


def analyse(frames, host, over=250.0, window=5.0):
    """-> (stalls, summary). A stall: (epoch, interval, step, nearest sample or None, pressure, swapDrop, flagged)."""
    host = sorted(host)
    times = [h[0] for h in host]
    stalls = []
    for t, _no, interval, step, _cpu in frames:
        if interval <= over:
            continue
        near = None
        pressure, drop = 0.0, 0.0
        if host:
            i = bisect.bisect_left(times, t)
            cands = [host[j] for j in (i - 1, i) if 0 <= j < len(host)]
            near = min(cands, key=lambda h: abs(h[0] - t))
            lo = bisect.bisect_left(times, t - window * 1000)
            hi = bisect.bisect_right(times, t)
            win = host[lo:hi]
            if win:
                pressure = max(h[3] for h in win)
                drop = win[0][2] - min(h[2] for h in win)
        flagged = pressure > 5 or drop >= SWAP_DROP_MB
        stalls.append((t, interval, step, near, pressure, drop, flagged))
    n = len(stalls)
    hit = sum(1 for s in stalls if s[6])
    return stalls, {"stalls": n, "withHostPressure": hit, "withoutHost": n - hit,
                    "worst": max((s[1] for s in stalls), default=0.0), "hostSamples": len(host)}


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    opt = dict(a.lstrip("-").split("=", 1) for a in argv if a.startswith("--") and "=" in a)
    if len(args) != 1:
        print(__doc__)
        return 2
    d = args[0]
    over, window = float(opt.get("over", 250)), float(opt.get("window", 5))
    frames = rundir.RunDir(d).frame_rows()
    try:
        host = read(f"{d}/host.log", 7)
    except OSError:
        host = []
        print("no host.log: stalls are listed without host samples")
    stalls, sm = analyse(frames, host, over, window)
    print(f"{'epoch ms':>15} {'interval':>9} {'step':>8}  {'swapFreeMB':>10} {'psiMemSome':>10} {'psiIoSome':>9}  window: psi max / swap drop MB")
    for t, interval, step, near, pressure, drop, flagged in stalls:
        h = f"{near[2]:10.0f} {near[3]:10.2f} {near[5]:9.2f}" if near else f"{'-':>10} {'-':>10} {'-':>9}"
        print(f"{t:15.0f} {interval:9.1f} {step:8.1f}  {h}  {pressure:5.2f} / {drop:6.0f}{'  <-- host' if flagged else ''}")
    print(f"\n{sm['stalls']} frame intervals over {over:.0f} ms (worst {sm['worst']:.0f} ms), {sm['hostSamples']} host samples;"
          f" {sm['withHostPressure']} had psi memory some > 5 or swap-free falling {SWAP_DROP_MB}+ MB in the {window:.0f} s before,"
          f" {sm['withoutHost']} did not")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
