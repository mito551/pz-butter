#!/usr/bin/env python3
"""luagraph: which globals each mod's Lua writes and reads, and where the mods meet.

Reads Lua source only to collect names: globals written and read, events registered on, the files
`require`d, and the global functions called. It never prints source text. Kahlua's Lua is 5.1-style,
so the tokenizer knows 5.1 (no goto, no integer division, no <const>).
"""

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


def main(argv):
    print('luagraph: see the plan; the report arrives with the graph', file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
