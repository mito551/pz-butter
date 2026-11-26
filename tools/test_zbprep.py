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


class Zbprep(unittest.TestCase):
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
