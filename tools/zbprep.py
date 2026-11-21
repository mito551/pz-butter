#!/usr/bin/env python3
"""Prepare ZombieBuddy for a measured run of this checkout's build (user-approved 2026-11-20).
  zbprep.py on ID...   back up config.json (and mod_approvals.json) once, drop PZOptPreloader from preload_mods, register PZButter there,
                       and approve the installed jar of each mod ID (PZButter, PZButter_Viewpoint, ...) by its SHA-256
  zbprep.py off        restore config.json from the backup (approvals stay: they are hashes of our own builds)
PZ_DIR defaults to the Steam library under ~/.steam."""
import hashlib, json, os, shutil, sys

PZ = os.environ.get("PZ_DIR", os.path.expanduser("~/.steam/steam/steamapps/common/ProjectZomboid"))
USER = os.path.join(os.path.dirname(os.path.dirname(PZ)), "compatdata/108600/pfx/drive_c/users/steamuser")
ZB = os.path.join(USER, ".zombie_buddy")
CFG, APPR = os.path.join(ZB, "config.json"), os.path.join(ZB, "mod_approvals.json")
AUTHOR = 76561197965732379   # the project author, already in trusted_authors


def jars(mod_id):
    for root, _, files in os.walk(os.path.join(USER, "Zomboid/mods", mod_id)):
        for f in files:
            if f.endswith(".jar"):
                yield os.path.join(root, f)


def on(ids):
    for p in (CFG, APPR):
        if not os.path.exists(p + ".p30.bak"):
            shutil.copy2(p, p + ".p30.bak")
    c = json.load(open(CFG))
    c["preload_mods"].pop("PZOptPreloader", None)
    if "PZButter" in ids:   # a first registration only takes effect on the next start: write it so the first run already has PZ Butter
        base = "C:\\users\\steamuser\\Zomboid\\mods\\PZButter\\42\\"
        c["preload_mods"].setdefault("PZButter", {"infPath": base + "mod.info", "jarPath": base + "media\\java\\common\\PZButter.jar"})
    json.dump(c, open(CFG, "w"), indent=2)
    a = json.load(open(APPR))
    have = {(e["id"], e.get("jar_hash")) for e in a["mods"]}
    for i in ids:
        for j in jars(i):
            h = hashlib.sha256(open(j, "rb").read()).hexdigest()
            if (i, h) not in have:
                a["mods"].append({"id": i, "jar_hash": h, "decision": True, "author_id": AUTHOR})
                print("approved", i, h[:12])
    json.dump(a, open(APPR, "w"), indent=2)


def off():
    if os.path.exists(CFG + ".p30.bak"):
        shutil.copy2(CFG + ".p30.bak", CFG)
        os.remove(CFG + ".p30.bak")
        print("config restored")


if __name__ == "__main__":
    if sys.argv[1:2] == ["on"] and len(sys.argv) > 2:
        on(sys.argv[2:])
    elif sys.argv[1:2] == ["off"]:
        off()
    else:
        sys.exit(__doc__)
