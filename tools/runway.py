#!/usr/bin/env python3
"""C-010 A1 "reverse runway": which fields does the pre-work of IsoWorld.update write that a calm zombie's update reads?
usage: runway.py census.out game.jar
census.out has a `pre` column (last) with the hits taken while IsoWorld.updateInternal ran before updateWorld, outside any zombie.
A pre site's writes = the field it stores to, or every field written under the method it calls (writes.py's walk and limits).
A calm site's reads = the field it loads, or every field read under the method it calls. Prints
`field | pre writer site | calm reader site` for each field in both, then `RUNWAY: clear` or `RUNWAY: N conflicts`.
Sites too big for the walk (400 methods) are listed as UNKNOWN and keep the verdict from saying clear."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import writes

def parse(path):
    """-> (header text, [(id, calm, other, owner, method, offset, op, target, pre)])"""
    rows, lines = [], open(path).read().split("\n")
    for line in lines[1:]:
        p = line.split(" ")
        if len(p) < 9:
            continue
        op, _, rest = p[7].partition(":")
        rows.append((int(p[0]), int(p[2]), int(p[3]), p[4], p[5], int(p[6]), op, rest, int(p[8])))
    return lines[0], rows

def touched(jar, cache, op, rest, ops):
    """fields a site touches, and whether the walk was cut."""
    name_part = rest.split(":")[0]
    owner, _, name = name_part.rpartition(".")
    if op in ("putstatic", "putfield", "getstatic", "getfield"):
        return ([name_part] if op in ops else []), False
    if op.startswith("invoke"):
        key = (owner, name, ops)
        if key not in cache:
            cache[key] = writes.collect(jar, (owner, name), ops)
        return cache[key]
    return [], False

def run(census, jarpath, out=sys.stdout):
    jar = writes.Jar(jarpath)
    _, rows = parse(census)
    cache, w, r, unknown = {}, {}, {}, []
    for id_, calm, other, owner, method, off, op, rest, pre in rows:
        site = "%s.%s@%d" % (owner.rsplit("/", 1)[-1], method, off)
        if pre > 0:
            fs, cut = touched(jar, cache, op, rest, writes.WRITE_OPS)
            if cut: unknown.append("pre " + site)
            for f in fs: w.setdefault(f, site)
        if calm > 0:
            fs, cut = touched(jar, cache, op, rest, writes.READ_OPS)
            if cut: unknown.append("calm " + site)
            for f in fs: r.setdefault(f, site)
    both = sorted(set(w) & set(r))
    for f in both:
        print("%s | %s | %s" % (f, w[f], r[f]), file=out)
    for u in unknown:
        print("UNKNOWN (walk cut): " + u, file=out)
    print("RUNWAY: clear" if not both and not unknown else "RUNWAY: %d conflicts%s" % (len(both), " (+%d unknown)" % len(unknown) if unknown else ""), file=out)
    return len(both), len(unknown)

if __name__ == "__main__":
    run(*sys.argv[1:3])
