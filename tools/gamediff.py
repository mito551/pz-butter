#!/usr/bin/env python3
"""
Which game classes that PZ Butter touches changed between two projectzomboid.jar files (C-320, the 42.22 -> 42.23 port).

    tools/gamediff.py OLD.jar NEW.jar [--targets build/targets.tsv] [--out report.md] [--work DIR]

Steps: unzip both jars, hash every file, take the classes our sources name (zombie.*, se.krka.*, fmod.*, strings and identifiers in src/)
plus the patch targets of build/targets.tsv (`pzbutter.Dump targets`), compare each one's methods through `javap -p -c` with
constant-pool numbers and offsets removed (so a recompile that changed nothing is not a change), and print: classes added and removed,
touched classes whose code or members changed, and the patch rows (holder, class, method) whose target method changed or vanished.
A patch row on the list is where a port starts; a row not on it needs nothing. Needs javap (JDK 25) on PATH.
"""
import argparse, glob, hashlib, json, os, re, subprocess, sys, zipfile

def unzip(jar, dest):
    if not os.path.isdir(dest):
        with zipfile.ZipFile(jar) as z: z.extractall(dest)

def sums(root):
    out = {}
    for d, _, fs in os.walk(root):
        for f in fs:
            p = os.path.join(d, f)
            with open(p, "rb") as h: out[os.path.relpath(p, root)] = hashlib.sha256(h.read()).hexdigest()
    return out

def touched(src, targets):
    refs = set()
    quoted = re.compile(r'"((?:zombie|se/krka|se\.krka|fmod|org/lwjgl|astar)[A-Za-z0-9_$/.]*)"')
    ident = re.compile(r'\b((?:zombie|fmod)(?:\.[a-z][A-Za-z0-9_]*)*\.[A-Z][A-Za-z0-9_$]*)\b')
    for f in glob.glob(os.path.join(src, "**", "*.java"), recursive=True):
        t = open(f, encoding="utf-8", errors="replace").read()
        for m in quoted.finditer(t): refs.add(m.group(1).replace(".", "/"))
        for m in ident.finditer(t): refs.add(m.group(1).replace(".", "/"))
    rows = []
    if targets and os.path.isfile(targets):
        for l in open(targets):
            p = l.rstrip("\n").split("\t")
            if len(p) > 2: rows.append(p); refs.add(p[1].replace(".", "/"))
    return refs, rows

def dump(root, classes):
    out = {}
    names = [c.replace("/", ".") for c in classes]
    for i in range(0, len(names), 60):
        r = subprocess.run(["javap", "-p", "-c", "-constants", "-cp", root] + names[i:i + 60], capture_output=True, text=True)
        cur = meth = None
        for line in r.stdout.split("\n"):
            if line.startswith("Compiled from"): continue
            if re.match(r"^\S.*\{$", line) and re.search(r"\b(class|interface|enum) ", line):
                cur = re.search(r"\b(?:class|interface|enum) ([\w.$]+)", line).group(1)
                out[cur] = {"_fields": []}; meth = None; continue
            if cur is None: continue
            if re.match(r"^  \S.*\)( throws .*)?;$", line):
                meth = line.strip(); out[cur][meth] = []; continue
            if re.match(r"^  \S.*;$", line) and meth is None:
                out[cur]["_fields"].append(line.strip()); continue
            if meth is not None:
                m = re.match(r"^\d+: (\w+)\s*(.*)$", line.strip())
                if m:
                    c = re.search(r"//\s*(.*)$", m.group(2))
                    out[cur][meth].append(m.group(1) + " " + (c.group(1) if c else re.sub(r"#\d+", "", m.group(2))))
    return out

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("old"); ap.add_argument("new")
    ap.add_argument("--targets", default="build/targets.tsv")
    ap.add_argument("--src", default="src")
    ap.add_argument("--out", default="-")
    ap.add_argument("--work", default=os.path.join(os.environ.get("TMPDIR", "/tmp"), "gamediff"))
    a = ap.parse_args()
    od, nd = os.path.join(a.work, "old"), os.path.join(a.work, "new")
    unzip(a.old, od); unzip(a.new, nd)
    so, sn = sums(od), sums(nd)
    added = sorted(k for k in sn if k not in so and k.endswith(".class"))
    removed = sorted(k for k in so if k not in sn and k.endswith(".class"))
    changed = {k for k in so if k in sn and so[k] != sn[k] and k.endswith(".class")}
    refs, rows = touched(a.src, a.targets)
    hit = sorted(r for r in refs if r + ".class" in changed)
    gone = sorted(r for r in refs if r + ".class" in so and r + ".class" not in sn)
    old, new = dump(od, hit), dump(nd, hit)
    diff = {}
    for c in old:
        if c not in new: continue
        o, n = old[c], new[c]
        ch = sorted(m for m in set(o) | set(n) if m != "_fields" and o.get(m) != n.get(m))
        if ch or o["_fields"] != n["_fields"]: diff[c] = {"methods": ch, "fields": o["_fields"] != n["_fields"]}
    lines = ["# Game jar diff", "", "old `%s`, new `%s`" % (a.old, a.new), "",
             "- classes added %d, removed %d, changed bytes %d (of all)" % (len(added), len(removed), len(changed)),
             "- classes our sources name: %d; of them changed bytes %d; with real code or member changes %d; gone %d" % (len(refs), len(hit), len(diff), len(gone)), ""]
    lines += ["## Gone (a patch or rewrite on these breaks)", ""] + ["- `%s`" % g for g in gone] + [""]
    lines += ["## Patch rows whose target method changed (holder, class, method)", ""]
    n_rows = 0
    for r in rows:
        v = diff.get(r[1].replace("/", "."))
        if not v: continue
        ms = [m for m in v["methods"] if re.search(r"\b" + re.escape(r[2]) + r"\(", m)]
        if ms: n_rows += 1; lines.append("- `%s` -> `%s.%s` (%d signature(s) changed)" % (r[0], r[1], r[2], len(ms)))
    lines += ["", "%d of %d patch rows." % (n_rows, len(rows)), "", "## Touched classes with real changes (methods changed / members changed)", ""]
    for c in sorted(diff): lines.append("- `%s`: %d method(s)%s" % (c, len(diff[c]["methods"]), ", fields/members" if diff[c]["fields"] else ""))
    lines += ["", "## Added classes", ""] + ["- `%s`" % x[:-6].replace("/", ".") for x in added]
    lines += ["", "## Removed classes", ""] + ["- `%s`" % x[:-6].replace("/", ".") for x in removed]
    text = "\n".join(lines) + "\n"
    if a.out == "-": sys.stdout.write(text)
    else: open(a.out, "w").write(text); print("wrote", a.out, "| patch rows changed", n_rows, "of", len(rows))
    json.dump(diff, open(os.path.join(a.work, "method_diff.json"), "w"))

if __name__ == "__main__":
    main()
