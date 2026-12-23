#!/usr/bin/env python3
"""Update ledger snapshot (docs/todo/updates.txt): one line per full-file override of a fix mod, against the installed Workshop copy.

usage: tools/updates.py [WORKSHOP_DIR]      (default: the Steam Workshop folder of Project Zomboid)
status: current (installed file hash is a reviewed one) | STALE (differs: rebase the copy and its checksum) | not installed (target absent, unchecked)
Paste the output into the "Mods" section of docs/todo/updates.txt with the date. Read-only.
"""
import pzdir
import hashlib, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import fixmods

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT = pzdir.workshop()


def rows(root):
    held = fixmods.unshipped(os.path.join(HERE, "mod", "UNSHIPPED"))
    for d in fixmods.fix_mod_dirs(os.path.join(HERE, "mod")):
        mod = os.path.basename(d)
        for rel, installed in fixmods.overrides(d, root).items():
            sums = os.path.join(d, "upstream", *rel.split("/")) + ".sha256"
            if not installed:
                status = "not installed"
            elif not os.path.isfile(sums):
                status = "STALE (no reviewed checksum)"
            else:
                with open(sums, encoding="ascii") as f:
                    ok = {l.split()[0] for l in f if l.strip()}
                bad = [p for p in installed if hashlib.sha256(open(p, "rb").read()).hexdigest() not in ok]
                status = "STALE: " + ", ".join(os.path.relpath(p, root).split(os.sep)[0] for p in bad) if bad else "current"
            yield "%s | %s | %s%s" % (mod, rel, status, " (unshipped)" if mod in held else "")


if __name__ == "__main__":
    for r in rows(sys.argv[1] if len(sys.argv) > 1 else DEFAULT):
        print(r)
