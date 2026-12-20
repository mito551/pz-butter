#!/usr/bin/env python3
"""C-346: make the lean (user) source tree from src/ by removing the developer/harness code.

usage: devsplit.py <src dir> <out dir> [keys.tsv]      (build.sh calls it unless --dev)

What is removed, all driven by tools/dev-manifest.txt:
  class <path>      a source file (relative to src/pzbutter), deleted
  keep <name>       a Kind.DEV key that stays in the lean tree on purpose (scene driver, training, harness); no effect on the strip
  key <name>        a settings key: its header-table row and its r.key(...) registration are deleted, and its quoted name
                    is dropped from every list ("a", "b") that mentions it (@Uses, holder tables, coordinator rows)
Production lines that call dev code end in the marker  // @dev  and are deleted too; a run of lines between a line holding
  // @dev-begin  and one holding  // @dev-end  (both included) goes as well (whole advice methods).
With keys.tsv (Dump keys) every `key`/`keep` must be a real key and every Kind.DEV key must be one or the other.
After the strip the tree must not name a removed class or key; otherwise the script exits 1 and lists the leftovers,
so a new dev key or class cannot leak into the user jar.
"""
import os, re, shutil, sys

def manifest(path):
    classes, keys, keeps = [], [], []
    for raw in open(path):
        line = raw.split('#', 1)[0].strip()
        if not line: continue
        kind, name = line.split(None, 1)
        {'class': classes, 'key': keys, 'keep': keeps}[kind].append(name.strip())
    return classes, keys, keeps

def check_keys(tsv, keys, keeps):
    """Every manifest key exists in Keys, and no Kind.DEV key is left unaccounted for. Returns the error lines."""
    rows = [l.rstrip('\n').split('\t') for l in open(tsv)]
    known = {r[0] for r in rows}
    bad = [f"manifest names a key that does not exist: {k}" for k in keys + keeps if k not in known]
    bad += [f"{k} is in both key and keep" for k in set(keys) & set(keeps)]
    bad += [f"Kind.DEV key not in the manifest (add `key` to strip it or `keep` to retain it): {r[0]}" for r in rows if r[6] == 'DEV' and r[0] not in keys and r[0] not in keeps]
    return bad

def main(src, out, man, tsv=None):
    classes, keys, keeps = manifest(man)
    if tsv:
        bad = check_keys(tsv, keys, keeps)
        if bad: sys.exit("devsplit: dev manifest:\n  " + "\n  ".join(bad))
    if os.path.exists(out): shutil.rmtree(out)
    shutil.copytree(src, out)
    base = os.path.join(out, 'pzbutter')
    for c in classes:
        p = os.path.join(base, c)
        if not os.path.isfile(p): sys.exit(f"devsplit: manifest names a missing class {c}")
        os.remove(p)
    keyset = set(keys)
    alt = '|'.join(re.escape(k) for k in sorted(keys, key=len, reverse=True))
    row = re.compile(r'^(%s)[ \t]' % alt)                      # Keys.java header-table row
    reg = re.compile(r'^\s*r\.key\("(%s)"' % alt)              # Keys.java registration
    flag = re.compile(r'Settings\.(?:flag|enabled|forced)\("(?:%s)"\)' % alt)   # a removed switch reads as off
    raw = re.compile(r'Settings\.raw\("(?:%s)"\)' % alt)
    tok = re.compile(r'"(?:%s)"\s*,\s*' % alt)
    cls = re.compile(r'\b(?:%s)\.class,\s*' % '|'.join(re.escape(os.path.splitext(os.path.basename(c))[0]) for c in classes if c.endswith('Patches.java')) ) if any(c.endswith('Patches.java') for c in classes) else None                 # "key", inside a list
    tail = re.compile(r',\s*"(?:%s)"(?=\s*[})\]])' % alt)      # , "key" at the end of a list
    lone = re.compile(r'List\.of\(\s*"(?:%s)"\s*\)' % alt)
    only = re.compile(r'\{\s*"(?:%s)"\s*\}' % alt)             # {"key"} alone
    for root, _, files in os.walk(base):
        for f in files:
            if not f.endswith('.java'): continue
            p = os.path.join(root, f)
            kept = []
            skip = False
            for line in open(p).read().split('\n'):
                if '// @dev-begin' in line: skip = True
                if skip:
                    if '// @dev-end' in line: skip = False
                    continue
                if line.rstrip().endswith('// @dev'): continue
                if f == 'Keys.java' and (row.match(line) or reg.match(line)): continue
                line = re.sub(r'/\*@dev\*/.*?/\*@end\*/ ?', '', line)
                line = only.sub('{}', line)
                line = lone.sub('List.of()', line)
                line = flag.sub('false', line)
                line = raw.sub('((String) null)', line)
                line = tok.sub('', line)
                if cls: line = cls.sub('', line)
                line = tail.sub('', line)
                kept.append(line)
            open(p, 'w').write('\n'.join(kept))
    stubs = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'dev-stubs')
    for root, _, files in os.walk(stubs):   # no-op stand-ins for removed classes that production still calls
        for f in files:
            dst = os.path.join(out, os.path.relpath(os.path.join(root, f), stubs))
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copy(os.path.join(root, f), dst)
    # leftovers: a removed class or key still named anywhere
    stubbed = {os.path.splitext(f)[0] for _, _, fs in os.walk(stubs) for f in fs}
    names = [n for n in (os.path.splitext(os.path.basename(c))[0] for c in classes) if n not in stubbed]
    bad = []
    pats = [(re.compile(r'\b%s\b' % re.escape(n)), n) for n in names] + [(re.compile(r'"%s"' % re.escape(k)), k) for k in keys]
    for root, _, files in os.walk(base):
        for f in files:
            if not f.endswith('.java'): continue
            p = os.path.join(root, f)
            in_meta = False
            for i, line in enumerate(open(p).read().split('\n'), 1):
                if f == 'Keys.java':
                    if 'String META = """' in line: in_meta = True
                    elif in_meta and '""";' in line: in_meta = False
                code = re.sub(r'#.*$' if in_meta else r'//.*$', '', line)   # a META row's `# comment` may quote a removed key
                if code.strip().startswith(('*', '/*')): continue
                line = re.sub(r'new Guard\("[A-Za-z]+"', 'new Guard(', code)   # a guard named for a removed key just reads off
                for pat, n in pats:
                    if pat.search(line): bad.append(f"{os.path.relpath(p, out)}:{i}: {n}")
    if bad:
        print("devsplit: dev names still referenced in the lean tree:\n  " + "\n  ".join(bad[:200]))
        if len(bad) > 200: print(f"  ... {len(bad) - 200} more")
        sys.exit(1)
    print(f"devsplit: lean tree in {out}: {len(classes)} classes, {len(keys)} keys removed")

if __name__ == '__main__':
    if len(sys.argv) not in (3, 4): sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2], os.path.join(os.path.dirname(os.path.abspath(__file__)), 'dev-manifest.txt'), sys.argv[3] if len(sys.argv) == 4 else None)
