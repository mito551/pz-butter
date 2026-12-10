#!/usr/bin/env python3
"""Static scan of mod Lua for behaviour that differs between Kahlua and pz-luajit (C-257 task 3).

The D numbers are pz-luajit's docs/lib-diff.md. Copied from the user's scratch scanner, with the folder as an argument,
a D1 (pairs order) detector, a tighter D3, the D12 stack readers split out, and a per-mod verdict.

Usage:
  scan_lua_risks.py FOLDER         FOLDER/lua_list.tsv (group, mod id, path per line) -> FOLDER/lua_risks.json, FOLDER/lua_mods.tsv
  scan_lua_risks.py --tree DIR OUT every .lua under DIR (mod = first folder under DIR) -> OUT/lua_risks.json, OUT/lua_mods.tsv
Verdict per mod: review (a D hit: look at it, or add the case to pz-luajit's catchers) or none. Nothing is 'blocks'
(user 2026-12-10: the goal is pz-luajit covering the quirks, not switching it off).
"""
import json
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

COMMENT_RE = re.compile(r"--\[(=*)\[.*?\]\1\]|--[^\n]*", re.DOTALL)
STRING_RE = re.compile(r"\[(=*)\[.*?\]\1\]|\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])*'", re.DOTALL)


def strip_comments(src):
    return COMMENT_RE.sub(lambda m: "\n" * m.group(0).count("\n"), src)


def strip_strings(src):
    return STRING_RE.sub(lambda m: '""' + "\n" * m.group(0).count("\n"), src)


PATTERNS_CODE = {
    "D2_neg_modulo": re.compile(r"(?:^|[=(\[,+\-*/]\s*-\s*[\w.)\]]+|\([^)]*-[^)]*\))\s*%"),
    "D8_loadstring": re.compile(r"\bloadstring\s*\("),
    "D8_bytecodeloader": re.compile(r"\b(?:bytecodeloader|string\.dump)\b"),
    # pz-luajit returns an empty frame stack (Coroutine.getCallframeStack), so these read nothing
    "D12_stack_read": re.compile(r"\b(?:getCallframeStack|getCoroutineCallframeStack|getCallFrame|getLocalVarCount|getLocalVarName|getLocalValue)\b"),
    # served by pz-luajit's trace emulation (LuaTraces); tail calls still drop frames
    "D12_callframe_top": re.compile(r"\b(?:getCurrentCoroutine|getCallframeTop|toStackTraceElement|lastCallFrame|debugstacktrace)\b"),
    "D14_float_suffix": re.compile(r"(?<![\w.])\d+(?:\.\d+)?[fF]\b"),
    "env_fenv": re.compile(r"\b(?:getfenv|setfenv)\s*\("),
    "sandbox_globals": re.compile(r"(?<![\w.:])(?:jit|ffi|debug|io)\s*\.\s*\w+\s*\("),
    "kahlua_internal_ref": re.compile(r"\b(?:KahluaTableImpl|KahluaThread|LuaCallFrame|LuaClosure|J2SEPlatform|LuaCompiler)\b"),
    "os_calls": re.compile(r"\bos\s*\.\s*(?!time\b|date\b|difftime\b|clock\b)(\w+)"),
    "coro_calls": re.compile(r"\bcoroutine\s*\.\s*\w+"),
    "metamethod_eq_len": re.compile(r"\b(?:__eq|__len|__gc|__mode)\b"),
}

PATTERNS_STR = {
    "D11_tonumber_hex": re.compile(r"\btonumber\s*\(\s*['\"]0[xX]"),
    "D4_nonascii_len": re.compile(r"#\s*['\"][^'\"]*[\x80-\xff]"),
    "D6_nonascii_string_lib": re.compile(r"\bstring\s*\.\s*(?:sub|len|find|match|gmatch|gsub|upper|lower|byte|char)\s*\([^)]*[\x80-\xff]"),
}

# what makes a mod 'review'; the rest is context (D14 and os.* are handled by pz-luajit, coroutines and metamethods behave alike)
REVIEW = {"D1_pairs_collect", "D1_pairs_concat", "D1_pairs_first", "D2_neg_modulo", "D3_len_after_nil", "D4_nonascii_len", "D6_nonascii_string_lib", "D8_loadstring",
          "D8_bytecodeloader", "D11_tonumber_hex", "D12_stack_read", "D12_callframe_top", "env_fenv", "sandbox_globals", "kahlua_internal_ref"}

OPEN_RE = re.compile(r"\b(function|if|do|repeat)\b")
CLOSE_RE = re.compile(r"\b(end|until)\b")
PAIRS_RE = re.compile(r"\bfor\s+[\w\s,]+\bin\s+(?:pairs|next)\b")
D1_KINDS = [   # first match decides: an ordered array built from hash order, a string built in hash order, the first hit of several
    ("D1_pairs_collect", re.compile(r"\btable\.insert\s*\(|\[\s*#\s*[\w.]+\s*\+\s*1\s*\]\s*=")),
    ("D1_pairs_concat", re.compile(r"\.\.")),
    ("D1_pairs_first", re.compile(r"\bbreak\b|\breturn\b")),
]
SORT_RE = re.compile(r"\btable\.sort\s*\(")
NIL_SET_RE = re.compile(r"([\w.]+)\s*\[[^\]\n]+\]\s*=\s*nil\b")


def block_end(code, start):
    """Offset of the 'end' that closes the block opened by the 'do' of the for loop at start."""
    depth = 0
    pos = re.compile(r"\bdo\b").search(code, PAIRS_RE.match(code, start).end()).start()
    for m in re.finditer(r"\b(function|if|do|repeat|end|until)\b", code[pos:]):
        depth += 1 if m.group(1) in ("function", "if", "do", "repeat") else -1
        if depth == 0:
            return pos + m.end()
    return len(code)


def d1_hits(code):
    """pairs/next loops whose body appends to an array, builds a string, or stops at the first hit (Kahlua: insertion order,
    LuaJIT: hash order), unless the result is sorted within 15 lines after the loop."""
    for m in PAIRS_RE.finditer(code):
        try:
            end = block_end(code, m.start())
        except AttributeError:   # no 'do' after the header
            continue
        body = code[m.end():end]
        kind = next((k for k, rx in D1_KINDS if rx.search(body)), None)
        if kind is None:
            continue
        after = code[end:end + 4000].split("\n")[:15]
        if any(SORT_RE.search(l) for l in after):
            continue
        yield m.start(), kind


def d3_hits(code):
    """t[k] = nil followed within 20 lines by #t on the same table: # of a table with holes differs."""
    lines = code.split("\n")
    for m in NIL_SET_RE.finditer(code):
        name = m.group(1)
        ln = code.count("\n", 0, m.start())
        window = "\n".join(lines[ln:ln + 21])
        if re.search(r"#\s*" + re.escape(name) + r"\b(?!\s*[.\[:])", window):
            yield m.start()


def rows_of(args):
    if args[0] == "--tree":
        root, out = Path(args[1]), Path(args[2])
        rows = [("tree", p.relative_to(root).parts[0], str(p)) for p in sorted(root.rglob("*.lua"))]
        return rows, out
    folder = Path(args[0])
    rows = [l.split("\t", 2) for l in (folder / "lua_list.tsv").read_text().splitlines() if l.strip()]
    return rows, folder


def main(args):
    rows, out = rows_of(args)
    findings = defaultdict(list)
    mod_counts = defaultdict(Counter)
    nonascii = 0

    def add(key, grp, mod, path, text, pos, src):
        ln = src.count("\n", 0, pos) + 1
        findings[key].append((grp, mod, path, ln, text.splitlines()[ln - 1].strip()[:140] if ln <= len(text.splitlines()) else ""))
        mod_counts[mod][key] += 1

    for grp, mod, path in rows:
        p = Path(path)
        try:
            raw = p.read_bytes()
        except OSError as e:
            print(f"skip {path}: {e}", file=sys.stderr)
            continue
        text = raw.decode("utf-8", errors="replace")
        nonascii += any(b >= 0x80 for b in raw)
        no_c = strip_comments(text)
        code = strip_strings(no_c)
        for key, rx in PATTERNS_CODE.items():
            for m in rx.finditer(code):
                add(key, grp, mod, path, text, m.start(), code)
        for key, rx in PATTERNS_STR.items():
            for m in rx.finditer(no_c):
                add(key, grp, mod, path, text, m.start(), no_c)
        for pos, kind in d1_hits(code):
            add(kind, grp, mod, path, text, pos, code)
        for pos in d3_hits(code):
            add("D3_len_after_nil", grp, mod, path, text, pos, code)

    mods = sorted({r[1] for r in rows})
    review = [m for m in mods if any(k in REVIEW for k in mod_counts[m])]
    print(f"Scanned {len(rows)} Lua files of {len(mods)} mods ({nonascii} with non-ASCII bytes); review {len(review)}, none {len(mods) - len(review)}")
    for key in sorted(set(PATTERNS_CODE) | set(PATTERNS_STR) | {k for k, _ in D1_KINDS} | {"D3_len_after_nil"}):
        by_mod = Counter({m: c[key] for m, c in mod_counts.items() if c[key]})
        print(f"  {key:26s} {len(findings[key]):6d} hits {len(by_mod):4d} mods  {', '.join(f'{m}({n})' for m, n in by_mod.most_common(5))}")

    out.mkdir(parents=True, exist_ok=True)
    (out / "lua_risks.json").write_text(json.dumps(
        {k: [{"group": g, "mod": m, "file": f, "line": ln, "text": t} for g, m, f, ln, t in v] for k, v in findings.items()}, indent=2), encoding="utf-8")
    with open(out / "lua_mods.tsv", "w", encoding="utf-8") as f:
        f.write("mod\tverdict\tcounts\n")
        for m in mods:
            c = mod_counts[m]
            f.write(f"{m}\t{'review' if m in review else 'none'}\t{' '.join(f'{k}={n}' for k, n in sorted(c.items()))}\n")


def selfcheck():
    src = "\n" + """for k, v in pairs(t) do table.insert(out, k) end
for k, v in pairs(t) do sum = sum + v end
for i, v in ipairs(t) do s = s .. v end
for k in pairs(doors) do if v then return k end end
list[i] = nil
print(#list)
other[i] = nil
""" + "\n" * 20 + """for k, v in pairs(t) do out[#out + 1] = k end
table.sort(out)
"""
    code = strip_strings(strip_comments(src))
    d1 = [(code.count("\n", 0, p) + 1, k) for p, k in d1_hits(code)]
    assert d1 == [(2, "D1_pairs_collect"), (5, "D1_pairs_first")], d1   # 3 sums, 4 is ipairs, 5 returns the first hit, the last loop is sorted after
    d3 = [code.count("\n", 0, p) + 1 for p in d3_hits(code)]
    assert d3 == [6], d3      # other[i] = nil is never measured
    assert not PATTERNS_CODE["sandbox_globals"].search("self.io.x = 1") and PATTERNS_CODE["sandbox_globals"].search("debug.traceback()")


if __name__ == "__main__":
    selfcheck()
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])
