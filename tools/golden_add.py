#!/usr/bin/env python3
"""Mirror the newest Keys.java block (after the last vehicleRemoteSmooth line) into both golden files.
Usage: golden_add.py <first-new-key>   (every r.free/r.key line from that key's preceding free line to the reserved lines is appended)."""
import re, sys
keys = open('src/pzbutter/Keys.java').read()
first = sys.argv[1]
lines = keys.split('\n')
i = next(n for n, l in enumerate(lines) if f'r.key("{first}"' in l)
while i > 0 and 'r.free(' in lines[i - 1]: i -= 1
j = next(n for n, l in enumerate(lines) if 'r.reserved(' in l)
out = []
for l in lines[i:j]:
    m = re.match(r'\s*r\.free\("(.*)"\);', l)
    if m: out += m.group(1).replace('\\n', '\n').replace('\\"', '"').split('\n'); continue
    m = re.match(r'\s*r\.key\("(\w+)", (\w+), "(.*?)", \w+, \w+, "(.*)"\);', l)
    if not m: continue
    n, t, d, doc = m.groups()
    if doc: out += ['# ' + x for x in doc.replace('\\n', '\n').replace('\\"', '"').split('\n')]
    out.append(f'{n}={d}')
blk = '\n'.join(out) + '\n'
p = 'test/pzbutter/golden/defaults.properties'
s = open(p).read(); open(p, 'w').write(s + blk)
p = 'test/pzbutter/golden/upgrade-out.properties'
s = open(p).read(); mark = '#\n# Keys this version of PZ Butter'
k = s.index(mark); open(p, 'w').write(s[:k] + blk + s[k:])
