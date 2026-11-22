#!/usr/bin/env python3
"""Add or extend a holder row in test/pzbutter/golden/uses.tsv: uses_add.py Outer.Holder key[,key...] (keys appended if the row exists)."""
import sys
p = 'test/pzbutter/golden/uses.tsv'
rows = [l.split('\t') for l in open(p).read().split('\n') if l]
name, keys = sys.argv[1], sys.argv[2]
for r in rows:
    if r[0] == name:
        have = r[1].split(',')
        r[1] = ','.join(have + [k for k in keys.split(',') if k not in have]); break
else:
    rows.append([name, keys])
    rows.sort(key=lambda r: r[0])
open(p, 'w').write('\n'.join('\t'.join(r) for r in rows) + '\n')
