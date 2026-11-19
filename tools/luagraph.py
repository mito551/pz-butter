#!/usr/bin/env python3
"""luagraph: which globals each mod's Lua writes and reads, and where the mods meet.

Reads Lua source only to collect names: globals written and read, events registered on, the files
`require`d, and the global functions called. It never prints source text. Kahlua's Lua is 5.1-style,
so the tokenizer knows 5.1 (no goto, no integer division, no <const>).
"""

import os
import re
import sys

KEYWORDS = {
    'and', 'break', 'do', 'else', 'elseif', 'end', 'false', 'for', 'function', 'if', 'in', 'local',
    'nil', 'not', 'or', 'repeat', 'return', 'then', 'true', 'until', 'while',
}

NAME_START = re.compile(r'[A-Za-z_]')
NAME = re.compile(r'[A-Za-z_][A-Za-z0-9_]*')
NUMBER = re.compile(r'0[xX][0-9a-fA-F]+|[0-9]+\.?[0-9]*([eE][-+]?[0-9]+)?|\.[0-9]+([eE][-+]?[0-9]+)?')


class Unparsed(Exception):
    """A file the tokenizer cannot read: a bad encoding, an unterminated string or long bracket."""


def _long_bracket_open(text, i):
    """Level of a long bracket opening at i (`[[`, `[=[`, ...), or -1."""
    if i >= len(text) or text[i] != '[':
        return -1
    j = i + 1
    level = 0
    while j < len(text) and text[j] == '=':
        level += 1
        j += 1
    return level if j < len(text) and text[j] == '[' else -1


def tokens(text):
    """[(kind, value, line)] with kinds name, keyword, string, number, op. Raises Unparsed."""
    out = []
    i, line, n = 0, 1, len(text)
    while i < n:
        c = text[i]
        if c == '\n':
            line += 1
            i += 1
            continue
        if c in ' \t\r\f\v':
            i += 1
            continue
        if c == '-' and i + 1 < n and text[i + 1] == '-':
            level = _long_bracket_open(text, i + 2)
            if level >= 0:
                close = ']' + '=' * level + ']'
                end = text.find(close, i + 2 + level + 2)
                if end < 0:
                    raise Unparsed('unterminated long comment at line %d' % line)
                line += text.count('\n', i, end)
                i = end + len(close)
            else:
                end = text.find('\n', i)
                i = n if end < 0 else end
            continue
        if c in '"\'':
            j = i + 1
            while j < n:
                if text[j] == '\\':
                    j += 2
                    continue
                if text[j] == c:
                    break
                if text[j] == '\n':
                    raise Unparsed('unterminated string at line %d' % line)
                j += 1
            if j >= n:
                raise Unparsed('unterminated string at line %d' % line)
            out.append(('string', text[i + 1:j], line))
            i = j + 1
            continue
        if c == '[':
            level = _long_bracket_open(text, i)
            if level >= 0:
                close = ']' + '=' * level + ']'
                start = i + level + 2
                end = text.find(close, start)
                if end < 0:
                    raise Unparsed('unterminated long string at line %d' % line)
                value = text[start:end]
                line += text.count('\n', i, end)
                i = end + len(close)
                out.append(('string', value, line))
                continue
        m = NAME.match(text, i)
        if m:
            v = m.group(0)
            out.append(('keyword' if v in KEYWORDS else 'name', v, line))
            i = m.end()
            continue
        m = NUMBER.match(text, i)
        if m and m.group(0) not in ('', '.'):
            out.append(('number', m.group(0), line))
            i = m.end()
            continue
        out.append(('op', c, line))
        i += 1
    return out


def facts(text):
    """writes, reads, events, requires, calls of one file. Raises Unparsed."""
    toks = tokens(text)
    writes, reads, events, requires, calls = set(), set(), set(), [], set()
    scopes = [set()]
    pending_header = False      # a for/while header is open, so its `do` does not push a block
    depth = 0                   # () and [] nesting: a name inside is not a statement start

    def is_local(name):
        return any(name in s for s in scopes)

    def local(name):
        scopes[-1].add(name)

    i, n = 0, len(toks)
    while i < n:
        kind, value, line = toks[i]
        prev = toks[i - 1] if i else None
        nxt = toks[i + 1] if i + 1 < n else None

        if kind == 'keyword':
            if value in ('for', 'while'):
                scopes.append(set())
                pending_header = True
            elif value == 'do':
                if pending_header:
                    pending_header = False
                else:
                    scopes.append(set())
            elif value in ('function', 'if', 'repeat'):
                scopes.append(set())
            elif value == 'end':
                if len(scopes) > 1:
                    scopes.pop()
            elif value == 'until':
                if len(scopes) > 1:
                    scopes.pop()
            elif value == 'local':
                j = i + 1
                if j < n and toks[j][0] == 'keyword' and toks[j][1] == 'function':
                    if j + 1 < n and toks[j + 1][0] == 'name':
                        local(toks[j + 1][1])
                    i += 1
                else:
                    while j < n:
                        k, v, _ = toks[j]
                        if k == 'name':
                            local(v)
                        elif not (k == 'op' and v == ','):
                            break
                        j += 1
            elif value == 'for':
                pass
            if value == 'for':
                # for i = 1, n / for k, v in pairs(t)
                j = i + 1
                while j < n and toks[j][0] == 'name':
                    local(toks[j][1])
                    if j + 1 < n and toks[j + 1][0] == 'op' and toks[j + 1][1] == ',':
                        j += 2
                    else:
                        break
            if value == 'function':
                # parameters of a named or anonymous function
                j = i + 1
                while j < n and (toks[j][0] == 'name' or (toks[j][0] == 'op' and toks[j][1] in '.:')):
                    j += 1
                if j < n and toks[j][0] == 'op' and toks[j][1] == '(':
                    j += 1
                    while j < n and toks[j][0] == 'name':
                        local(toks[j][1])
                        j += 1
                        if j < n and toks[j][0] == 'op' and toks[j][1] == ',':
                            j += 1
                        else:
                            break
            i += 1
            continue

        if kind == 'op':
            if value in '([':
                depth += 1
            elif value in ')]':
                depth = max(0, depth - 1)
            i += 1
            continue

        if kind != 'name':
            i += 1
            continue

        # a name here
        after_dot = prev is not None and prev[0] == 'op' and prev[1] in '.:'
        field_of_new = nxt is not None and nxt[0] == 'op' and nxt[1] in '.:' and not after_dot

        if value == 'require' and not is_local('require'):
            j = i + 1
            if j < n and toks[j][0] == 'op' and toks[j][1] == '(':
                j += 1
            if j < n and toks[j][0] == 'string':
                requires.append(toks[j][1])
            i += 1
            continue

        # Events.<Name>.Add/Remove, only when Events is vanilla's, not a local
        if value == 'Events' and not is_local('Events') and nxt is not None and nxt[0] == 'op' and nxt[1] == '.':
            if (i + 4 < n and toks[i + 2][0] == 'name' and toks[i + 3][0] == 'op' and toks[i + 3][1] == '.'
                    and toks[i + 4][0] == 'name' and toks[i + 4][1] in ('Add', 'Remove')):
                events.add(toks[i + 2][1])

        if after_dot:
            i += 1
            continue

        defined_by_function = prev is not None and prev[0] == 'keyword' and prev[1] == 'function'

        if defined_by_function:
            writes.add(value)
            i += 1
            continue

        statement_start = _statement_start(toks, i, depth)
        assignment = _assignment_base(toks, i)

        if assignment is not None and statement_start and not is_local(assignment):
            writes.add(assignment)
        elif is_local(value):
            pass
        else:
            key_of_table = depth > 0 and nxt is not None and nxt[0] == 'op' and nxt[1] == '='
            if not key_of_table:
                reads.add(value)
                if nxt is not None and nxt[0] == 'op' and nxt[1] == '(':
                    calls.add(value)
        i += 1

    return {
        'writes': writes,
        'reads': reads - writes,
        'events': events,
        'requires': requires,
        'calls': calls - writes,
    }


def _statement_start(toks, i, depth):
    """True when the name at i begins a statement (not a table key or an expression)."""
    if i == 0:
        return True
    prev = toks[i - 1]
    _, _, line = toks[i]
    if prev[2] < line and depth == 0:
        return True
    if prev[0] == 'op' and prev[1] == ';':
        return True
    return prev[0] == 'keyword' and prev[1] in ('then', 'do', 'else', 'end', 'repeat')


def _assignment_base(toks, i):
    """The global name a write at i assigns to (X in `X = ...`, `X.y = ...`, `X[1] = ...`), else None."""
    j = i + 1
    n = len(toks)
    while j < n and toks[j][0] == 'op' and toks[j][1] in '.:':
        j += 2
    while j < n and toks[j][0] == 'op' and toks[j][1] == '[':
        level = 0
        while j < n:
            if toks[j][0] == 'op' and toks[j][1] == '[':
                level += 1
            elif toks[j][0] == 'op' and toks[j][1] == ']':
                level -= 1
                if level == 0:
                    j += 1
                    break
            j += 1
        while j < n and toks[j][0] == 'op' and toks[j][1] in '.:':
            j += 2
    if j < n and toks[j][0] == 'op' and toks[j][1] == '=':
        return toks[i][1]
    return None


# ---- the graph ----


class UnionFind:
    def __init__(self):
        self.parent = {}

    def find(self, a):
        self.parent.setdefault(a, a)
        while self.parent[a] != a:
            self.parent[a] = self.parent[self.parent[a]]
            a = self.parent[a]
        return a

    def union(self, a, b):
        ra, rb = self.find(a), self.find(b)
        if ra != rb:
            self.parent[rb] = ra


def lua_dirs(root, ident):
    """Every media/lua folder the game would load for build 42 under a mod folder."""
    out = []
    for dirpath, dirnames, _ in os.walk(root):
        if os.path.basename(dirpath) == 'lua' and os.path.basename(os.path.dirname(dirpath)) == 'media':
            out.append(dirpath)
        dirnames.sort()
    return out


def resolve_mod(ident, workshop, local):
    """The folder a mod id lives in, or None."""
    for base in (workshop, local):
        if not base or not os.path.isdir(base):
            continue
        cand = os.path.join(base, ident)
        if os.path.isdir(cand):
            return cand
        # a Workshop item's folder is the id itself; a local mod is the folder whose mod.info has the id
        try:
            entries = sorted(os.listdir(base))
        except OSError:
            continue
        for e in entries:
            full = os.path.join(base, e)
            if not os.path.isdir(full):
                continue
            for sub in ('', '42', 'common'):
                info = os.path.join(full, sub, 'mod.info') if sub else os.path.join(full, 'mod.info')
                if os.path.isfile(info):
                    try:
                        with open(info, encoding='utf-8', errors='replace') as f:
                            for line in f:
                                if line.strip().lower().startswith('id=') and line.split('=', 1)[1].strip() == ident:
                                    return full
                    except OSError:
                        pass
    return None


def active_ids(path):
    """The mod ids of a default.txt-style list file."""
    ids = []
    try:
        with open(path, encoding='utf-8', errors='replace') as f:
            for line in f:
                m = re.match(r'\s*mod\s*=\s*([^,]+)', line)
                if m:
                    ids.append(m.group(1).strip())
    except OSError:
        pass
    return ids


CREDIT_ID = re.compile(r'\b\d{9,11}\b')


def credited_ids(path):
    if not path or not os.path.isfile(path):
        return set()
    with open(path, encoding='utf-8', errors='replace') as f:
        return set(CREDIT_ID.findall(f.read()))


def scan_files(dirs):
    """(path, facts) for every .lua under the given folders; unparsed files are skipped and counted."""
    seen, out, unparsed = set(), [], 0
    for d in dirs:
        for dirpath, dirnames, files in os.walk(d):
            dirnames.sort()
            for name in sorted(files):
                if not name.endswith('.lua'):
                    continue
                full = os.path.join(dirpath, name)
                real = os.path.realpath(full)
                if real in seen:
                    continue
                seen.add(real)
                try:
                    with open(full, encoding='utf-8') as f:
                        text = f.read()
                except (OSError, UnicodeDecodeError):
                    unparsed += 1
                    continue
                try:
                    out.append((full, facts(text)))
                except Unparsed:
                    unparsed += 1
                    continue
    return out, unparsed


def _path_key(path):
    """The part of a path after `media/lua/`, else its last two components: how a lua.out line is matched to a file."""
    p = path.replace('\\', '/')
    marker = 'media/lua/'
    if marker in p:
        return p.split(marker, 1)[1]
    parts = [x for x in p.split('/') if x]
    return '/'.join(parts[-2:]) if len(parts) >= 2 else p


COST_LINE = re.compile(r'lua:\s+([0-9.]+) ms/s\s+\S+\s+\d+ calls\s+(.+?):\d+\s*$')


def read_costs(path):
    """{file path: ms per second} from a lua.out written by luaTiming."""
    costs = {}
    if not path or not os.path.isfile(path):
        return costs
    try:
        with open(path, encoding='utf-8', errors='replace') as f:
            for line in f:
                m = COST_LINE.search(line)
                if m:
                    key = _path_key(m.group(2).strip())
                    costs[key] = costs.get(key, 0.0) + float(m.group(1))
    except OSError:
        pass
    return costs


def run(argv):
    import argparse
    ap = argparse.ArgumentParser(prog='luagraph')
    ap.add_argument('--mods', required=True)
    ap.add_argument('--workshop', default='')
    ap.add_argument('--local', default='')
    ap.add_argument('--vanilla', required=True)
    ap.add_argument('--credits', default='')
    ap.add_argument('--costs', default='')
    ap.add_argument('--json', dest='json_out', default='')
    ap.add_argument('--min-weight', type=int, default=1)
    ap.add_argument('--include-credited', action='store_true')
    a = ap.parse_args(argv)

    credits = set() if a.include_credited else credited_ids(a.credits)
    ids = active_ids(a.mods)
    skipped = len([i for i in ids if i in credits])
    wanted = [i for i in ids if i not in credits]

    vanilla_dirs = lua_dirs(a.vanilla, 'vanilla') or [a.vanilla]
    vanilla_files, vanilla_unparsed = scan_files(vanilla_dirs)
    vanilla_writes = set()
    for _, f in vanilla_files:
        vanilla_writes |= f['writes']

    mod_writes, mod_reads, mod_events, mod_files, mod_paths, mod_requires = {}, {}, {}, {}, {}, {}
    paths_to_mod = {}
    unparsed = vanilla_unparsed
    for ident in wanted:
        folder = resolve_mod(ident, a.workshop, a.local)
        if not folder:
            continue
        files, bad = scan_files(lua_dirs(folder, ident))
        unparsed += bad
        w, r, e, req = set(), set(), set(), []
        for path, f in files:
            w |= f['writes']
            r |= f['reads']
            e |= f['events']
            req.extend(f['requires'])
            paths_to_mod[os.path.realpath(path)] = ident
        mod_writes[ident] = w
        mod_reads[ident] = r
        mod_events[ident] = e
        mod_files[ident] = len(files)
        mod_paths[ident] = sorted(os.path.realpath(p) for p, _ in files)
        mod_requires[ident] = req

    mods = sorted(mod_writes)
    owner = {}
    for m, w in mod_writes.items():
        for g in w - vanilla_writes:
            owner.setdefault(g, []).append(m)

    weights, shared = {}, {}
    for g, ms in owner.items():
        if len(ms) > 1:
            shared[g] = sorted(ms)
            for i, x in enumerate(ms):
                for y in ms[i + 1:]:
                    weights[(x, y)] = weights.get((x, y), 0) + 5
    for m in mods:
        for g in mod_reads.get(m, set()):
            for o in owner.get(g, ()):
                if o != m:
                    k = tuple(sorted((m, o)))
                    weights[k] = weights.get(k, 0) + 1

    req_edges = 0
    for m in mods:
        for raw in mod_requires.get(m, []):
            norm = raw.replace('\\', '/').lstrip('/')
            hits = set()
            for path, owner_mod in paths_to_mod.items():
                if owner_mod == m:
                    continue
                p = path.replace('\\', '/')
                if p.endswith('/' + norm + '.lua') or p.endswith('/' + norm):
                    hits.add(owner_mod)
            for o in hits:
                k = tuple(sorted((m, o)))
                weights[k] = weights.get(k, 0) + 1
                req_edges += 1

    vanilla_reads = {}
    for m in mods:
        vanilla_reads[m] = len(mod_reads.get(m, set()) & vanilla_writes)

    uf = UnionFind()
    for m in mods:
        uf.find(m)
    cross = 0
    for (x, y), w in weights.items():
        if w >= a.min_weight:
            uf.union(x, y)
    for (x, y), w in weights.items():
        if w < a.min_weight:
            cross += 1

    groups = {}
    for m in mods:
        groups.setdefault(uf.find(m), []).append(m)
    costs = read_costs(a.costs)
    clusters = []
    for root, members in sorted(groups.items(), key=lambda kv: (-len(kv[1]), kv[1])):
        members = sorted(members)
        ms = 0.0
        for m in members:
            for p in mod_paths[m]:
                v = costs.get(_path_key(p))
                if v:
                    ms += v
        events = {}
        for m in members:
            for e in mod_events[m]:
                events[e] = events.get(e, 0) + 1
        clusters.append({
            'mods': members,
            'files': sum(mod_files[m] for m in members),
            'events': dict(sorted(events.items())),
            'ms_per_s': ms,
        })

    total_files = sum(mod_files.values())
    largest = clusters[0]['files'] / total_files if total_files else 0.0
    if clusters and largest > 0.5:
        verdict = 'drop'
    elif a.costs and not any(c['ms_per_s'] >= 60.0 for c in clusters):
        verdict = 'drop'
    elif not a.costs:
        verdict = 'needs costs'
    else:
        verdict = 'prototype candidate'

    result = {
        'mods': len(mods),
        'skipped': skipped,
        'unparsed': unparsed,
        'clusters': clusters,
        'cross_edges': cross,
        'min_weight': a.min_weight,
        'shared_writes': dict(sorted(shared.items())),
        'vanilla_reads': vanilla_reads,
        'require_edges': req_edges,
        'verdict': verdict,
        'mod_writes': {m: sorted(mod_writes[m]) for m in mods},
    }
    text = report(result, a.min_weight)
    if a.json_out:
        import json
        with open(a.json_out, 'w') as f:
            json.dump(result, f, indent=2)
    return result, text


def report(r, min_weight):
    out = ['mods: %d scanned, %d skipped (credited), %d files unparsed'
           % (r['mods'], r['skipped'], r['unparsed'])]
    largest = max((len(c['mods']) for c in r['clusters']), default=0)
    out.append('clusters: %d; largest %d mods; %d cross-cluster edges at min-weight %d'
               % (len(r['clusters']), largest, r['cross_edges'], min_weight))
    for c in r['clusters']:
        ev = ', '.join('%s %d' % kv for kv in c['events'].items()) or 'none'
        cost = '  %.1f ms/s' % c['ms_per_s'] if c['ms_per_s'] else ''
        out.append('  cluster [%s]: %d files, events: %s%s'
                   % (', '.join(c['mods']), c['files'], ev, cost))
    for g, ms in r['shared_writes'].items():
        out.append('shared writes: %s by %s' % (g, ', '.join(ms)))
    out.append('verdict: %s' % r['verdict'])
    return '\n'.join(out)


def main(argv):
    try:
        result, text = run(argv)
    except SystemExit:
        raise
    except Exception as e:
        print('luagraph: %s' % e, file=sys.stderr)
        return 2
    print(text)
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
