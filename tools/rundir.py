"""rundir: canonical reader for a PZ Butter run folder (tools/run.sh output).

Stdlib only. Owns run.opts, marks.out, frames.out, sysmon.csv, gc.log, and console.txt
parsing, plus the canonical 7-key frame profile schema and typed ValueError errors
(CLI scripts map ValueError to exit code 2).
"""

import csv
import math
import os
import re


GC_PAUSE_RE = re.compile(r"^(?:\[\d{4}-[^\]]*\])?\[([\d.]+)s\].*?Pause.*?([\d.]+)ms\s*$")


class Marks(list):
    """List of (name, epoch_ms, note) tuples that also supports name lookup."""

    def _find(self, name):
        for item in self:
            if item[0] == name:
                return item
        return None

    def get(self, name, default=None):
        it = self._find(name)
        return it if it is not None else default

    def epoch(self, name):
        it = self._find(name)
        return None if it is None else it[1]

    def __getitem__(self, key):
        if isinstance(key, str):
            it = self._find(key)
            if it is None:
                raise KeyError(key)
            return it[1]
        return super().__getitem__(key)


def read_marks(lines):
    out = Marks()
    if isinstance(lines, str):
        lines = lines.splitlines()
    for line in lines:
        parts = line.split()
        if len(parts) < 3 or parts[0] != "mark":
            continue
        try:
            name = parts[1]
            epoch = int(parts[2])
        except (ValueError, IndexError):
            continue
        note = " ".join(parts[3:]) if len(parts) > 3 else None
        out.append((name, epoch, note))
    return out


def window_bounds(marks, name="scene"):
    """(start_ms, end_ms_or_None) for the last <name>.start and first <name>.end after it.
    Raises ValueError when no <name>.start mark exists.
    """
    start_key = name + ".start"
    end_key = name + ".end"
    last_start_idx = None
    for i, m in enumerate(marks):
        if m[0] == start_key:
            last_start_idx = i
    if last_start_idx is None:
        raise ValueError("missing start mark for window %s" % name)
    start = marks[last_start_idx][1]
    end = None
    for i in range(last_start_idx + 1, len(marks)):
        if marks[i][0] == end_key:
            end = marks[i][1]
            break
    if end is not None and end < start:
        end = None
    return (start, end)


def manual_window(marks):
    """First two manual mark lines (w<N>.start/.end) -> (start_ms, end_ms, note_or_None).
    Raises ValueError when fewer than two manual marks exist.
    """
    key = [(m[0], m[1]) for m in marks if re.match(r"^w\d+\.(start|end)$", m[0])]
    if len(key) < 2:
        raise ValueError("need 2 marks (window manual)")
    note = "%d marks, used 1-2" % len(key) if len(key) != 2 else None
    return key[0][1], key[1][1], note


def nearest_rank(sorted_vals, p):
    n = len(sorted_vals)
    if n == 0:
        return 0.0
    rank = max(1, min(n, math.ceil(p / 100.0 * n)))
    return float(sorted_vals[rank - 1])


def profile(intervals_ms, cap_fps=None):
    """Canonical 7-key frame interval profile (excludes zero intervals)."""
    vals = [float(x) for x in intervals_ms if x is not None and float(x) != 0.0]
    n = len(vals)
    srt = sorted(vals)
    if n == 0:
        low_fps = 0.0
    else:
        k = max(1, int(math.ceil(n * 0.01)))
        slow_mean = sum(srt[-k:]) / k
        low_fps = (1000.0 / slow_mean) if slow_mean > 0 else 0.0
    over = 0
    if cap_fps:
        threshold = 2.0 * 1000.0 / float(cap_fps)
        over = sum(1 for v in vals if v > threshold)
    return {
        "count": n,
        "mean": (sum(vals) / n) if n else 0.0,
        "p50": nearest_rank(srt, 50),
        "p99": nearest_rank(srt, 99),
        "p99.9": nearest_rank(srt, 99.9),
        "over_2x_cap": over,
        "one_pct_low_fps": low_fps,
    }


def parse_frame_rows(lines):
    """Parse FrameClock lines -> list of (epoch_ms, frame_no, interval_ms, step_ms, cpu_ms)."""
    if isinstance(lines, str):
        lines = lines.splitlines()
    rows = []
    for line in lines:
        p = line.split()
        if len(p) < 5:
            continue
        try:
            rows.append((int(p[0]), int(p[1]), float(p[2]), float(p[3]), float(p[4])))
        except ValueError:
            continue
    return rows


def read_frames(paths):
    """Read (epoch_ms, interval_ms) pairs from one or more frames.out files."""
    intervals = []
    for path in paths:
        if not os.path.exists(path):
            continue
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                parts = line.split()
                if len(parts) < 3:
                    continue
                try:
                    intervals.append((int(parts[0]), float(parts[2])))
                except ValueError:
                    continue
    return intervals


def read_frame_rows(path):
    """Read 5-column FrameClock rows from one frames.out file; empty list if missing."""
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            return parse_frame_rows(f)
    except OSError:
        return []


def read_opts(path):
    """Parse key=value lines from a run.opts file; empty dict if missing."""
    out = {}
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.rstrip("\n")
                if "=" in line and not line.startswith((" ", "#")):
                    k, v = line.split("=", 1)
                    out[k] = v
    except OSError:
        pass
    return out


class RunDir:
    """Structured reader over one tools/run.sh output directory."""

    def __init__(self, path):
        self.path = path

    def file(self, name):
        return os.path.join(self.path, name)

    def opts(self):
        return read_opts(self.file("run.opts"))

    def marks(self):
        try:
            with open(self.file("marks.out"), encoding="utf-8", errors="replace") as f:
                return read_marks(f.read().splitlines())
        except OSError:
            return Marks()

    def window(self, name="scene", require_end=False):
        """(start_ms, end_ms) for a named window (or 'manual'). Raises ValueError when unavailable."""
        m = self.marks()
        if name == "manual":
            ws, we, _ = manual_window(m)
        else:
            ws, we = window_bounds(m, name)
        if require_end and we is None:
            raise ValueError("incomplete window %s" % name)
        return (ws, we)

    def frames(self, ws=None, we=None):
        rows = read_frames([self.file("frames.out")])
        if ws is None and we is None:
            return rows
        return [(ep, iv) for (ep, iv) in rows
                if (ws is None or ep >= ws) and (we is None or ep <= we)]

    def frame_rows(self, ws=None, we=None):
        rows = read_frame_rows(self.file("frames.out"))
        if ws is None and we is None:
            return rows
        return [r for r in rows
                if (ws is None or r[0] >= ws) and (we is None or r[0] <= we)]

    def frame_profile(self, window="scene", cap_fps=60.0):
        """Canonical 7-key frame profile over a (ws, we) tuple or named window."""
        if isinstance(window, tuple):
            ws, we = window
        elif window is None:
            ws, we = None, None
        else:
            ws, we = self.window(window, require_end=True)
        intervals = [iv for (_, iv) in self.frames(ws, we)]
        return profile(intervals, cap_fps)

    def slow_spans(self, cap_fps=60.0):
        """(start_ms, end_ms) spans of frames exceeding 2x the frame cap."""
        threshold = 2.0 * 1000.0 / float(cap_fps)
        return [(ep - iv, ep) for (ep, iv) in self.frames() if iv > threshold]

    def sysmon_rows(self, ws=None, we=None):
        """List of DictReader rows from sysmon.csv (empty if absent), filtered by [ws, we]."""
        try:
            with open(self.file("sysmon.csv"), encoding="utf-8", errors="replace", newline="") as f:
                rows = list(csv.DictReader(f))
        except OSError:
            return []
        if ws is None and we is None:
            return rows
        out = []
        for r in rows:
            raw = r.get("epoch_ms")
            if raw in (None, ""):
                continue
            try:
                ep = int(float(raw))
            except ValueError:
                continue
            if (ws is None or ep >= ws) and (we is None or ep <= we):
                out.append(r)
        return out

    def gc_events(self, ws=None, we=None):
        """Parse gc.log Pause lines -> ([(uptime_s, dur_ms, epoch_ms_or_None), ...], mapped_bool), or None if absent."""
        jvm_start = self.marks().epoch("jvm.start")
        events = []
        try:
            with open(self.file("gc.log"), encoding="utf-8", errors="replace") as f:
                for line in f:
                    m = GC_PAUSE_RE.match(line.rstrip("\n"))
                    if not m:
                        continue
                    uptime_s, dur_ms = float(m.group(1)), float(m.group(2))
                    epoch = (jvm_start + int(uptime_s * 1000)) if jvm_start is not None else None
                    if epoch is not None:
                        if (ws is not None and epoch < ws) or (we is not None and epoch > we):
                            continue
                    events.append((uptime_s, dur_ms, epoch))
        except OSError:
            return None
        return events, jvm_start is not None

    def console_text(self, fallback_stdout=False):
        names = ("console.txt", "game-stdout.log") if fallback_stdout else ("console.txt",)
        for name in names:
            try:
                with open(self.file(name), encoding="utf-8", errors="replace") as f:
                    text = f.read()
                if text or not fallback_stdout:
                    return text
            except OSError:
                continue
        return ""

    def console_lines(self, fallback_stdout=False):
        return self.console_text(fallback_stdout=fallback_stdout).splitlines()
