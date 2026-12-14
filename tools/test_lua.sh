#!/usr/bin/env bash
# Run every Lua test with luajit, eight at a time (each file is its own process; a test's output is printed in one piece).
# Called by build.sh. A test is skipped by renaming it to *.lua.shelved (its mod is shelved or dropped).
set -u
HERE="$(cd "$(dirname "$0")/.." && pwd)"
command -v luajit >/dev/null 2>&1 || { echo "test_lua.sh: luajit is not on PATH" >&2; exit 1; }
one() {
    local out rc=0
    out=$(luajit "$1" 2>&1) || rc=$?
    echo "[lua] ${1##*/}"
    [[ -z "$out" ]] || echo "$out"
    return $rc
}
export -f one
ls "$HERE"/test/lua/*_test.lua 2>/dev/null | xargs -P8 -I{} bash -c 'one {}'
