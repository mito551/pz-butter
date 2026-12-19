#!/usr/bin/env python3
"""C-377: every member our code reads by name through reflection (getDeclaredField, findVarHandle, ... with a string literal)
must be declared by some class in the jars it runs against; reflection hides port breaks from the compiler (LuaBudget on 42.23).
  tools/reflaudit.py JAR_OR_DIR...   e.g. the game jar, build/PZButter.jar, the workshop content folder
Prints every asked name that no class in those jars declares, with the files asking for it; exit 1 if any. A name declared
somewhere can still sit on the wrong class: the literal X.class reads were also checked by javap (2026-12-19, all 38 resolve)."""
import os, re, struct, sys, zipfile
def members(data):
    o = 10; n = struct.unpack('>H', data[8:10])[0]; utf = {}; i = 1
    while i < n:
        t = data[o]
        if t == 1:
            l = struct.unpack('>H', data[o+1:o+3])[0]; utf[i] = data[o+3:o+3+l].decode('utf-8', 'replace'); o += 3 + l
        elif t in (7, 8, 16, 19, 20): o += 3
        elif t == 15: o += 4
        elif t in (3, 4, 9, 10, 11, 12, 17, 18): o += 5
        elif t in (5, 6): o += 9; i += 1
        else: raise ValueError(t)
        i += 1
    o += 6; ic = struct.unpack('>H', data[o:o+2])[0]; o += 2 + 2 * ic
    out = set()
    for _ in range(2):
        cnt = struct.unpack('>H', data[o:o+2])[0]; o += 2
        for _ in range(cnt):
            out.add(utf[struct.unpack('>H', data[o+2:o+4])[0]]); ac = struct.unpack('>H', data[o+6:o+8])[0]; o += 8
            for _ in range(ac):
                l = struct.unpack('>I', data[o+2:o+6])[0]; o += 6 + l
    return out


def jars(args):
    for a in args:
        if os.path.isdir(a):
            for r, _, fs in os.walk(a):
                yield from (os.path.join(r, f) for f in fs if f.endswith(".jar"))
        else:
            yield a


ASK = re.compile(r'(?:getDeclaredField|getField|getDeclaredMethod|getMethod|findVarHandle|findStaticVarHandle|findVirtual|findStatic'
                 r'|findGetter|findStaticGetter|findSetter)\([^";]{0,60}"([A-Za-z_$][\w$]*)"')

if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    src = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../src/pzbutter")
    asked = {}
    for r, _, fs in os.walk(src):
        for f in fs:
            if f.endswith(".java"):
                p = os.path.join(r, f)
                for n in ASK.findall(open(p, encoding="utf-8").read()):
                    if not n.startswith("pzb$"):   # fields our own rewrites add
                        asked.setdefault(n, set()).add(os.path.relpath(p, src))
    have = set()
    for j in jars(sys.argv[1:]):
        try:
            z = zipfile.ZipFile(j)
        except Exception:
            continue
        for e in z.namelist():
            if e.endswith(".class"):
                try:
                    have |= members(z.read(e))
                except Exception:
                    pass
    missing = sorted(n for n in asked if n not in have)
    for n in missing:
        print(n, " ".join(sorted(asked[n])))
    print(len(asked), "names asked,", len(missing), "declared nowhere")
    sys.exit(1 if missing else 0)
