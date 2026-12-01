"""modlist: mod list for a per-target test save (plan Task 2 step 5 / Task 5 step 1).

    python3 tools/modlist.py write OUT ID...   write a default.txt with ZombieBuddy, PZButter, the ids and every require= of them
    python3 tools/modlist.py check LIST        every listed mod and its requirements installed? exit 1 and name the missing ones
"""
import glob
import os
import re
import sys

Z = os.environ.get("Z", os.path.expanduser("~/Zomboid"))
WORKSHOP = os.environ.get("WORKSHOP", os.path.expanduser("~/.steam/steam/steamapps/workshop/content/108600"))


def installed():
    """id -> list of require sets, one per mod.info (version folders differ: the game loads one of them)."""
    out = {}
    for root in (os.path.join(Z, "mods"), WORKSHOP):
        for p in glob.glob(os.path.join(root, "**", "mod.info"), recursive=True):
            try:
                text = open(p, errors="replace").read()
            except OSError:
                continue
            m = re.search(r"^id=(.+)$", text, re.M)
            if m:
                req = re.search(r"^require=(.*)$", text, re.M)
                out.setdefault(m.group(1).strip(), []).append(
                    [r.strip().lstrip("\\") for r in (req.group(1).split(",") if req else []) if r.strip()])
    return out


def closure(ids, info=None):
    """ids plus requirements, requirements first; ZombieBuddy and PZButter lead."""
    info = info or installed()
    order = []

    def add(i):
        if i in order:
            return
        for r in sorted({x for v in info.get(i, [[]])[:1] for x in v}):   # the first mod.info is the one the game picks
            add(r)
        order.append(i)

    for i in ["ZombieBuddy", "PZButter"] + list(ids):
        add(i)
    return order


def write(path, ids):
    lst = closure(ids)
    body = "".join("    mod = %s,\n" % i for i in lst)
    open(path, "w").write("VERSION = 1,\n\nmods\n{\n%s}\n\nmaps\n{\n}\n" % body)
    return lst


def check(path):
    info = installed()
    listed = [m.strip().lstrip("\\") for m in re.findall(r"^\s*mod\s*=\s*([^,\n]+),", open(path).read(), re.M)]
    bad = [i for i in listed if i not in info]
    for i in listed:
        sets = info.get(i, [[]])
        if i in info and not any(all(r in info for r in v) for v in sets):   # a mod is fine when one of its version folders has every requirement installed (the game loads one of them; LTPE 42.20 needs nothing, 42.13 needs SKITTLE_LongTermPreservation)
            for r in sorted({x for x in sets[0] if x not in info}):
                bad.append("%s requires %s" % (i, r))
    return bad


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "write":
        print(",".join(write(sys.argv[2], sys.argv[3:])))
    elif len(sys.argv) == 3 and sys.argv[1] == "check":
        b = check(sys.argv[2])
        print("\n".join(b) or "ok")
        sys.exit(1 if b else 0)
    else:
        sys.exit(__doc__)
