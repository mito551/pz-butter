#!/usr/bin/env python3
"""Check that every @Patch target still exists in the game, and that its overloads did not change.

  check_targets.py --targets TSV [--game DIR] [--jdk DIR] [--pin]      (defaults: $PZ_GAME, $JDK)

TSV is the holder dump (`pzbutter.Dump targets`, written by build.sh to build/targets.tsv): where, className, methodName, ...
A game update that renames a class or a method turns the patch into a silent no-op, and a new overload changes what a
patch binds. Prints one line per missing class or method and one per target whose descriptors differ from
tools/targets.tsv; exits 1 on any. --pin rewrites tools/targets.tsv from the game instead of comparing.
"""
import glob
import os
import re
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
PIN = os.path.join(HERE, "targets.tsv")


def read_targets(tsv_text):
    """(where, class, method) for every non-empty line of the dump, first occurrence of each class+method."""
    out, seen = [], set()
    for line in tsv_text.splitlines():
        f = line.split("\t")
        if len(f) < 3 or (f[1], f[2]) in seen:
            continue
        seen.add((f[1], f[2]))
        out.append((f[0], f[1], f[2]))
    return out


def descriptors(listing, cls, meth):
    """Sorted descriptors of the methods named meth in a `javap -s -p` listing."""
    want = cls.rsplit(".", 1)[-1] if meth == "<init>" else meth
    out, current = [], False
    for line in listing.splitlines():
        m = re.search(r'[ .]%s\(' % re.escape(want), line)
        if m and not line.startswith("    descriptor"):
            current = True
            continue
        if current and line.strip().startswith("descriptor:"):
            out.append(line.split(":", 1)[1].strip())
        current = False
    return sorted(set(out))


def diff_pins(current, pinned):
    """One line per target whose descriptor list changed. Both are {(class, method): [descriptor]}."""
    lines = []
    for key in sorted(set(current) | set(pinned)):
        if key in current and key in pinned and current[key] != pinned[key]:
            lines.append("CHANGED %s.%s  pinned %s now %s" % (key[0], key[1], "|".join(pinned[key]), "|".join(current[key])))
        elif key in current and key not in pinned:
            lines.append("UNPINNED %s.%s  %s" % (key[0], key[1], "|".join(current[key])))
    return lines


def read_pin(path):
    pinned = {}
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            f = line.rstrip("\n").split("\t")
            if len(f) == 3:
                pinned[(f[0], f[1])] = [d for d in f[2].split("|") if d]
    return pinned


def main(argv):
    game = os.environ.get("PZ_GAME", "")
    jdk = os.environ.get("JDK", "/usr/lib/jvm/java-25-openjdk")
    targets_file, pin = None, False
    args = list(argv)
    while args:
        a = args.pop(0)
        if a == "--game": game = args.pop(0)
        elif a == "--jdk": jdk = args.pop(0)
        elif a == "--targets": targets_file = args.pop(0)
        elif a == "--pin": pin = True
    if not game:
        sys.exit("check_targets: set PZ_GAME or pass --game")
    if not targets_file:
        sys.exit("check_targets: pass --targets <Dump targets output>")
    targets = read_targets(open(targets_file, encoding="utf-8").read())
    jars = sorted(glob.glob(os.path.join(game, "*.jar")))
    names = set()
    for j in jars:
        names.update(n for n in zipfile.ZipFile(j).namelist() if n.endswith(".class"))
    cp = os.pathsep.join(jars)
    cache = {}
    bad = 0
    current = {}
    for where, cls, meth in targets:
        path = cls.replace(".", "/") + ".class"
        if path not in names:
            print("MISSING CLASS  %s  (%s)" % (cls, where)); bad += 1; continue
        if cls not in cache:
            r = subprocess.run([os.path.join(jdk, "bin", "javap"), "-p", "-s", "-cp", cp, cls], capture_output=True, text=True)
            cache[cls] = r.stdout
        want = cls.rsplit(".", 1)[-1] if meth == "<init>" else meth
        if meth.startswith("*") or meth.endswith("*"):
            continue   # a pattern, no single name to pin
        descs = descriptors(cache[cls], cls, meth)
        if not descs:
            print("MISSING METHOD %s.%s  (%s)" % (cls, meth, where)); bad += 1; continue
        current[(cls, meth)] = descs
    if pin:
        with open(PIN, "w", encoding="utf-8") as f:
            for (cls, meth), d in sorted(current.items()):
                f.write("%s\t%s\t%s\n" % (cls, meth, "|".join(d)))
        print("pinned %d target(s) in %s" % (len(current), PIN))
        return 1 if bad else 0
    changes = diff_pins(current, read_pin(PIN))
    for c in changes:
        print(c)
    bad += len(changes)
    print("%d patch target(s) missing or changed" % bad)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
