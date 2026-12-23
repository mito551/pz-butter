import importlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))


def rig(tmp):
    pz = os.path.join(tmp, "steamapps/common/ProjectZomboid")
    user = os.path.join(tmp, "steamapps/compatdata/108600/pfx/drive_c/users/steamuser")
    zb = os.path.join(user, ".zombie_buddy")
    os.makedirs(pz)
    os.makedirs(zb)
    json.dump({"preload_mods": {"PZOptPreloader": {}, "PZButter_ExpandedStorage": {}}}, open(os.path.join(zb, "config.json"), "w"))
    json.dump({"formatVersion": 2, "mods": []}, open(os.path.join(zb, "mod_approvals.json"), "w"))
    for mid in ("PZButter", "SomeoneElsesMod"):
        d = os.path.join(user, "Zomboid/mods", mid, "42")
        os.makedirs(d)
        open(os.path.join(d, "x.jar"), "wb").write(mid.encode())
    os.environ["PZ_DIR"] = pz
    os.environ["Z"] = os.path.join(user, "Zomboid")   # the swap records go here, not into the user's profile
    import zbprep
    importlib.reload(zbprep)
    return zbprep, zb


def rig_native(tmp):
    """The Linux build (2026-12-14 on): projectzomboid/ under the Steam root, ZombieBuddy files and mods under $HOME."""
    pz = os.path.join(tmp, "steamapps/common/ProjectZomboid")
    os.makedirs(os.path.join(pz, "projectzomboid"))
    open(os.path.join(pz, "projectzomboid/projectzomboid.jar"), "wb").close()
    home = os.path.join(tmp, "home")
    zb = os.path.join(home, ".zombie_buddy")
    os.makedirs(zb)
    json.dump({"preload_mods": {"PZButter": {}, "Lugli_FastLoading": {}, "Lugli_Optimizations": {}}}, open(os.path.join(zb, "config.json"), "w"))
    json.dump({"formatVersion": 2, "mods": []}, open(os.path.join(zb, "mod_approvals.json"), "w"))
    d = os.path.join(home, "Zomboid/mods/PZButter/42")
    os.makedirs(d)
    open(os.path.join(d, "x.jar"), "wb").write(b"PZButter")
    os.environ["PZ_DIR"] = pz
    os.environ["HOME"] = home
    os.environ["Z"] = os.path.join(home, "Zomboid")
    import zbprep
    importlib.reload(zbprep)
    return zbprep, zb


class Zbprep(unittest.TestCase):
    def setUp(self):
        env = mock.patch.dict(os.environ)
        env.start()
        self.addCleanup(env.stop)
        t = tempfile.TemporaryDirectory()   # no game, whatever runs on this machine: swap.py asks pgrep, also as its own process
        self.addCleanup(t.cleanup)
        with open(os.path.join(t.name, "pgrep"), "w") as f:
            f.write("#!/bin/sh\nexit 1\n")
        os.chmod(f.name, 0o755)
        os.environ["PATH"] = t.name + ":" + os.environ["PATH"]

    def test_native_layout_uses_home(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig_native(t)
            z.on(["PZButter"])
            ids = [e["id"] for e in json.load(open(os.path.join(zb, "mod_approvals.json")))["mods"]]
            self.assertEqual(ids, ["PZButter"], "the jar under ~/Zomboid/mods is approved in ~/.zombie_buddy")
            self.assertEqual(list(json.load(open(os.path.join(zb, "config.json")))["preload_mods"])[0], "PZButter")

    def test_drop_then_off_restores(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig_native(t)
            z.drop(["Lugli_FastLoading", "Lugli_Optimizations"])
            self.assertEqual(list(json.load(open(os.path.join(zb, "config.json")))["preload_mods"]), ["PZButter"])
            z.off()
            self.assertIn("Lugli_FastLoading", json.load(open(os.path.join(zb, "config.json")))["preload_mods"])

    def test_approves_only_pzbutter_ids(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig(t)
            with self.assertRaises(SystemExit):
                z.on(["PZButter", "SomeoneElsesMod"])
            self.assertEqual(json.load(open(os.path.join(zb, "mod_approvals.json")))["mods"], [], "nothing was written")
            z.on(["PZButter"])
            ids = [e["id"] for e in json.load(open(os.path.join(zb, "mod_approvals.json")))["mods"]]
            self.assertEqual(ids, ["PZButter"])

    def test_pzbutter_preloads_first(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig(t)
            z.on(["PZButter"])
            mods = list(json.load(open(os.path.join(zb, "config.json")))["preload_mods"])
            self.assertEqual(mods, ["PZButter", "PZButter_ExpandedStorage"])

    def test_off_restores_and_ends_the_swap(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig(t)
            z.on(["PZButter"])
            cfg = json.load(open(os.path.join(zb, "config.json")))
            self.assertNotIn("PZOptPreloader", cfg["preload_mods"])
            z.off()
            self.assertIn("PZOptPreloader", json.load(open(os.path.join(zb, "config.json")))["preload_mods"])
            self.assertFalse(z.swap.open_swaps())

    def test_on_from_a_subshell_lasts_until_its_script_ends(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig_native(t)
            here = os.path.dirname(os.path.abspath(__file__))
            script = os.path.join(t, "old-queue.sh")
            open(script, "w").write('(cd /; python3 "%s/zbprep.py" drop Lugli_FastLoading; true)\npython3 "%s/swap.py" recover\ncat "%s"\n' % (here, here, z.CFG))
            out = subprocess.run(["bash", script], capture_output=True, text=True).stdout
            self.assertIn("nothing to restore", out)
            self.assertNotIn("Lugli_FastLoading", out.split("nothing to restore")[1], "the run still has the config it was given")
            self.assertIn("Lugli_FastLoading", open(z.CFG).read() if z.swap.recover() else "", "and it comes back afterwards")

    def test_inside_a_queue_off_resets_and_the_queue_restores(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig_native(t)
            before = open(os.path.join(zb, "config.json")).read()
            z.swap.begin("queue.sh", [zb])
            for _ in range(2):   # two rows
                z.drop(["Lugli_FastLoading"])
                self.assertNotIn("Lugli_FastLoading", json.load(open(z.CFG))["preload_mods"])
                z.off()
                self.assertEqual(open(z.CFG).read(), before)
            z.on(["PZButter"])
            self.assertEqual([r["by"] for r in z.swap.open_swaps()], ["queue.sh"], "it does not save a second time")
            z.swap.end(by="queue.sh")
            self.assertEqual(open(z.CFG).read(), before)
            self.assertEqual(json.load(open(z.APPR))["mods"], [])


if __name__ == "__main__":
    unittest.main()
