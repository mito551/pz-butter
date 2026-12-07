#!/usr/bin/env python3
"""Update ledger snapshot (docs/todo/updates.txt): one line per full-file override of a fix mod, against the installed Workshop copy.

usage: tools/updates.py [WORKSHOP_DIR]      (default: the Steam Workshop folder of Project Zomboid)
status: current (installed file hash is a reviewed one) | STALE (differs: rebase the copy and its checksum) | not installed (target absent, unchecked)
Paste the output into the "Mods" section of docs/todo/updates.txt with the date. Read-only.
"""
import hashlib, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import fixmods

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT = os.path.expanduser("~/.local/share/Steam/steamapps/workshop/content/108600")


def rows(root):
    held = fixmods.unshipped(os.path.join(HERE, "mod", "UNSHIPPED"))
    for mod, files in sorted(fixmods.OVERRIDES.items()):
        for rel, target in sorted(files.items()):
            installed = fixmods.installed_target_files(root, target, rel)
            sums = os.path.join(HERE, "mod", mod, "upstream", *rel.split("/")) + ".sha256"
            if installed is None:
                status = "not installed"
            elif not os.path.isfile(sums):
                status = "STALE (no reviewed checksum)"
            else:
                with open(sums, encoding="ascii") as f:
                    ok = {l.split()[0] for l in f if l.strip()}
                same = all(hashlib.sha256(open(p, "rb").read()).hexdigest() in ok for p in installed)
                status = "current" if same else "STALE"
            yield "%s | %s | %s | %s%s" % (mod, target, rel, status, " (unshipped)" if mod in held else "")


if __name__ == "__main__":
    for r in rows(sys.argv[1] if len(sys.argv) > 1 else DEFAULT):
        print(r)
