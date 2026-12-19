import importlib
import json
import os
import sys
import tempfile
import unittest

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
    import zbprep
    importlib.reload(zbprep)
    return zbprep, zb


class Zbprep(unittest.TestCase):
    def setUp(self):
        self.home = os.environ.get("HOME")

    def tearDown(self):
        os.environ["HOME"] = self.home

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

    def test_off_restores_and_removes_the_backup(self):
        with tempfile.TemporaryDirectory() as t:
            z, zb = rig(t)
            z.on(["PZButter"])
            cfg = json.load(open(os.path.join(zb, "config.json")))
            self.assertNotIn("PZOptPreloader", cfg["preload_mods"])
            z.off()
            self.assertIn("PZOptPreloader", json.load(open(os.path.join(zb, "config.json")))["preload_mods"])
            self.assertFalse(os.path.exists(os.path.join(zb, "config.json.p30.bak")))


if __name__ == "__main__":
    unittest.main()
