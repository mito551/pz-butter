#!/usr/bin/env bash
# Run every Lua test with luajit, eight at a time (each file is its own process; a test's output is printed in one piece).
# Called by build.sh. A test is skipped by renaming it to *.lua.shelved (its mod is shelved or dropped).
set -u
HERE="$(cd "$(dirname "$0")/.." && pwd)"
command -v luajit >/dev/null 2>&1 || { echo "test_lua.sh: luajit is not on PATH" >&2; exit 1; }
one() {
    local out rc=0
    out=$(luajit "$1" 2>&1) || rc=$?
    # CI has no Steam library: a test that needs an installed Workshop mod is skipped there, never where one exists
    if (( rc )) && [[ ! -d "${PZ_WORKSHOP:-$HOME/.steam/steam/steamapps/workshop/content/108600}" ]] \
        && grep -q 'workshop/content/108600/.*No such file' <<<"$out"; then
        out="skipped (no Steam Workshop folder): ${1##*/}" rc=0
    fi
    echo "[lua] ${1##*/}"
    [[ -z "$out" ]] || echo "$out"
    return $rc
}
export -f one
ls "$HERE"/test/lua/*_test.lua 2>/dev/null | xargs -P8 -I{} bash -c 'one {}' || exit 1
# The Companion Dogs add-on against the installed mod: its generated files, the patches for the author, the skipped steps
CD="$HERE/mod/PZButter_CompanionDogs/tools/test"
[[ -d "${PZ_WORKSHOP:-$HOME/.steam/steam/steamapps/workshop/content/108600}/3740052292" ]] || { echo "[lua] skipped (mod not installed): Companion Dogs scripts"; exit 0; }
for s in run_cd run_near run_memo; do
    out=$(bash "$CD/$s.sh" 2>&1) || { echo "[lua] $s"; echo "$out"; exit 1; }
    echo "[lua] $s ok"
done
