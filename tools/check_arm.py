#!/usr/bin/env python3
"""Fail when `X.on = Settings.flag("k")` is written for a guard that is named k: that is X.arm()."""
import glob
import os
import re
import sys

here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
files = glob.glob(os.path.join(here, "src", "pzbutter", "**", "*.java"), recursive=True)
decl = {}
for f in files:
    cls = os.path.basename(f)[:-5]
    for m in re.finditer(r'\b(\w+)\s*=\s*new Guard\("([^"]+)"', open(f).read()):
        decl[(cls, m.group(1))] = m.group(2)
bad, kept = [], 0
for f in files:
    cls = os.path.basename(f)[:-5]
    for m in re.finditer(r'\b((?:\w+\.)?)(\w+)\.on *= *Settings\.flag\("(\w+)"\)', open(f).read()):
        owner = m.group(1)[:-1] if m.group(1) else cls
        if decl.get((owner, m.group(2))) == m.group(3):
            bad.append("%s: %s%s.on = Settings.flag(\"%s\") -> use arm()" % (os.path.basename(f), m.group(1), m.group(2), m.group(3)))
        else:
            kept += 1
print("\n".join(bad))
print("arm check: %d `.on = Settings.flag` lines kept (guard name differs from the key), %d to convert" % (kept, len(bad)))
sys.exit(1 if bad else 0)
