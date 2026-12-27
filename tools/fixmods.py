#!/usr/bin/env python3
"""Package rules for PZ Butter's fix mods (Plan 17): one PZButter_<Target> mod per target mod.

check(mod_dir, packaged=False) -> list of problems (empty: the mod passes).
  - id starts with PZButter_ and matches the folder name
  - loadModAfter= names the target(s); require= names them too (a fix MUST depend on its target),
    except a multi-target fix, whose targets go in loadModAfter= only
  - javaJarFile= needs require=\\ZombieBuddy
  - require=\\PZButter needs the `if not PZButter ... then return end` guard in every Lua file
  - a packaged copy has no tools/ or upstream/

CLI: fixmods.py [--install ROOT] [--packaged] MOD_DIR...  (prints problems, exit 1 if any)
     fixmods.py --shipped MOD_ROOT        (prints the PZButter_* folders not in MOD_ROOT/UNSHIPPED)
"""
import functools
import glob
import hashlib
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import modinfo

MULTI_TARGET = {"PZButter_Mods"}
NOT_TARGETS = {"ZombieBuddy", "PZButter"}
GUARD = re.compile(r"^\s*if\s+not\s+\(?\s*PZButter\b.*\breturn\b", re.M)

# Full-file overrides: fix mod id -> {override path under 42/media/lua/: target mod folder name}.
# A copy drifts when the target mod updates its file (Plan 18 B-D8-9): the copy then silently
# reverts those changes. With --install, check() compares every installed
# file with upstream/<override>.sha256 so deletions and reordering are visible too. A target that
# is not installed under --install is simply unchecked today.
# With --install the overrides are found by themselves (overrides()); this list also makes a missing file or version check a problem.
OVERRIDES = {
    "PZButter_AuthenticZ": {r: "Authentic Z - Current" for r in (
        "client/AuthenticZ_GlowstickGround.lua", "client/AuthenticZ_GroundItemSpawner.lua",
        "client/AuthenticZ_HotbarVisibility.lua", "server/AuthenticZ_Glowstick.lua")},
    "PZButter_Bicycle": {"shared/Bicycle/SpawnEngine.lua": "Bicycle"},
    "PZButter_TrippingZombies": {"server/TrippingZombies/TrippingZombies.lua": "TrippingZombies"},
    "PZButter_CyesPushDoors": {r: "CyesPushDoors" for r in (
        "client/CyesPushDoors_ModOptions.lua", "shared/CyesPushDoors/Hook.lua")},
    "PZButter_DamnSpawns": {"server/DAMN_Spawns.lua": "damnlib"},
    "PZButter_EvolvingTraitsWorld": {r: "Evolving Traits World" for r in (
        "client/ETW_ByTimeClient.lua", "shared/TraitSpecific/ETW_Gourmand.lua", "shared/TraitsLogic/ETW_ItemTraits.lua",
        "client/ETW_Moodles.lua", "client/ETW_ServerCommands.lua", "client/TraitsLogic/ETW_GymRatClient.lua",
        "client/TraitsLogic/ETW_NearbyZombieScanner.lua", "server/TraitsLogic/ETW_Alcoholic.lua",
        "server/TraitsLogic/ETW_EventsOrchestrator.lua", "shared/ETW_CombinedTraitFunctions.lua",
        "client/ETW_ByTimeClient.lua", "shared/TraitSpecific/ETW_Gourmand.lua", "shared/TraitsLogic/ETW_ItemTraits.lua")},
    "PZButter_LivingWorld": {"server/LivingWorld/Driving/Lanes.lua": "LivingWorld", "server/LivingWorld/ZombieGrid.lua": "LivingWorld"},
    "PZButter_LongTermPreservationExtended": {r: "LongTermPreservationExtended" for r in (
        "server/items/SeedDistribution_Tea.lua", "server/items/SeedDistribution_Oat.lua")},
    "PZButter_QoLCompendium": {r: "QoLCompendium" for r in ("client/qolc_immersive_overlays.lua", "server/Items/qolc_nutritionist_distributions.lua")},
    "PZButter_TrippingZombies": {"server/TrippingZombies/TrippingZombies.lua": "TrippingZombies"},
    "PZButter_WhoseKeyIsThis": {r: "WhoseKeyIsThis" for r in ("client/WKT_GroundKeys.lua", "client/WKT_InventoryMark.lua")},
    "PZButter_WindSway": {"client/WindSway_Options.lua": "WindSway"},
    "PZButter_XensEnhancedGUI": {"client/XEG/XEG_QuickAccess.lua": "XensEnhancedGUI", "client/XEG/XEG_Hud.lua": "XensEnhancedGUI",
                                "client/XEG/XEG_MiniHealth.lua": "XensEnhancedGUI"},
}


_ids = modinfo.split_ids
read_info = modinfo.read_info


@functools.lru_cache(maxsize=None)
def installed_folders(install_root):
    """{mod id or folder name: [mod folders]} of a Workshop folder (<root>/<item>/mods/<folder>).

    By id too: a mod's folder can have any name (the Living Props community patch ships as "YOUR_MOD_HERE").
    """
    out = {}
    for folder in sorted(glob.glob(os.path.join(glob.escape(install_root), "*", "mods", "*"))):
        names = {os.path.basename(folder)}
        for d in modinfo.version_dirs(folder):
            names.add(modinfo.read_dir(d).get("id", "").lstrip("\\"))
        for n in names - {""}:
            out.setdefault(n, []).append(folder)
    return out


def installed_target_files(install_root, target, rel):
    """Paths of the installed target's copies of the override file; None when not installed. target: mod id or folder name.

    A copy lives at <target>/{42,42.*,common,}/media/lua/<rel>; the target folder name may hold spaces.
    """
    found = []
    for folder in installed_folders(install_root).get(target, ()):
        for v in [""] + sorted(os.listdir(folder)):
            p = os.path.join(folder, v, "media", "lua", *rel.split("/"))
            if (v in ("", "common") or v.startswith("42")) and os.path.isfile(p):
                found.append(p)
    return found or None


def overrides(mod_dir, install_root):
    """{override path under media/lua: [installed target files]}: the declared ones and every other Lua file that has the path of a
    file of a required mod (the game then loads only one of the two)."""
    mod_id = os.path.basename(os.path.normpath(mod_dir))
    declared = OVERRIDES.get(mod_id, {})
    targets = [t for t in _ids(modinfo.read_dir(os.path.join(mod_dir, "42")).get("require", "")) if t not in NOT_TARGETS]
    lua = os.path.join(mod_dir, "42", "media", "lua")
    rels = set(declared)
    for base, _, files in os.walk(lua):
        rels |= {os.path.relpath(os.path.join(base, f), lua).replace(os.sep, "/") for f in files if f.endswith(".lua")}
    out = {}
    for rel in sorted(rels):
        found = set()
        for t in targets + ([declared[rel]] if rel in declared else []):
            found |= set(installed_target_files(install_root, t, rel) or ())
        if found or rel in declared:
            out[rel] = sorted(found)
    return out


def override_problems(mod_dir, mod_id, install_root):
    if not install_root:
        return []
    problems = []
    for rel, installed in overrides(mod_dir, install_root).items():
        override = os.path.join(mod_dir, "42", "media", "lua", *rel.split("/"))
        if not os.path.isfile(override):
            problems.append("override %s is missing (declared in OVERRIDES)" % rel)
            continue
        if not installed:
            continue
        checksum_path = os.path.join(mod_dir, "upstream", *rel.split("/")) + ".sha256"
        if not os.path.isfile(checksum_path):
            problems.append("override %s has no reviewed upstream checksum" % rel)
            continue
        # The reviewed hash is the authority: an override may rewrite its file as heavily as it needs to, so a
        # line that upstream has and the copy lacks is no drift. Any installed copy that differs from a reviewed one is.
        with open(checksum_path, encoding="ascii") as f:   # one reviewed hash per line: a target may ship one copy per version folder
            expected = {l.split()[0] for l in f if l.strip()}
        for p in installed:
            with open(p, "rb") as f:
                if hashlib.sha256(f.read()).hexdigest() not in expected:
                    problems.append("override %s is stale: installed %s differs from the reviewed upstream "
                                    "(rebase the copy and checksum)" % (rel, os.path.relpath(p, install_root)))
    return problems


def claim_copy_problems(mod_dir, core_claim=None):
    """Every PZBClaim.lua in a fix mod must equal the core's bytes: the engine loads one file per path."""
    if core_claim is None:
        core_claim = os.path.join(os.path.dirname(os.path.normpath(mod_dir)), "PZButter", "42", "media", "lua",
                                  "shared", "PZBClaim.lua")
    if not os.path.isfile(core_claim):
        return []
    with open(core_claim, "rb") as f:
        want = f.read()
    problems = []
    for base, _, files in os.walk(mod_dir):
        for name in files:
            if name != "PZBClaim.lua":
                continue
            p = os.path.join(base, name)
            with open(p, "rb") as f:
                if f.read() != want:
                    problems.append("%s differs from the core PZBClaim.lua" % os.path.relpath(p, mod_dir))
    return problems


def is_shim(mod_dir):
    """A data-only mod kept for old mod lists: it requires PZButter_Mods and no version folder has media/."""
    try:
        if "PZButter_Mods" not in _ids(read_info(os.path.join(mod_dir, "42", "mod.info")).get("require", "")):
            return False
        for name in os.listdir(mod_dir):
            if os.path.isdir(os.path.join(mod_dir, name, "media")):
                return False
    except OSError:
        return False
    return True


def check(mod_dir, packaged=False, install_root=None):
    problems = []
    info_path = os.path.join(mod_dir, "42", "mod.info")
    if not os.path.isfile(info_path):
        return ["no 42/mod.info"]
    info = read_info(info_path)
    mod_id = info.get("id", "")
    if not mod_id.startswith("PZButter_"):
        problems.append("id %s does not start with PZButter_" % mod_id)
    if mod_id != os.path.basename(os.path.normpath(mod_dir)):
        problems.append("id %s is not the folder name" % mod_id)
    require = _ids(info.get("require", ""))
    targets = [t for t in _ids(info.get("loadModAfter", "")) if t not in NOT_TARGETS]
    if not targets:
        problems.append("loadModAfter= names no target")
    if mod_id not in MULTI_TARGET:
        for t in targets:
            if t not in require:
                problems.append("require= lacks target %s" % t)
    if info.get("javaJarFile") and "ZombieBuddy" not in require:
        problems.append("javaJarFile= without require=\\ZombieBuddy")
    if "PZButter" in require:
        for base, _, files in os.walk(mod_dir):
            parts = os.path.relpath(base, mod_dir).split(os.sep)
            # tools/ and upstream/ are reference-only and never shipped (the
            # packaged check already demands they be absent from a package);
            # the guard applies to shipped Lua only.
            if parts[0] in ("tools", "upstream") or parts[:2] in (("42", "tools"), ("42", "upstream")):
                continue
            for name in files:
                if not name.endswith(".lua"):
                    continue
                if name == "PZBClaim.lua":
                    continue
                p = os.path.join(base, name)
                with open(p, encoding="utf-8", errors="replace") as f:
                    content = f.read()
                    # guard must be the first statement (not buried in a function)
                    first_code = None
                    for line in content.splitlines():
                        s = line.strip()
                        if not s or s.startswith("--"):
                            continue
                        first_code = s
                        break
                    if not (first_code and GUARD.match(first_code)):
                        problems.append("%s: no leading `if not PZButter ... return end` guard"
                                        % os.path.relpath(p, mod_dir))
    else:
        # the add-on also runs without PZ Butter, and its copy is the only one the game loads: a copy that stops there takes the target's file away
        for rel in overrides(mod_dir, install_root) if install_root else ():
            p = os.path.join(mod_dir, "42", "media", "lua", *rel.split("/"))
            if os.path.isfile(p):
                with open(p, encoding="utf-8", errors="replace") as f:
                    if any(GUARD.match(line.strip()) for line in f):
                        problems.append("override %s stops without PZ Butter, but the mod does not require it" % rel)
    if packaged:
        for sub in ("tools", "upstream"):
            if os.path.isdir(os.path.join(mod_dir, sub)) or os.path.isdir(os.path.join(mod_dir, "42", sub)):
                problems.append("packaged copy has %s/" % sub)
    if not packaged and mod_id in OVERRIDES and not all(os.path.isfile(os.path.join(mod_dir, "upstream", *rel.split("/")) + ".sha256")
                                       for rel in OVERRIDES[mod_id]):   # a hash-reviewed override is checked by its hash
        found = False
        for base, _, files in os.walk(os.path.join(mod_dir, "42", "media", "lua")):
            for name in files:
                if name.endswith(".lua"):
                    with open(os.path.join(base, name), encoding="utf-8", errors="replace") as f:
                        found |= "local BUILT_FOR =" in f.read()
        if not found:
            problems.append("has file overrides but no `local BUILT_FOR =` version check in its Lua")
    problems += claim_copy_problems(mod_dir)
    problems += override_problems(mod_dir, os.path.basename(os.path.normpath(mod_dir)), install_root)
    return problems


def unshipped(path):
    """mod/UNSHIPPED: one mod id per line; # comments and blank lines are ignored."""
    try:
        with open(path, encoding="utf-8") as f:
            return {l.strip() for l in f if l.strip() and not l.strip().startswith("#")}
    except OSError:
        return set()


def fix_mod_dirs(mod_root):
    try:
        names = sorted(os.listdir(mod_root))
    except OSError:
        return []
    return [os.path.join(mod_root, n) for n in names
            if n.startswith("PZButter_") and os.path.isdir(os.path.join(mod_root, n))]


def shipped(mod_root):
    skip = unshipped(os.path.join(mod_root, "UNSHIPPED"))
    return [d for d in fix_mod_dirs(mod_root) if os.path.basename(d) not in skip]


def shipped_jars(mod_root, build_root):
    """JARs in the build output belonging to the core and shipped fix mods."""
    modules = [os.path.join(mod_root, "PZButter")] + shipped(mod_root)
    out = []
    for d in modules:
        built = os.path.join(build_root, os.path.basename(d))
        for root, dirs, files in os.walk(built):
            dirs.sort()
            for name in sorted(files):
                if name.endswith(".jar"):
                    out.append(os.path.join(root, name))
    return out


def main(argv):
    if argv[:1] == ["--shipped-jars"]:
        if len(argv) != 3:
            raise SystemExit("usage: fixmods.py --shipped-jars MOD_ROOT BUILD_ROOT")
        for jar in shipped_jars(argv[1], argv[2]):
            print(jar)
        return
    if argv[:1] == ["--is-shim"]:
        return 0 if len(argv) == 2 and is_shim(argv[1]) else 1
    if argv[:1] == ["--shipped"]:
        for d in shipped(argv[1]):
            print(d)
        return 0
    install_root = None
    dirs = []
    it = iter(argv)
    for a in it:
        if a == "--install":
            install_root = next(it, None)
        elif a != "--packaged":
            dirs.append(a)
    bad = 0
    for d in dirs:
        name = os.path.basename(os.path.normpath(d))
        held = name in unshipped(os.path.join(os.path.dirname(os.path.normpath(d)), "UNSHIPPED"))
        for p in check(d, "--packaged" in argv, install_root):
            if held and " is stale: " in p:   # a held mod never reaches players: its target's update is a rebase task, not a build stop
                print("fixmods: warning (unshipped): %s: %s" % (name, p))
                continue
            print("fixmods: %s: %s" % (name, p))
            bad += 1
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
