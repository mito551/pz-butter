import contextlib
import io
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))

import compare


class CompareTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)

    def write(self, name, p50, p99=None, settings="a", mods="m", settled=True, label="walk"):
        p99 = p50 if p99 is None else p99
        data = {
            "label": label,
            "settingsHash": settings,
            "modListHash": mods,
            "settled": settled,
            "frames": {"p50": p50, "p95": p99, "p99": p99, "low1": p50, "max": p99},
            "telemetry": {"draws": 100.0, "gpu_p50_ms": 12.0, "class": "gpu"},
        }
        path = os.path.join(self.dir.name, name)
        with open(path, "w") as f:
            json.dump(data, f)
        return path

    def run_main(self, *args):
        out, err = io.StringIO(), io.StringIO()
        code = 0
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                compare.main([str(a) for a in args])
            except SystemExit as e:
                code = e.code or 0
        return code, out.getvalue(), err.getvalue()

    def test_vs_refuses_two_baseline_labels(self):
        paths = []
        for n, label in enumerate(("a", "b", "c")):
            p = os.path.join(tempfile.mkdtemp(), "%s%d.json" % (label, n))
            with open(p, "w") as f:
                f.write('{"label": "%s", "complete": true, "frames": {"p50": 10, "p99": 20}}' % label)
            self.addCleanup(os.remove, p)
            paths.append(p)
        with self.assertRaises(SystemExit) as e:
            compare.main([paths[0], paths[1], "--vs", paths[2]])
        self.assertIn("one label", str(e.exception.code))

    def test_improvement(self):
        base = [self.write("b%d.json" % i, v) for i, v in enumerate([10.0, 10.1, 9.9, 10.0, 10.0])]
        cand = [self.write("c%d.json" % i, v) for i, v in enumerate([9.0, 9.1, 8.9, 9.0, 9.0], 1)]
        code, out, _ = self.run_main(*base, "--vs", *cand)
        self.assertEqual(code, 0)
        self.assertIn("verdict: improvement", out)

    def test_below_margin(self):
        base = [self.write("b%d.json" % i, v) for i, v in enumerate([10.0, 10.1, 9.9, 10.0, 10.0])]
        cand = [self.write("c%d.json" % i, v) for i, v in enumerate([9.8, 9.9, 9.7, 9.8, 9.8], 1)]
        code, out, _ = self.run_main(*base, "--vs", *cand)
        self.assertEqual(code, 0)
        self.assertIn("verdict: no change", out)

    def test_spread_raises_bar(self):
        base = [self.write("b%d.json" % i, v) for i, v in enumerate([10.5, 10.0, 9.5])]
        cand = [self.write("c%d.json" % i, v) for i, v in enumerate([9.3, 9.3, 9.3], 1)]
        _, out, _ = self.run_main(*base, "--vs", *cand)
        self.assertIn("verdict: no change", out)

    def test_p99_worse_blocks(self):
        base = [self.write("b%d.json" % i, 10.0, p99=20.0) for i in range(3)]
        cand = [self.write("c%d.json" % i, 9.0, p99=20.2) for i in range(3)]
        _, out, _ = self.run_main(*base, "--vs", *cand)
        self.assertIn("verdict: no change", out)
        self.assertIn("p99 worsened", out)

    def test_noise_flag(self):
        base = [self.write("b%d.json" % i, v) for i, v in enumerate([10.0, 12.0, 11.0])]
        cand = [self.write("c%d.json" % i, v) for i, v in enumerate([11.5, 12.5, 12.0], 1)]
        _, out, _ = self.run_main(*base, "--vs", *cand)
        self.assertIn("noise", out)

    def test_overlap_blocks_improvement(self):
        base = [self.write("b%d.json" % i, v) for i, v in enumerate([9.8, 10.3, 10.0])]
        cand = [self.write("c%d.json" % i, v) for i, v in enumerate([8.0, 9.9, 8.5], 1)]
        _, out, _ = self.run_main(*base, "--vs", *cand)
        self.assertIn("noise", out)
        self.assertIn("verdict: no change", out)

    def test_hash_mismatch_warns(self):
        base = self.write("b.json", 10.0, mods="one")
        cand = self.write("c.json", 10.0, mods="two")
        code, out, _ = self.run_main(base, "--vs", cand)
        self.assertEqual(code, 0)
        self.assertIn("modListHash differs", out)
        self.assertIn("p50", out)


if __name__ == "__main__":
    unittest.main()
