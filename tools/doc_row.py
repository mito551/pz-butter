#!/usr/bin/env python3
"""Append a settings row to SETTINGS.md's 'PZO-inspired keys' section (made before '### Dev keys' on first use).
Usage: doc_row.py <key> <text> [--dev]   (--dev: row goes at the end of the Dev keys section instead)"""
import sys
key, text = sys.argv[1], sys.argv[2]
p = 'SETTINGS.md'
s = open(p).read()
row = f'| `{key}` | {text} |\n'
if f'| `{key}` |' in s: sys.exit(0)
if '--dev' in sys.argv:
    open(p, 'w').write(s.rstrip('\n') + '\n' + row); sys.exit(0)
head = '### PZO-inspired keys (Plan 31)'
if head not in s:
    tbl = '| Key | What it does |\n|---|---|\n'
    s = s.replace('### Dev keys', head + '\n\nOff by default until a frame-log test sets a default.\n\n' + tbl + '\n### Dev keys', 1)
i = s.index('\n### Dev keys')
# insert at the end of the section's table (before the blank line preceding '### Dev keys')
s = s[:i].rstrip('\n') + '\n' + row + s[i:]
open(p, 'w').write(s)
