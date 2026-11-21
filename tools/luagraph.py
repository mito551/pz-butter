#!/usr/bin/env python3
"""luagraph: which globals each mod's Lua writes and reads, and where the mods meet.

Reads Lua source only to collect names: globals written and read, events registered on, the files
`require`d, and the global functions called. It never prints source text. Kahlua's Lua is 5.1-style,
so the tokenizer knows 5.1 (no goto, no integer division, no <const>).
"""

import functools
import os
import re
import sys

KEYWORDS = {
    'and', 'break', 'do', 'else', 'elseif', 'end', 'false', 'for', 'function', 'if', 'in', 'local',
    'nil', 'not', 'or', 'repeat', 'return', 'then', 'true', 'until', 'while',
}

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
    local_function = None       # the name `local function` introduced: a local, not a global write
    brace = 0                   # open `{`: a name inside a table constructor is a key, not a statement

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
                    # `local function f` names a local; leave `function` to the loop so it pushes
                    # the body's scope and registers its parameters. Do not advance i here.
                    if j + 1 < n and toks[j + 1][0] == 'name':
                        local(toks[j + 1][1])
                        local_function = toks[j + 1][1]
                else:
                    # `local a, b`: names separated by commas; a name not after a comma starts the next statement
                    while j < n and toks[j][0] == 'name':
                        local(toks[j][1])
                        if j + 1 < n and toks[j + 1][0] == 'op' and toks[j + 1][1] == ',':
                            j += 2
                        else:
                            break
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
                # parameters of a named or anonymous function; `X:y()` gets an implicit `self`
                j = i + 1
                implicit_self = False
                while j < n and (toks[j][0] == 'name' or (toks[j][0] == 'op' and toks[j][1] in '.:')):
                    if toks[j][0] == 'op' and toks[j][1] == ':':
                        implicit_self = True
                    j += 1
                if j < n and toks[j][0] == 'op' and toks[j][1] == '(':
                    j += 1
                    if implicit_self:
                        local('self')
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
            # Only `{` suppresses: `()` and `[]` may hold a function body whose statements are real
            # (Events.OnTick.Add(function() MYGLOBAL = 1 end)); `{` always opens a table constructor.
            if value == '{':
                brace += 1
            elif value == '}':
                brace = max(0, brace - 1)
            i += 1
            continue

        if kind != 'name':
            i += 1
            continue

        # a name here
        after_dot = prev is not None and prev[0] == 'op' and prev[1] in '.:'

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
            if value == local_function:
                local_function = None
            else:
                writes.add(value)
            i += 1
            continue

        statement_start = _statement_start(toks, i, brace)
        targets = _assignment_targets(toks, i) if statement_start else None

        if targets:
            # `A, b.c, D[1] = ...`: every target's base is written unless it is a local; the names after the
            # first are visited later as reads, and the final `reads - writes` drops them again
            for t in targets:
                if not is_local(t):
                    writes.add(t)
        elif is_local(value):
            pass
        else:
            key_of_table = brace > 0 and nxt is not None and nxt[0] == 'op' and nxt[1] == '='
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


def _statement_start(toks, i, brace):
    """True when the name at i begins a statement (not a table key or an expression)."""
    if brace > 0:
        return False
    if i == 0:
        return True
    prev = toks[i - 1]
    _, _, line = toks[i]
    if prev[2] < line:
        return True
    if prev[0] == 'op' and prev[1] in (';', ')', '}'):
        # nothing follows a closed call or table constructor inside an expression, so a name here
        # starts a statement (`function f() X = 1 end`, `local t = {} X = 1`)
        return True
    return prev[0] == 'keyword' and prev[1] in ('then', 'do', 'else', 'end', 'repeat')


def _target_end(toks, j):
    """The index after one assignment target starting at the name j (`X`, `X.y`, `X[1].z`)."""
    n = len(toks)
    j += 1
    while j < n:
        if toks[j][0] == 'op' and toks[j][1] in '.:':
            j += 2
        elif toks[j][0] == 'op' and toks[j][1] == '[':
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
        else:
            return j
    return j


def _assignment_targets(toks, i):
    """The base names of `X = ...`, `X.y = ...`, `X[1] = ...` and `X, Y.z = ...` starting at i, else None."""
    n = len(toks)
    bases, j = [], i
    while j < n and toks[j][0] == 'name':
        bases.append(toks[j][1])
        j = _target_end(toks, j)
        if j < n and toks[j][0] == 'op' and toks[j][1] == ',':
            j += 1
            continue
        if j < n and toks[j][0] == 'op' and toks[j][1] == '=' and not (j + 1 < n and toks[j + 1][1] == '='):
            return bases
        return None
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


def lua_dirs(root):
    """Every media/lua folder the game would load for build 42 under a mod folder."""
    out = []
    for dirpath, dirnames, _ in os.walk(root):
        if os.path.basename(dirpath) == 'lua' and os.path.basename(os.path.dirname(dirpath)) == 'media':
            out.append(dirpath)
        dirnames.sort()
    return out


def _mod_root(folder):
    """The mod's root: the <Name> folder under its mods/ directory. A mod.info may sit in a version
    subfolder (AMGeneralTankerFunctionality/42.20/mod.info) while its Lua lives in common/media/lua."""
    path = folder
    while True:
        parent = os.path.dirname(path)
        if not parent or parent == path:
            return folder
        if os.path.basename(parent) == 'mods':
            return path
        path = parent


def workshop_id(folder):
    """The numeric Workshop item id a mod folder sits under, or None for a local mod."""
    parts = [x for x in os.path.realpath(folder).replace('\\', '/').split('/') if x]
    for part in reversed(parts):
        if part.isdigit() and len(part) >= 9:
            return part
    return None


@functools.lru_cache(maxsize=None)
def _info_index(base):
    """{mod.info id: mod root} for every mod.info up to five folders under base; the first one found wins. One walk per base."""
    index = {}
    for root, dirnames, files in os.walk(base):
        depth = root[len(base):].count(os.sep)
        if depth > 5:
            dirnames[:] = []
            continue
        dirnames.sort()
        if 'mod.info' in files:
            ident = _info_id(os.path.join(root, 'mod.info'))
            if ident is not None:
                index.setdefault(ident, _mod_root(root))
    return index


def resolve_mod(ident, workshop, local):
    """The folder a mod id lives in, or None. A Workshop item is <workshop>/<numeric id>/mods/<Name>/; a local mod is <local>/<Name>/."""
    for base in (workshop, local):
        if not base or not os.path.isdir(base):
            continue
        cand = os.path.join(base, ident)
        if os.path.isdir(cand):
            return cand
        found = _info_index(base).get(ident)
        if found:
            return found
    return None


def _info_id(path):
    try:
        with open(path, encoding='utf-8', errors='replace') as f:
            for line in f:
                if line.strip().lower().startswith('id='):
                    return line.split('=', 1)[1].strip()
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
    folders, missing = {}, []
    for ident in ids:
        folder = resolve_mod(ident, a.workshop, a.local)
        if folder:
            folders[ident] = folder
        else:
            missing.append(ident)
    # The clean room is per Workshop item: default.txt lists mod names, CREDITS.md lists numeric ids,
    # so the comparison must go through the folder a name resolves to.
    credited = {i: workshop_id(f) in credits for i, f in folders.items()} if credits else {}
    skipped = sum(1 for v in credited.values() if v)
    wanted = [i for i in folders if not credited.get(i)]

    vanilla_dirs = lua_dirs(a.vanilla)
    if not vanilla_dirs:
        raise SystemExit('luagraph: no media/lua under --vanilla %s; the vanilla separation would be empty' % a.vanilla)
    vanilla_files, vanilla_unparsed = scan_files(vanilla_dirs)
    vanilla_writes = set()
    for _, f in vanilla_files:
        vanilla_writes |= f['writes']

    mod_writes, mod_reads, mod_events, mod_files, mod_paths, mod_requires = {}, {}, {}, {}, {}, {}
    paths_to_mod = {}
    unparsed = vanilla_unparsed
    for ident in wanted:
        folder = folders[ident]
        files, bad = scan_files(lua_dirs(folder))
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
    for (x, y), w in weights.items():
        if w >= a.min_weight:
            uf.union(x, y)
    cross = sum(1 for (x, y) in weights if uf.find(x) != uf.find(y))

    groups = {}
    for m in mods:
        groups.setdefault(uf.find(m), []).append(m)
    costs = read_costs(a.costs)
    cost_key = {}
    for m in mods:
        for p in mod_paths[m]:
            cost_key.setdefault(_path_key(p), []).append(p)
    clusters = []
    for root, members in sorted(groups.items(), key=lambda kv: (-len(kv[1]), kv[1])):
        members = sorted(members)
        ms = 0.0
        seen_cost = set()
        for m in members:
            for p in mod_paths[m]:
                if p in seen_cost:
                    continue
                seen_cost.add(p)
                v = costs.get(_path_key(p))
                # two mods may ship the same relative path, and one lua.out line matches both;
                # charge it once per path key, not once per mod
                if v and cost_key[_path_key(p)][0] == p:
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
    biggest = max(clusters, key=lambda c: c['files']) if clusters else None
    largest = biggest['files'] / total_files if total_files else 0.0
    if clusters and largest > 0.5:
        verdict = 'drop'
    elif a.costs and not costs:
        verdict = 'needs costs'          # the hand-off file was there but no line parsed; not a result
    elif a.costs and not any(c['ms_per_s'] >= 60.0 for c in clusters):
        verdict = 'drop'
    elif not a.costs:
        verdict = 'needs costs'
    else:
        verdict = 'prototype candidate'

    result = {
        'mods': len(mods),
        'missing': sorted(missing),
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
    out = ['mods: %d scanned, %d skipped (credited), %d missing, %d files unparsed'
           % (r['mods'], r['skipped'], len(r.get('missing', [])), r['unparsed'])]
    largest = max((len(c['mods']) for c in r['clusters']), default=0)
    files = max((c['files'] for c in r['clusters']), default=0)
    total = sum(c['files'] for c in r['clusters'])
    out.append('clusters: %d; largest %d mods; largest cluster %d of %d files; %d cross-cluster edges at min-weight %d'
               % (len(r['clusters']), largest, files, total, r['cross_edges'], min_weight))
    vr = r.get('vanilla_reads') or {}
    if vr:
        out.append('vanilla reads: %d of %d mods read a name only vanilla writes'
                   % (sum(1 for n in vr.values() if n), len(vr)))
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
