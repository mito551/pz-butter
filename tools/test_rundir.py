import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import modinfo
import rundir


def _write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


class RunDirTest(unittest.TestCase):
    def setUp(self):
        self.td = tempfile.TemporaryDirectory()
        self.addCleanup(self.td.cleanup)
        self.root = self.td.name
        self.rd = rundir.RunDir(self.root)

    def test_opts_and_missing(self):
        self.assertEqual(self.rd.opts(), {})
        _write(self.rd.file("run.opts"), "# comment\n indented=skip\nscene=S3\nchosen_mods=A,B\n")
        self.assertEqual(self.rd.opts(), {"scene": "S3", "chosen_mods": "A,B"})

    def test_marks_and_windows(self):
        _write(
            self.rd.file("marks.out"),
            "mark jvm.start 1000\n"
            "mark scene.start 5000\n"
            "mark scene.end 9000 ok\n"
            "mark open.start 10000\n"
            "mark w1.start 11000\n"
            "mark w1.end 15000\n",
        )
        m = self.rd.marks()
        self.assertEqual(m["jvm.start"], 1000)
        self.assertEqual(m.epoch("scene.end"), 9000)
        self.assertEqual(m.get("scene.end"), ("scene.end", 9000, "ok"))
        self.assertEqual(self.rd.window("scene", require_end=True), (5000, 9000))
        self.assertEqual(self.rd.window("open"), (10000, None))
        self.assertEqual(self.rd.window("manual", require_end=True), (11000, 15000))
        with self.assertRaises(ValueError):
            self.rd.window("open", require_end=True)
        with self.assertRaises(ValueError):
            self.rd.window("missing")

    def test_frames_profile_and_slow_spans(self):
        _write(self.rd.file("marks.out"), "mark scene.start 2000\nmark scene.end 4000\n")
        _write(
            self.rd.file("frames.out"),
            "1000 1 100.0 5.0 2.0\n"
            "2000 2 16.0 4.0 2.0\n"
            "2500 3 0.0 0.0 0.0\n"
            "3000 4 40.0 12.0 8.0\n"
            "5000 5 16.0 4.0 2.0\n",
        )
        self.assertEqual(len(self.rd.frames(2000, 4000)), 3)
        self.assertEqual(len(self.rd.frame_rows(2000, 4000)), 3)
        prof = self.rd.frame_profile("scene", cap_fps=60.0)
        self.assertEqual(
            set(prof.keys()),
            {"count", "mean", "p50", "p99", "p99.9", "over_2x_cap", "one_pct_low_fps"},
        )
        self.assertEqual(prof["count"], 2)
        self.assertAlmostEqual(prof["mean"], 28.0)
        self.assertEqual(prof["over_2x_cap"], 1)
        self.assertEqual(self.rd.slow_spans(60.0), [(900.0, 1000), (2960.0, 3000)])

    def test_sysmon_rows_filtered(self):
        self.assertEqual(self.rd.sysmon_rows(), [])
        _write(
            self.rd.file("sysmon.csv"),
            "epoch_ms,gpu_util,pswpin\n"
            "1000,10,1\n"
            "2000,45,3\n"
            "3000,55,7\n"
            "4000,90,9\n",
        )
        rows = self.rd.sysmon_rows(2000, 3000)
        self.assertEqual([r["gpu_util"] for r in rows], ["45", "55"])

    def test_gc_events_mapped_and_unmapped(self):
        self.assertIsNone(self.rd.gc_events())
        _write(
            self.rd.file("gc.log"),
            "[2026-11-05T15:36:40.123+0100][1.000s][info][gc] GC(0) Pause Young 12M->2M(256M) 3.5ms\n"
            "[5.000s][info][gc] GC(1) Pause Young 12M->2M(256M) 2.0ms\n",
        )
        events, mapped = self.rd.gc_events(1500, 3000)
        self.assertFalse(mapped)
        self.assertEqual(len(events), 2)
        _write(self.rd.file("marks.out"), "mark jvm.start 1000\n")
        events, mapped = self.rd.gc_events(1500, 3000)
        self.assertTrue(mapped)
        self.assertEqual(events, [(1.0, 3.5, 2000)])

    def test_console_text_and_fallback(self):
        self.assertEqual(self.rd.console_text(), "")
        _write(self.rd.file("game-stdout.log"), "stdout line\n")
        self.assertEqual(self.rd.console_text(), "")
        self.assertEqual(self.rd.console_text(fallback_stdout=True), "stdout line\n")
        _write(self.rd.file("console.txt"), "console line\n")
        self.assertEqual(self.rd.console_lines(fallback_stdout=True), ["console line"])


class ModInfoTest(unittest.TestCase):
    def setUp(self):
        self.td = tempfile.TemporaryDirectory()
        self.addCleanup(self.td.cleanup)
        self.root = self.td.name

    def test_read_info_and_read_dir(self):
        p = os.path.join(self.root, "mod.info")
        _write(p, "# comment\nid = First\nid = Second\nrequire = \\A, B, \\\n")
        self.assertEqual(modinfo.read_info(p)["id"], "Second")
        self.assertEqual(modinfo.read_info(p, first_wins=True)["id"], "First")
        self.assertEqual(modinfo.read_dir(self.root)["id"], "First")
        self.assertEqual(modinfo.read_dir(os.path.join(self.root, "absent")), {})
        self.assertEqual(modinfo.split_ids(modinfo.read_info(p)["require"]), ["A", "B"])

    def test_active_ids_dedup_and_strip(self):
        p = os.path.join(self.root, "default.txt")
        _write(p, "VERSION = 1,\nmods\n{\n    mod = \\Alpha,\n    mod = Beta,\n    mod = Alpha,\n}\n")
        self.assertEqual(modinfo.active_ids(p), ["Alpha", "Beta"])
        self.assertEqual(modinfo.active_ids(os.path.join(self.root, "missing.txt")), [])

    def test_version_dirs_order(self):
        for sub in ("42", "42.20", "42.5", "common", "old"):
            _write(os.path.join(self.root, sub, "mod.info"), "id=x\n")
        _write(os.path.join(self.root, "mod.info"), "id=x\n")
        rels = [os.path.relpath(d, self.root) for d in modinfo.version_dirs(self.root)]
        self.assertEqual(rels, ["42", "42.20", "42.5", "common", "old", "."])


if __name__ == "__main__":
    unittest.main()
