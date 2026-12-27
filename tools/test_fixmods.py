import contextlib
import hashlib
import io
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))
import fixmods


def make_mod(root, mod_id, info, lua=None, extra_dirs=()):
    d = os.path.join(root, mod_id)
    os.makedirs(os.path.join(d, "42"))
    with open(os.path.join(d, "42", "mod.info"), "w") as f:
        f.write("id=%s\nname=%s\n%s" % (mod_id, mod_id, info))
    for rel, text in (lua or {}).items():
        p = os.path.join(d, "42", "media", "lua", rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w") as f:
            f.write(text)
    for sub in extra_dirs:
        os.makedirs(os.path.join(d, sub))
    return d


class PackageRulesTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()

    def test_targetRequiredAndLoadedAfterPasses(self):
        d = make_mod(self.root, "PZButter_CompanionDogs",
                     "require=\\CompanionDogs\nloadModAfter=CompanionDogs\n",
                     {"client/X.lua": "print(1)\n"})
        self.assertEqual(fixmods.check(d), [])

    def _core_claim(self, text):
        p = os.path.join(self.root, "PZButter", "42", "media", "lua", "shared", "PZBClaim.lua")
        os.makedirs(os.path.dirname(p))
        with open(p, "w") as f:
            f.write(text)
        return p

    def test_claimCopyMustMatchCore(self):
        core = self._core_claim("claim v1\n")
        d = make_mod(self.root, "PZButter_CompanionDogs", "require=\\CompanionDogs\nloadModAfter=CompanionDogs\n",
                     {"shared/PZBClaim.lua": "claim v0\n"})
        self.assertEqual(len(fixmods.claim_copy_problems(d, core)), 1)
        self.assertTrue(any("PZBClaim.lua" in p for p in fixmods.check(d)))

    def test_claimCopyIdenticalPasses(self):
        core = self._core_claim("claim v1\n")
        d = make_mod(self.root, "PZButter_CompanionDogs", "require=\\CompanionDogs\nloadModAfter=CompanionDogs\n",
                     {"shared/PZBClaim.lua": "claim v1\n"})
        self.assertEqual(fixmods.claim_copy_problems(d, core), [])
        self.assertEqual(fixmods.check(d), [])

    def test_modsMultiTargetNeedsNoTargetRequire(self):
        d = make_mod(self.root, "PZButter_Mods", "require=\\ZombieBuddy,\\PZButter\nloadModAfter=PZButter,damnlib,tsarslib\n")
        self.assertEqual(fixmods.check(d), [])

    def test_shimRequiresMods(self):
        d = make_mod(self.root, "PZButter_DamnLib",
                     "require=\\PZButter_Mods,\\damnlib\nloadModAfter=damnlib\n")
        self.assertEqual(fixmods.check(d), [])
        self.assertTrue(fixmods.is_shim(d))

    def test_modWithLuaIsNoShim(self):
        d = make_mod(self.root, "PZButter_CompanionDogs", "require=\\CompanionDogs\nloadModAfter=CompanionDogs\n",
                     {"client/X.lua": "print(1)\n"})
        self.assertFalse(fixmods.is_shim(d))

    def test_requireWithoutTarget(self):
        d = make_mod(self.root, "PZButter_CompanionDogs",
                     "require=\\ZombieBuddy\nloadModAfter=CompanionDogs\n")
        self.assertIn("require= lacks target CompanionDogs", fixmods.check(d))

    def test_pzButterWithoutGuard(self):
        d = make_mod(self.root, "PZButter_KI5",
                     "require=\\PZButter,\\KI5Lib\nloadModAfter=PZButter,KI5Lib\n",
                     {"client/PZButter_KI5/Ki5.lua": "local x = PZButter.Census\n",
                      "client/PZButter_KI5/ok.lua": "if not (PZButter and PZButter.Census) then return end\n"})
        problems = fixmods.check(d)
        self.assertEqual(len([p for p in problems if "guard" in p]), 1, problems)
        self.assertTrue(any("Ki5.lua" in p for p in problems), problems)

    def test_shippedCopyWithUpstream(self):
        d = make_mod(self.root, "PZButter_CompanionDogs",
                     "require=\\CompanionDogs\nloadModAfter=CompanionDogs\n", extra_dirs=("upstream", "tools"))
        self.assertEqual(fixmods.check(d), [])  # the source tree may keep them
        shipped = fixmods.check(d, packaged=True)
        self.assertIn("packaged copy has upstream/", shipped)
        self.assertIn("packaged copy has tools/", shipped)

    def test_idAndJarRules(self):
        d = make_mod(self.root, "CompanionDogsFix",
                     "require=\\CompanionDogs\nloadModAfter=CompanionDogs\njavaJarFile=media/java/client/X.jar\n")
        problems = fixmods.check(d)
        self.assertIn("id CompanionDogsFix does not start with PZButter_", problems)
        self.assertIn("javaJarFile= without require=\\ZombieBuddy", problems)

    def test_multiTargetUsesLoadModAfterOnly(self):
        d = make_mod(self.root, "PZButter_Mods", "loadModAfter=RadioA,RadioB\n")
        self.assertEqual(fixmods.check(d), [])

    def test_unshippedList(self):
        p = os.path.join(self.root, "UNSHIPPED")
        with open(p, "w") as f:
            f.write("# one id per line\nPZButter_VES\n\n  PZButter_VLP  \n")
        self.assertEqual(fixmods.unshipped(p), {"PZButter_VES", "PZButter_VLP"})
        self.assertEqual(fixmods.unshipped(os.path.join(self.root, "missing")), set())
        for mid in ("PZButter_VES", "PZButter_KI5"):
            make_mod(self.root, mid, "loadModAfter=X\n")
        os.makedirs(os.path.join(self.root, "PZButter"))
        self.assertEqual([os.path.basename(d) for d in fixmods.shipped(self.root)], ["PZButter_KI5"])



    def test_shippedJarsIncludeCoreAndExcludeUnshipped(self):
        core = os.path.join(self.root, "PZButter")
        os.makedirs(os.path.join(core, "42", "media"))
        make_mod(self.root, "PZButter_Ship", "")
        make_mod(self.root, "PZButter_Lua", "")
        make_mod(self.root, "PZButter_Skip", "")
        with open(os.path.join(self.root, "UNSHIPPED"), "w") as f:
            f.write("PZButter_Skip\n")
        build = os.path.join(self.root, "build")
        jars = [
            ("PZButter", "42/media/java/common/PZButter.jar"),
            ("PZButter_Ship", "42/media/java/client/Ship.jar"),
            ("PZButter_Ship", "42.20/media/java/client/Ship.jar"),
            ("PZButter_Skip", "42/media/java/client/Skip.jar"),
        ]
        for module, rel in jars:
            path = os.path.join(build, module, rel)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "wb") as f:
                f.write(b"jar")
        os.makedirs(os.path.join(build, "PZButter_Lua", "42", "media", "lua"))

        self.assertEqual([
            os.path.join(build, "PZButter", "42/media/java/common/PZButter.jar"),
            os.path.join(build, "PZButter_Ship", "42/media/java/client/Ship.jar"),
            os.path.join(build, "PZButter_Ship", "42.20/media/java/client/Ship.jar"),
        ], fixmods.shipped_jars(self.root, build))

class OverrideFreshnessTest(unittest.TestCase):
    """Plan 18 B-D8-9: full-file overrides drift when the target mod updates its file."""

    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.install = tempfile.mkdtemp()

    def target(self, text):
        d = os.path.join(self.install, "123/mods/XensEnhancedGUI", "42", "media", "lua", "client", "XEG")
        os.makedirs(d)
        with open(os.path.join(d, "XEG_QuickAccess.lua"), "w") as f:
            f.write(text)
        return d

    def reviewed(self, mod, text):
        p = os.path.join(mod, "upstream", "client", "XEG", "XEG_QuickAccess.lua.sha256")
        os.makedirs(os.path.dirname(p))
        with open(p, "w") as f:
            f.write(hashlib.sha256(text.encode()).hexdigest() + "\n")

    def override(self, quick="lineA\nlineB\n-- PZ Butter: edit\n", built_for=True):
        lua = {
            "client/XEG/XEG_QuickAccess.lua": quick,
            "client/XEG/XEG_Hud.lua": "hud\n",
            "client/XEG/XEG_MiniHealth.lua": "mini\n",
        }
        if built_for:
            lua["client/XEG/PZB_XEG.lua"] = 'local BUILT_FOR = "1.1.2"\n'
        return make_mod(self.root, "PZButter_XensEnhancedGUI",
                        "require=\\ZombieBuddy,\\XensEnhancedGUI\nloadModAfter=XensEnhancedGUI\n", lua)

    def _installed(self, folder, version, rel="client/X.lua"):
        d = os.path.join(self.install, "1/mods", folder, version, "media", "lua", os.path.dirname(rel))
        os.makedirs(d)
        with open(os.path.join(d, os.path.basename(rel)), "w") as f:
            f.write("x\n")

    def test_versionDirTargetFound(self):
        self._installed("WindSway", "42.20")
        self.assertIsNotNone(fixmods.installed_target_files(self.install, "WindSway", "client/X.lua"))

    def test_spaceInTargetFolder(self):
        self._installed("Authentic Z - Current", "42")
        self.assertIsNotNone(fixmods.installed_target_files(self.install, "Authentic Z - Current", "client/X.lua"))

    def test_rootMediaTargetFound(self):
        self._installed("damnlib", "")
        self.assertIsNotNone(fixmods.installed_target_files(self.install, "damnlib", "client/X.lua"))

    def test_otherFolderNotMatched(self):
        self._installed("WindSwayExtra", "42")
        self.assertIsNone(fixmods.installed_target_files(self.install, "WindSway", "client/X.lua"))

    def test_targetFoundByModId(self):
        # the Living Props community patch: right mod id, folder "YOUR_MOD_HERE" (2026-12-23)
        self._installed("YOUR_MOD_HERE", "42")
        with open(os.path.join(self.install, "1/mods/YOUR_MOD_HERE/42/mod.info"), "w") as f:
            f.write("id=WindSway\n")
        self.assertIsNotNone(fixmods.installed_target_files(self.install, "WindSway", "client/X.lua"))

    def test_undeclaredOverrideNeedsChecksum(self):
        # a file with the target's path that nobody listed in OVERRIDES (Project Cook, 2026-12-23)
        self._installed("WindSway", "42")
        d = make_mod(self.root, "PZButter_WindSway", "require=\\WindSway\nloadModAfter=WindSway\n", {"client/X.lua": "ours\n", "client/PZB_New.lua": "new\n"})
        self.assertIn("override client/X.lua has no reviewed upstream checksum", fixmods.override_problems(d, "PZButter_WindSway", self.install))
        self.assertEqual([p for p in fixmods.override_problems(d, "PZButter_WindSway", self.install) if "PZB_New" in p], [])

    def test_oneChecksumPerVersionFolder(self):
        a = self.target("lineA\n")
        b = os.path.join(self.install, "123/mods/XensEnhancedGUI", "42.20", "media", "lua", "client", "XEG")
        os.makedirs(b)
        with open(os.path.join(b, "XEG_QuickAccess.lua"), "w") as f:
            f.write("lineA\n\n")
        d = self.override()
        self.reviewed(d, "lineA\n")
        with open(os.path.join(d, "upstream/client/XEG/XEG_QuickAccess.lua.sha256"), "a") as f:
            f.write(hashlib.sha256(b"lineA\n\n").hexdigest() + "\n")
        self.assertEqual([p for p in fixmods.check(d, install_root=self.install) if "checksum" in p or "differs" in p], [])

    def test_staleOverrideFlagged(self):
        self.target("lineA\nlineB\nnew upstream line\n")
        d = self.override()
        self.reviewed(d, "lineA\nlineB\n")
        problems = [p for p in fixmods.check(d, install_root=self.install) if "stale" in p]
        self.assertEqual(len(problems), 1)
        self.assertIn("differs from the reviewed upstream", problems[0])

    def test_staleOverrideOfUnshippedModOnlyWarns(self):
        # a held mod never reaches players, so a target update must not stop the build (G2 2026-11-30)
        self.target("lineA\nlineB\nnew upstream line\n")
        d = self.override()
        self.reviewed(d, "lineA\nlineB\n")

        def stale_lines():
            with contextlib.redirect_stdout(io.StringIO()) as out:
                fixmods.main(["--install", self.install, d])
            return [l for l in out.getvalue().splitlines() if "stale" in l]
        shipped = stale_lines()
        self.assertEqual(len(shipped), 1)
        self.assertNotIn("warning", shipped[0])
        with open(os.path.join(self.root, "UNSHIPPED"), "w") as f:
            f.write("# held\n%s\n" % os.path.basename(d))
        held = stale_lines()
        self.assertEqual(len(held), 1)
        self.assertIn("warning (unshipped)", held[0])

    def test_deletedUpstreamLineFlagged(self):
        self.target("lineA\n")
        d = self.override()
        self.reviewed(d, "lineA\nlineB\n")
        problems = [p for p in fixmods.check(d, install_root=self.install) if "stale" in p]
        self.assertEqual(len(problems), 1, "upstream deletion was not detected")

    def test_reorderedUpstreamLinesFlagged(self):
        self.target("lineB\nlineA\n")
        d = self.override()
        self.reviewed(d, "lineA\nlineB\n")
        problems = [p for p in fixmods.check(d, install_root=self.install) if "stale" in p]
        self.assertEqual(len(problems), 1, "upstream reordering was not detected")

    def test_freshOverridePasses(self):
        self.target("lineA\nlineB\n")
        d = self.override()
        self.reviewed(d, "lineA\nlineB\n")
        self.assertEqual(fixmods.check(d, install_root=self.install), [])

    def test_overrideMustNotStopWithoutPZButter(self):
        # Viewpoint Wind Sway, 2026-12-27: without PZ Butter the copy returned at once, and the target's own file was not loaded either
        self.target("lineA\n")
        d = self.override(quick="-- head\nif not PZButter then return end\nlineA\n")
        self.reviewed(d, "lineA\n")
        flagged = lambda: [p for p in fixmods.check(d, install_root=self.install) if "stops without PZ Butter" in p]
        self.assertEqual(len(flagged()), 1)
        info = os.path.join(d, "42", "mod.info")
        with open(info) as f:
            text = f.read()
        with open(info, "w") as f:
            f.write(text.replace("require=", "require=\\PZButter,"))
        self.assertEqual(flagged(), [], "an add-on that requires PZ Butter never runs without it")

    def test_targetNotInstalledSkipped(self):
        d = self.override(quick="lineA\n")
        self.assertEqual(fixmods.check(d, install_root=self.install), [])
        self.assertEqual(fixmods.check(d, install_root=None), [])  # no --install: unchecked

    def test_missingBuiltForFlagged(self):
        d = self.override(built_for=False)
        self.assertEqual([p for p in fixmods.check(d) if "BUILT_FOR" in p],
                         ["has file overrides but no `local BUILT_FOR =` version check in its Lua"])

    def test_hashReviewedOverrideNeedsNoBuiltFor(self):
        self.target("lineA\nlineB\n")
        d = self.override(built_for=False)
        self.reviewed(d, "lineA\nlineB\n")
        for rel, body in (("XEG_Hud.lua", b"hud\n"), ("XEG_MiniHealth.lua", b"mini\n")):
            p = os.path.join(d, "upstream", "client", "XEG", rel + ".sha256")
            with open(p, "w") as f:
                f.write(hashlib.sha256(body).hexdigest() + "\n")
        self.assertEqual([p for p in fixmods.check(d, install_root=self.install) if "BUILT_FOR" in p], [],
                         "a full-file override whose every file has a reviewed hash is checked by the hash, not by BUILT_FOR")


class AddModTest(unittest.TestCase):
    """runlib.sh add_mod: run.sh --add-mod edits default.txt and the bench save's mods.txt with it."""

    def add(self, text, mid):
        import subprocess
        p = os.path.join(tempfile.mkdtemp(), "list.txt")
        with open(p, "w") as f:
            f.write(text)
        lib = os.path.join(os.path.dirname(os.path.abspath(__file__)), "runlib.sh")
        subprocess.run(["bash", "-c", 'source "$0"; add_mod "$1" "$2"', lib, p, mid], check=True)
        with open(p) as f:
            return f.read()

    def test_addModWritesBoth(self):
        block = "VERSION = 1,\n\nmods\n{\n    mod = ZombieBuddy,\n    mod = PZButter,\n}\n\nmaps\n{\n}\n"
        out = self.add(block, "PZButter_KI5")
        self.assertIn("    mod = PZButter,\n    mod = PZButter_KI5,\n}\n\nmaps", out)
        self.assertEqual(self.add(out, "PZButter_KI5"), out)  # already listed: unchanged
        self.assertEqual(self.add("mod = ZombieBuddy,\n", "PZButter_KI5"), "mod = ZombieBuddy,\n    mod = PZButter_KI5,\n")

    def run_lib(self, fn, text, mid):
        import subprocess
        p = os.path.join(tempfile.mkdtemp(), "list.txt")
        with open(p, "w") as f:
            f.write(text)
        lib = os.path.join(os.path.dirname(os.path.abspath(__file__)), "runlib.sh")
        subprocess.run(["bash", "-c", 'source "$0"; ' + fn + ' "$1" "$2"', lib, p, mid], check=True)
        with open(p) as f:
            return f.read()

    def test_removeModWritesBoth(self):
        block = "mods\n{\n    mod = CD_Perf,\n    mod = CD_PerfX,\n    mod = PZButter,\n}\n"
        out = self.run_lib("remove_mod", block, "CD_Perf")
        self.assertEqual(out, "mods\n{\n    mod = CD_PerfX,\n    mod = PZButter,\n}\n")  # only the exact id
        self.assertEqual(self.run_lib("remove_mod", out, "CD_Perf"), out)  # not listed: unchanged

if __name__ == "__main__":
    unittest.main()
