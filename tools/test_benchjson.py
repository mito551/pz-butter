import contextlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))

import benchjson

DATA = os.path.join(os.path.dirname(__file__), "testdata", "bench-run")


class BenchJsonTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.run_dir = os.path.join(self.dir.name, "run")
        shutil.copytree(DATA, self.run_dir)
        self.definition = os.path.join(self.dir.name, "walk.properties")
        with open(self.definition, "w") as f:
            f.write("save=Survivor/One\nlabel=walk\nset.frameLog=true\n")

    def test_settings_hash_reads_overrides(self):
        a = os.path.join(self.dir.name, "a.properties")
        b = os.path.join(self.dir.name, "b.properties")
        with open(a, "w") as f:
            f.write("enabled=true\ncutawayFast=true\nbakeFrameBudget=4\n")
        with open(b, "w") as f:
            f.write("enabled=true\noverrides=+cutawayFast bakeFrameBudget=4\n")
        self.assertEqual(benchjson.settings_hash(a), benchjson.settings_hash(b))
        self.assertEqual(benchjson.settings_hash(a, {"cutawayFast"}), benchjson.settings_hash(b, {"cutawayFast"}))

    def path(self, name):
        return os.path.join(self.run_dir, name)

    def write(self, name, text):
        with open(self.path(name), "w") as f:
            f.write(text)

    def frames(self, rows):
        self.write("frames.out", "".join("%d %d %.3f 1.000 0.500\n" % r for r in rows))

    def run_main(self, *args):
        out, err = io.StringIO(), io.StringIO()
        code = 0
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                benchjson.main([str(a) for a in args])
            except SystemExit as e:
                code = e.code or 0
        return code, out.getvalue(), err.getvalue()

    def test_frame_stats(self):
        rows = [(1000 + i, i, 10.0) for i in range(90)]
        rows += [(1090 + i, 90 + i, 50.0) for i in range(10)]
        self.frames(rows)
        code, out, _ = self.run_main(self.run_dir, "--label", "walk", "--definition", self.definition)
        self.assertEqual(code, 0)
        frames = json.loads(out)["frames"]
        self.assertEqual(frames["n"], 100)
        self.assertEqual(frames["p50"], 10.0)
        self.assertEqual(frames["low1"], 50.0)
        self.assertEqual(frames["max"], 50.0)

    def test_truncated_telemetry_row_is_ignored(self):
        self.write("telemetry.csv", "epoch_ms,gc_pauses,heap_mb\n1000,2,100\n1001,4,300\n1002,9")
        self.assertEqual(benchjson.telemetry(self.path("telemetry.csv"), None, None)["gc_pauses"], 3)

    def test_measure_window(self):
        rows = [(900 + i, i, 99.0) for i in range(10)]
        rows += [(1000 + i, 10 + i, 10.0) for i in range(90)]
        rows += [(1090 + i, 100 + i, 50.0) for i in range(10)]
        self.frames(rows)
        code, out, _ = self.run_main(self.run_dir, "--label", "walk")
        self.assertEqual(code, 0)
        frames = json.loads(out)["frames"]
        self.assertEqual(frames["n"], 100)
        self.assertEqual(frames["max"], 50.0)

    def test_json_without_telemetry(self):
        os.remove(self.path("telemetry.csv"))
        code, out, _ = self.run_main(self.run_dir, "--label", "walk")
        self.assertEqual(code, 0)
        self.assertIsNone(json.loads(out)["telemetry"])

    def test_hashes_stable(self):
        code, out, _ = self.run_main(self.run_dir, "--label", "walk")
        self.assertEqual(code, 0)
        first = json.loads(out)["settingsHash"]
        self.write("PZButter.properties", "# a comment\n\nframeLog=true\nenabled=true\n")
        code, out, _ = self.run_main(self.run_dir, "--label", "walk")
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out)["settingsHash"], first)

    def test_deterministic(self):
        self.frames([(1000 + i, i, 10.0) for i in range(20)])
        _, out1, _ = self.run_main(self.run_dir, "--label", "walk")
        _, out2, _ = self.run_main(self.run_dir, "--label", "walk")
        self.assertEqual(out1, out2)

    def test_empty_window_exits(self):
        self.frames([(5000 + i, i, 10.0) for i in range(20)])
        code, _, err = self.run_main(self.run_dir, "--label", "walk")
        self.assertEqual(code, 2)
        self.assertIn("no frames", err)

    def test_switch_ignored_in_hash(self):
        self.write("PZButter.properties", "enabled=true\nframeLog=true\n")
        _, out, _ = self.run_main(self.run_dir, "--label", "walk", "--definition", self.definition)
        with_switch = json.loads(out)["settingsHash"]
        self.write("PZButter.properties", "enabled=true\n")
        _, out, _ = self.run_main(self.run_dir, "--label", "walk", "--definition", self.definition)
        self.assertEqual(json.loads(out)["settingsHash"], with_switch)


if __name__ == "__main__":
    unittest.main()
