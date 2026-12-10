#!/usr/bin/env python3
"""Details of a scan_lua_risks.py result: inspect_lua_risks.py FOLDER (reads FOLDER/lua_risks.json)."""
import json
import re
import sys
from pathlib import Path

d = json.loads((Path(sys.argv[1]) / "lua_risks.json").read_text())


def show(title, key, keep=lambda x: True):
    print(f"=== {title} ===")
    for x in d.get(key, []):
        if keep(x):
            print(f"  [{x['group']}:{x['mod']}] {Path(x['file']).name}:{x['line']} -> {x['text']}")
    print()


show("D12 STACK READERS (pz-luajit returns an empty frame stack)", "D12_stack_read")
show("D12 TOP / CURRENT COROUTINE (served by LuaTraces)", "D12_callframe_top")
show("NON-__mode METAMETHODS", "metamethod_eq_len", lambda x: "__mode" not in x["text"])
show("SANDBOX GLOBALS (debug./jit./ffi./io. calls)", "sandbox_globals")
# a 1-based (i - 1) % N cannot go negative
show("D2 NEGATIVE MODULO CANDIDATES (without plain (i - 1) % N)", "D2_neg_modulo",
     lambda x: not (re.search(r"\(\s*\w+\s*-\s*1\s*\)\s*%", x["text"]) and "+" not in x["text"] and "delta" not in x["text"].lower()))
show("D3 # RIGHT AFTER t[k] = nil", "D3_len_after_nil")
