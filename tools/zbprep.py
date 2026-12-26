#!/usr/bin/env python3
"""Prepare ZombieBuddy for a measured run of this checkout's build (user-approved 2026-11-20).
  zbprep.py on ID...   save config.json (tools/swap.py), drop PZOptPreloader from preload_mods, register PZButter there,
                       and approve the installed jar of each mod ID (PZButter, PZButter_Viewpoint, ...) by its SHA-256
  zbprep.py drop ID... save config.json, take those ids out of preload_mods (a stock arm: drop Lugli_FastLoading ...)
  zbprep.py off        config.json as the user had it (approvals stay: they are hashes of our own builds)
The Linux build (projectzomboid/ under the Steam root, 2026-12-14 on) keeps ZombieBuddy's files in ~/.zombie_buddy and the mods in
~/Zomboid/mods; the Windows build under Proton keeps both in the prefix's steamuser folder.
Only mod ids starting with PZButter are approved. config.json is saved once per calling script and comes back at `off`, when that script ends its
swaps, or at the next start of any script if it was killed. So `on`, the runs and `off` belong in one command. When a script that runs
already has config.json swapped (tools/queue.sh), `off` only puts the user's version back.
PZ_DIR defaults to the Steam library under ~/.steam."""
import pzdir
import swap
import hashlib, json, os, sys

PZ = os.environ.get("PZ_DIR") or pzdir.game()
LINUX = os.path.basename(os.path.normpath(PZ)) == "projectzomboid" or os.path.isfile(os.path.join(PZ, "projectzomboid", "projectzomboid.jar"))
USER = os.path.expanduser("~") if LINUX else os.path.join(os.path.dirname(os.path.dirname(PZ)), "compatdata/108600/pfx/drive_c/users/steamuser")
ZB = os.path.join(USER, ".zombie_buddy")
CFG, APPR = os.path.join(ZB, "config.json"), os.path.join(ZB, "mod_approvals.json")
AUTHOR = 76561197965732379   # the project author, already in trusted_authors


def jars(mod_id):
    for root, _, files in os.walk(os.path.join(USER, "Zomboid/mods", mod_id)):
        for f in files:
            if f.endswith(".jar"):
                yield os.path.join(root, f)


def write_json(path, obj):
    tmp = path + ".tmp"
    with open(tmp, "w") as f:
        json.dump(obj, f, indent=2)
    os.replace(tmp, path)   # a crash never leaves a half-written ZombieBuddy file


def caller():
    """The script that called this. A subshell ( ... ) has its script's command line and is gone at once: take the script itself."""
    def read(pid, name):
        with open("/proc/%d/%s" % (pid, name)) as f:
            return f.read()
    pid = os.getppid()
    while pid > 1:
        parent = int(read(pid, "stat").rsplit(")", 1)[1].split()[1])
        if parent <= 1 or read(parent, "cmdline") != read(pid, "cmdline"):
            break
        pid = parent
    return pid


def save():
    if not swap.holder(CFG):
        swap.begin("zbprep.py", [CFG], owner=caller())


def on(ids):
    bad = [i for i in ids if not i.startswith("PZButter")]
    if bad:   # this approves jars by hash with the project author's id: our own builds only
        sys.exit("refused: only PZButter* mod ids are approved here, not " + ", ".join(bad))
    save()
    c = json.load(open(CFG))
    c["preload_mods"].pop("PZOptPreloader", None)
    if "PZButter" in ids:   # a first registration only takes effect on the next start: write it so the first run already has PZ Butter
        if LINUX:
            base = os.path.join(USER, "Zomboid/mods/PZButter/42") + "/"
            new = {"infPath": base + "mod.info", "jarPath": base + "media/java/common/PZButter.jar"}
        else:
            base = "C:\\users\\steamuser\\Zomboid\\mods\\PZButter\\42\\"
            new = {"infPath": base + "mod.info", "jarPath": base + "media\\java\\common\\PZButter.jar"}
        c["preload_mods"].pop("PZButter", None)   # the user's entry may name a Workshop copy, which would be measured instead of this build
        c["preload_mods"] = {"PZButter": new, **c["preload_mods"]}   # ZombieBuddy preloads in file order
    for mod_id, entry in c["preload_mods"].items():   # the add-ons' entries too: this build's, not the upload folder's
        if mod_id.startswith("PZButter_"):
            for k, v in entry.items():
                entry[k] = v.replace("/Zomboid/Workshop/PZButter/Contents/mods/", "/Zomboid/mods/")
    write_json(CFG, c)
    a = json.load(open(APPR))
    have = {(e["id"], e.get("jar_hash")) for e in a["mods"]}
    for i in ids:
        for j in jars(i):
            h = hashlib.sha256(open(j, "rb").read()).hexdigest()
            if (i, h) not in have:
                a["mods"].append({"id": i, "jar_hash": h, "decision": True, "author_id": AUTHOR})
                print("approved", i, h[:12])
    write_json(APPR, a)


def drop(ids):
    save()
    c = json.load(open(CFG))
    for i in ids:
        if c["preload_mods"].pop(i, None) is not None:
            print("dropped", i)
    write_json(CFG, c)


def off():
    swap.end(by="zbprep.py")
    if swap.holder(CFG):
        swap.reset([CFG])
    print("config restored")


if __name__ == "__main__":
    try:
        if sys.argv[1:2] == ["on"] and len(sys.argv) > 2:
            on(sys.argv[2:])
        elif sys.argv[1:2] == ["drop"] and len(sys.argv) > 2:
            drop(sys.argv[2:])
        elif sys.argv[1:2] == ["off"]:
            off()
        else:
            sys.exit(__doc__)
    except swap.SwapError as e:
        sys.exit("zbprep.py: %s" % e)
