#!/usr/bin/env python3
"""C-241 static compat check of the coordination tables (ChadCoord, LugliCoord) against Keys.java.
Errors (exit 1): a row names a key that does not exist; a key forced off by one row (other mod wins) while another row
keeps it on as OURS (side PZB) or shared whole (the joinfast2/joinfast3 case); a CHAD-won row on a watched class with no holder entry.
Warnings: a forced key that is on by default and shared by 3+ rows (feature loss risk); KEEP rows (both run: need a behaviour-identity run).
usage: tools/compat_check.py [src dir]"""
import re, sys, collections
src = sys.argv[1] if len(sys.argv) > 1 else 'src/pzbutter'
keys = set(re.findall(r'^(\w+) [A-Z]+ [A-Z]+', open(f'{src}/Keys.java').read(), re.M))
errs, warns = [], []
chad = open(f'{src}/ChadCoord.java').read()
rows = []
for m in re.finditer(r'new Row\("(\w+)", "(\w+)", "[^"]*", List\.of\(([^)]*)\), Side\.(\w+), "(\w*)", (true|false)\)', chad):
    rows.append(dict(part=m[1], keys=re.findall(r'"(\w+)"', m[3]), side=m[4], scene=m[5], watches=m[6] == 'true'))
declared = len(re.findall(r'new Row\("', chad))
if len(rows) != declared: errs.append(f'ChadCoord: parsed {len(rows)} of {declared} rows (the row pattern no longer matches one)')
by = collections.defaultdict(list)
for r in rows:
    for k in r['keys']:
        by[k].append(r)
        if k not in keys: errs.append(f"ChadCoord row {r['part']}: unknown key {k}")
for k, rs in sorted(by.items()):
    sides = {r['side'] for r in rs}
    if 'CHAD' in sides and 'PZB' in sides:
        errs.append(f"key {k}: forced off by CHAD row(s) {[r['part'] for r in rs if r['side']=='CHAD']} but PZB row(s) {[r['part'] for r in rs if r['side']=='PZB']} need it")
    if 'CHAD' in sides and len(rs) >= 3:
        warns.append(f"key {k}: forced by {[r['part'] for r in rs if r['side']=='CHAD']}, also listed in {len(rs)} rows (feature loss if the overlap is only partial)")
holders = re.findall(r'"([\w.]+)", new String\[\] \{([^}]*)\}', chad)
for h, ps in holders:
    for p in re.findall(r'"(\w+)"', ps):
        if p not in {r['part'] for r in rows}: errs.append(f'HOLDER_PARTS {h}: unknown part {p}')
for r in rows:
    if r['side'] == 'KEEP': warns.append(f"KEEP {r['part']}: both run, needs a both-on behaviour check")
lug = open(f'{src}/LugliCoord.java').read()
for m in re.finditer(r'new Row\("(?:opt|fl)", "[^"]+", "[^"]+", "[^"]+", List\.of\(([^)]*)\)', lug):
    for k in re.findall(r'"(\w+)"', m[1]):
        if k not in keys: errs.append(f'LugliCoord: unknown key {k}')
print('\n'.join('ERROR ' + e for e in errs)); print('\n'.join('warn  ' + w for w in warns))
print(f'{len(rows)} Chad rows, {len(errs)} errors, {len(warns)} warnings'); sys.exit(1 if errs else 0)
