import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import boot_ab


def run(root, arm, n, marks, hashes=("listhash a h1", "luahash h2"), extra=""):
    d = os.path.join(root, arm, "run%d" % n)
    os.makedirs(d)
    with open(os.path.join(d, "bootstacks.out"), "w") as f:
        for ms, name in marks:
            f.write("m %d %s\n" % (ms, name))
    with open(os.path.join(d, "console.txt"), "w") as f:
        for h in hashes:
            f.write("LOG  : General      f:0> [PZButter] %s\n" % h)
        f.write(extra)


def marks(a, b, c, d):
    return [(0, "premain"), (a, "game.loadMods"), (b, "zb.loadMods"), (c, "lua.loadDirBase"), (d, "world.enter")]


class Ab(unittest.TestCase):
    def test_medians_deltas_parity(self):
        with tempfile.TemporaryDirectory() as r:
            for i, t in enumerate([(20000, 30000, 140000, 440000), (22000, 33000, 150000, 450000), (21000, 32000, 145000, 445000)]):
                run(r, "off", i, marks(*t))
            for i in range(3):
                run(r, "zs", i, marks(21000, 32000, 105000, 405000), extra="[PZButter] bootDirCache: 5 answers, 1 verified, 0 differ (world)\n")
            run(r, "cold-zs", 0, marks(21000, 32000, 150000, 450000))   # cold runs are not counted
            res = boot_ab.summarize(r)
            off = res["off"]
            self.assertEqual(off["windows"]["total"], 445.0)
            self.assertEqual(off["windows"]["zb.loadMods>lua.loadDirBase"], 113.0)
            self.assertEqual(off["runs"], 3)
            zs = res["zs"]
            self.assertEqual(zs["windows"]["zb.loadMods>lua.loadDirBase"], 73.0)
            self.assertAlmostEqual(zs["delta"]["zb.loadMods>lua.loadDirBase"], -40.0)
            self.assertAlmostEqual(zs["pct"]["zb.loadMods>lua.loadDirBase"], -35.4, places=1)
            self.assertTrue(zs["parity"])
            self.assertEqual(zs["differ"], 0)
            self.assertNotIn("cold-zs", res)

    def test_failed_run_is_counted_not_averaged(self):
        with tempfile.TemporaryDirectory() as r:
            run(r, "off", 0, marks(1000, 2000, 3000, 4000))
            run(r, "zs", 0, marks(1000, 2000, 3000, 4000))
            run(r, "zs", 1, [(0, "premain"), (900, "game.loadMods")])   # the game died before the world
            res = boot_ab.summarize(r)
            self.assertEqual(res["zs"]["runs"], 1)
            self.assertEqual(res["zs"]["failed"], 1)

    def test_parity_breaks_on_other_hash(self):
        with tempfile.TemporaryDirectory() as r:
            run(r, "off", 0, marks(1000, 2000, 3000, 4000))
            run(r, "bd", 0, marks(1000, 2000, 3000, 4000), hashes=("listhash a OTHER", "luahash h2"))
            self.assertFalse(boot_ab.summarize(r)["bd"]["parity"])

    def test_added_mod_lines_do_not_break_parity(self):
        with tempfile.TemporaryDirectory() as r:
            run(r, "off", 0, marks(1000, 2000, 3000, 4000))
            run(r, "vp", 0, marks(1000, 2000, 3000, 4000), hashes=("listhash a h1", "listhash PZButter_Viewpoint hX", "luahash h2"))
            self.assertTrue(boot_ab.summarize(r)["vp"]["parity"])

    def test_differ_counted(self):
        with tempfile.TemporaryDirectory() as r:
            run(r, "off", 0, marks(1000, 2000, 3000, 4000))
            run(r, "bd", 0, marks(1000, 2000, 3000, 4000), extra="[PZButter] bootDirCache: 9 answers, 2 verified, 1 differ (world)\n")
            self.assertEqual(boot_ab.summarize(r)["bd"]["differ"], 1)


if __name__ == "__main__":
    unittest.main()
