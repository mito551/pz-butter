#!/usr/bin/env python3
"""Inventory of the LWJGL GL entry points the game (or a mod jar) calls.

  glsites.py --jar JAR [--jar JAR ...] [--jdk DIR] > gl-sites.tsv

Lines: glClass, glMethod, descriptor, callSites, callerClasses (up to 5, most sites first), sorted by call sites descending.
Reads `javap -c -p` for every class and matches invokestatic on org/lwjgl/opengl/GL*.
"""
import collections
import os
import re
import subprocess
import sys
import zipfile

CLASS = re.compile(r'^(?:\w+ )*(?:class|interface|enum) ([\w.$]+)')
CALL = re.compile(r'invokestatic .*// (?:InterfaceMethod|Method) (org/lwjgl/opengl/GL\w*)\.(\w+):(\(.*)$')


def scan(text):
    """[(caller, glClass, method, descriptor)] for every GL invokestatic in a javap -c -p listing."""
    out, caller = [], None
    for line in text.splitlines():
        m = CLASS.match(line)
        if m:
            caller = m.group(1)
            continue
        m = CALL.search(line)
        if m and caller:
            out.append((caller, m.group(1).replace("/", "."), m.group(2), m.group(3)))
    return out


def rows(sites):
    count = collections.Counter()
    callers = collections.defaultdict(collections.Counter)
    for caller, cls, name, desc in sites:
        count[(cls, name, desc)] += 1
        callers[(cls, name, desc)][caller] += 1
    result = []
    for key, n in count.items():
        top = [c for c, _ in callers[key].most_common(5)]
        result.append((key[0], key[1], key[2], n, ",".join(top)))
    result.sort(key=lambda r: (-r[3], r[0], r[1], r[2]))
    return result


def classes_of(jar):
    with zipfile.ZipFile(jar) as z:
        return [n[:-6].replace("/", ".") for n in z.namelist() if n.endswith(".class") and "module-info" not in n]


def main(argv):
    jars, jdk = [], os.environ.get("JDK", "/usr/lib/jvm/java-25-openjdk")
    args = list(argv)
    while args:
        a = args.pop(0)
        if a == "--jar": jars.append(args.pop(0))
        elif a == "--jdk": jdk = args.pop(0)
    if not jars:
        sys.exit("glsites: pass --jar")
    sites = []
    for jar in jars:
        names = classes_of(jar)
        for i in range(0, len(names), 200):
            r = subprocess.run([os.path.join(jdk, "bin", "javap"), "-c", "-p", "-cp", jar] + names[i:i + 200],
                               capture_output=True, text=True)
            sites.extend(scan(r.stdout))
    for r in rows(sites):
        print("\t".join(str(x) for x in r))


if __name__ == "__main__":
    main(sys.argv[1:])
