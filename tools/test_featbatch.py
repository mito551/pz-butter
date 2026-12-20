import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
import featbatch as fb

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def fixture(base_last=100.0, feat=103.0):
    runs = []
    for i, v in enumerate([100.0, 100.0, 100.0, base_last]):
        runs.append({"id": "B", "block": 0, "pos": i * 2, "metrics": {"fps": v}})
    for i in range(3):
        runs.append({"id": "a", "block": 0, "pos": i * 2 + 1, "metrics": {"fps": feat}})
    return {"runs": runs}


class FeatBatch(unittest.TestCase):
    def test_plan_two(self):
        self.assertEqual(fb.plan_runs(["a", "b"]), ["B", "a", "b", "B", "b", "a", "B", "a", "b", "B"])

    def test_plan_two_blocks(self):
        p = fb.plan_runs(list("abcdefg"))
        self.assertEqual(p.count("B"), 8)  # 4 baselines per block
        self.assertEqual([x for x in p if x != "B"].count("g"), 3)
        self.assertEqual(p[:19].count("B"), 4)

    def test_plan_reps5(self):
        p = fb.plan_runs(["a", "b"], reps=5)
        self.assertEqual(p.count("a"), 5)
        self.assertEqual(p.count("B"), 6)
        # a baseline between every pass: no two feature runs of different passes touch
        self.assertEqual(p[0], "B")
        self.assertEqual(p[-1], "B")

    def test_arm_props_order(self):
        row = {"id": "x", "kind": "perf", "keys_on": "x=true y=2", "parents": "p=true"}
        off = "a=false p=false x=false"
        self.assertEqual(fb.arm_props(row, off), "a=false p=false x=false p=true x=true y=2")

    def test_mod_row_args(self):
        row = {"id": "mod:PZButter_Fletcher", "kind": "mod", "keys_on": "", "parents": "",
               "list": "Fletcher,PZButter_Fletcher", "save": "Sandbox/pzb-test-PZButter_Fletcher"}
        self.assertEqual(fb.mod_run_args(row, "B"), ["--remove-mod", "PZButter_Fletcher"])
        self.assertEqual(fb.mod_run_args(row, "F"), [])
        self.assertEqual(fb.mod_run_args({"id": "x", "kind": "perf"}, "B"), [])

    def test_off_props_from_keys(self):
        off = fb.off_props(os.path.join(ROOT, "build", "keys.tsv"))
        self.assertIn("limiterSleep=false", off)
        self.assertIn("persistentVbo=false", off)
        self.assertNotIn("driveTreeCutaway=false", off)   # stock-on: not a feature
        self.assertNotIn("enabled=false", off)
        # the NUM keys whose default is not stock are set to stock, from Keys (the four the old hard-coded list named, and the ones it missed)
        for kv in ("gpuMaxFrames=0", "fileThreads=0", "fileInflight=0", "textureBufferMb=0", "frameThreads=0", "lowerCpuMode=0"):
            self.assertIn(kv, off.split())
        self.assertNotIn("luaBudgetFeatures=false", off)   # group and unit switches stay on
        self.assertNotIn("presentFeatures=false", off)

    def test_reps_needed(self):
        self.assertEqual(fb.reps_needed(1.0), 3)
        self.assertEqual(fb.reps_needed(2.0), 4)
        self.assertEqual(fb.reps_needed(3.0), 9)

    def test_score_neutral_with_noise(self):
        r = fb.score(fixture(), {"fps": 6.0})
        self.assertEqual(r[0]["verdict"], "neutral")
        self.assertAlmostEqual(r[0]["metrics"]["fps"]["delta_pct"], 3.0)
        self.assertAlmostEqual(r[0]["metrics"]["fps"]["noise"], 2 * 6.0 / 3 ** 0.5)

    def test_score_win(self):
        r = fb.score(fixture(), {"fps": 1.0})
        self.assertEqual(r[0]["verdict"], "win")
        self.assertFalse(r[0]["drift"])

    def test_score_loss_and_lower_is_better(self):
        d = fixture(feat=97.0)
        self.assertEqual(fb.score(d, {"fps": 1.0})[0]["verdict"], "loss")
        d2 = {"runs": [{"id": r["id"], "block": 0, "pos": r["pos"], "metrics": {"p99": 20.0 if r["id"] == "B" else 18.0}} for r in fixture()["runs"]]}
        self.assertEqual(fb.score(d2, {"p99": 1.0}, primary="p99")[0]["verdict"], "win")

    def test_score_drift(self):
        r = fb.score(fixture(base_last=106.0), {"fps": 1.0})
        self.assertTrue(r[0]["drift"])

    def test_score_small_effect_neutral(self):
        r = fb.score(fixture(feat=101.0), {"fps": 0.1})
        self.assertEqual(r[0]["verdict"], "neutral")   # below 2 %



class ZbPzo(unittest.TestCase):
    def test_pzo_removed_and_restored(self):
        import json, tempfile
        d = tempfile.mkdtemp()
        p, launcher = os.path.join(d, "config.json"), os.path.join(d, "ProjectZomboid64.json")
        orig = json.dumps({"preload_mods": {"PZOptPreloader": {"x": 1}, "PZButter": {"y": 2}}, "z": 3}, indent=2)
        open(p, "w").write(orig)
        with fb.zb_without_pzo(p, launcher):
            cfg = json.load(open(p))
            self.assertNotIn("PZOptPreloader", cfg["preload_mods"])
            self.assertIn("PZButter", cfg["preload_mods"])
        self.assertEqual(open(p).read(), orig)
        with self.assertRaises(RuntimeError):
            with fb.zb_without_pzo(p, launcher):
                raise RuntimeError("boom")
        self.assertEqual(open(p).read(), orig)

    def test_launcher_args_stripped_and_a_killed_run_is_recovered(self):
        import json, tempfile
        d = tempfile.mkdtemp()
        p, launcher = os.path.join(d, "config.json"), os.path.join(d, "ProjectZomboid64.json")
        cfg = json.dumps({"preload_mods": {"PZOptPreloader": {}, "PZButter": {}}})
        orig = json.dumps({"vmArgs": ["-Xmx8g", "-XX:AOTCache=x.aot", "-Dpzoptpreloader.a=1"]})
        open(p, "w").write(cfg)
        open(launcher, "w").write(orig)
        killed = fb.zb_without_pzo(p, launcher)
        killed.__enter__()  # SIGKILL: __exit__ never runs
        self.assertEqual(json.load(open(launcher))["vmArgs"], ["-Xmx8g"])
        with fb.zb_without_pzo(p, launcher):
            self.assertEqual(open(launcher + ".pzb-orig").read(), orig)
            self.assertEqual(open(p + ".pzb-orig").read(), cfg)
        self.assertEqual((open(launcher).read(), open(p).read()), (orig, cfg))
        self.assertEqual(sorted(os.listdir(d)), ["ProjectZomboid64.json", "config.json"])


if __name__ == "__main__":
    unittest.main()
