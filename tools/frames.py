"""frames: profile frame intervals within a marked window of the frame log.

Stdlib only. Usage:
    python3 frames.py FRAMES_OUT [--marks MARKS_OUT] [--window NAME] [--cap-fps N]

The frame log (written by FrameClock/LogSink) is ``epoch_ms frame interval_ms
step_ms cpu_ms``. marks file lines are ``mark <name> <epoch_ms> [note...]``.
"""

import argparse
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rundir

_Marks = rundir.Marks
read_marks = rundir.read_marks
window_bounds = rundir.window_bounds
manual_window = rundir.manual_window
_nearest_rank = rundir.nearest_rank
profile = rundir.profile
_read_frames = rundir.read_frames


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("frames_out", nargs="+")
    ap.add_argument("--marks", default=None)
    ap.add_argument("--window", default=None)
    ap.add_argument("--cap-fps", type=float, default=None)
    args = ap.parse_args(argv)

    intervals = rundir.read_frames(args.frames_out)

    marks = rundir.Marks()
    if args.marks and os.path.exists(args.marks):
        with open(args.marks, encoding="utf-8", errors="replace") as f:
            marks = rundir.read_marks(f.read().splitlines())

    selected_intervals = [iv for _, iv in intervals]
    incomplete = False
    scene_failed_note = None

    if args.window is not None:
        try:
            if args.window == "manual":
                start, end, manual_note = rundir.manual_window(marks)
                if manual_note is not None:
                    print(manual_note)
            else:
                start, end = rundir.window_bounds(marks, args.window)
        except ValueError as exc:
            print(str(exc), file=sys.stderr)
            raise SystemExit(2)
        if end is None:
            incomplete = True
            end = intervals[-1][0] if intervals else start
        selected_intervals = [iv for (ep, iv) in intervals if start <= ep <= end]
        end_key = args.window + ".end"
        for m in marks:
            if m[0] == end_key and m[2] and str(m[2]).startswith("failed:"):
                scene_failed_note = m[2]

    p = rundir.profile(selected_intervals, args.cap_fps)

    if incomplete:
        print("window incomplete")
    if scene_failed_note is not None:
        print("scene ended early: %s" % scene_failed_note)
    print("frames: %d" % p["count"])
    print("mean ms: %.3f" % p["mean"])
    print("p50 ms: %.3f" % p["p50"])
    print("p99 ms: %.3f" % p["p99"])
    print("p99.9 ms: %.3f" % p["p99.9"])
    if args.cap_fps is not None:
        print("frames over 2x cap: %d" % p["over_2x_cap"])
    print("1%% low fps: %.3f" % p["one_pct_low_fps"])


if __name__ == "__main__":
    main()
