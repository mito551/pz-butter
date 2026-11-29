import contextlib
import io
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))

import bench


def definition(**kw):
    lines = []
    for k, v in kw.items():
        lines.append("%s=%s" % (k.replace("_", "."), v))
    return "\n".join(lines) + "\n"


class BenchTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.dir.name, "walk.properties")
        self.addCleanup(self.dir.cleanup)

    def write(self, text):
        with open(self.path, "w") as f:
            f.write(text)

    def run_main(self, *args):
        out = io.StringIO()
        err = io.StringIO()
        code = 0
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                bench.main([str(a) for a in args])
            except SystemExit as e:
                code = e.code or 0
        return code, out.getvalue(), err.getvalue()

    def test_failed_json_leaves_no_file(self):
        out = os.path.join(self.dir.name, "run.json")
        with self.assertRaises(Exception):
            bench.write_json([sys.executable, "-c", "raise SystemExit(2)"], out)
        self.assertEqual(os.listdir(self.dir.name), [])
        bench.write_json([sys.executable, "-c", "print(1)"], out)
        self.assertEqual(os.listdir(self.dir.name), ["run.json"])

    def test_commands(self):
        self.write(definition(save="Survivor/One", label="walk", path="walk:r1", repeats=3, frozen="true", settle="auto"))
        code, out, _ = self.run_main(self.path, "--dry-run", "--out", self.dir.name)
        self.assertEqual(code, 0)
        lines = [l for l in out.splitlines() if "run.sh" in l]
        self.assertEqual(len(lines), 3)
        for n, line in enumerate(lines, 1):
            self.assertIn("--out", line)
            self.assertIn("walk-%d" % n, line)
            self.assertIn("devScene=walk", line)
            self.assertIn("devRoute=r1", line)
            self.assertIn("devSceneSettle=auto", line)

    def test_repeats_rule(self):
        self.write(definition(save="Survivor/One", label="walk", repeats=3))
        code, _, err = self.run_main(self.path, "--dry-run")
        self.assertEqual(code, 2)
        self.assertIn("at least 5 repeats unless frozen=true", err)

        self.write(definition(save="Survivor/One", label="walk", repeats=3, frozen="true"))
        code, _, _ = self.run_main(self.path, "--dry-run")
        self.assertEqual(code, 0)

    def test_refuses_mp(self):
        self.write(definition(save="Multiplayer/x", label="walk"))
        code, _, err = self.run_main(self.path, "--dry-run")
        self.assertEqual(code, 2)
        self.assertIn("multiplayer saves are refused", err)

    def test_required(self):
        self.write(definition(save="Survivor/One"))
        code, _, err = self.run_main(self.path, "--dry-run")
        self.assertEqual(code, 2)
        self.assertIn("label", err)

        self.write(definition(label="walk"))
        code, _, err = self.run_main(self.path, "--dry-run")
        self.assertEqual(code, 2)
        self.assertIn("save", err)

    def test_overrides(self):
        self.write(definition(save="Survivor/One", label="walk",
                              **{"set.telemetryLevel": "full"}))
        code, out, _ = self.run_main(self.path, "--dry-run")
        self.assertEqual(code, 0)
        line = [l for l in out.splitlines() if "run.sh" in l][0]
        self.assertIn("telemetryLevel=full", line)


class ShippedDefinitions(unittest.TestCase):
    """The first four definitions (TODO 4.7): each maps to five walking runs from a teleport start."""

    def test_shipped_definitions_map(self):
        folder = os.path.join(os.path.dirname(os.path.abspath(__file__)), "bench-defs")
        names = sorted(f for f in os.listdir(folder) if f.endswith(".properties"))
        self.assertEqual(names, ["dense-city.properties", "forest.properties", "rural.properties", "wet-road.properties"])
        for name in names:
            _, _, repeats, props = bench.prop_list(bench.load(os.path.join(folder, name)))
            self.assertEqual(repeats, 5, name)
            keys = dict(p.split("=", 1) for p in props)
            self.assertEqual(keys["devScene"], "walk", name)
            self.assertEqual(keys["devSceneSettle"], "auto", name)
            self.assertRegex(keys["devTeleport"], r"^\d+,\d+,0$", name)
            self.assertTrue(keys["devRoute"].endswith(";0,0"), name)
            self.assertEqual(keys.get("devWeather"), "storm" if name == "wet-road.properties" else None, name)


if __name__ == "__main__":
    unittest.main()
