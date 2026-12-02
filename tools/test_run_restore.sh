#!/usr/bin/env bash
# A run killed without its trap leaves a pointer; the next start puts the user's files back.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
die() { echo "die: $*" >&2; exit 1; }
. "$HERE/runlib.sh"
fail=0
check() { [[ "$2" == "$3" ]] || { echo "FAIL $1: got '$2', want '$3'"; fail=1; }; }
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
Z="$T/Zomboid"; PZ="$T/game"; BAK="$T/run/.backup"
mkdir -p "$Z/mods" "$Z/Lua" "$PZ" "$BAK/Lua"
echo user > "$BAK/default.txt"; echo user > "$BAK/options.ini"; touch "$BAK/.absent.PZButter.properties" "$BAK/.absent.latestSave.ini"
echo user > "$BAK/Lua/ModOptions.ini"; echo user > "$BAK/ProjectZomboid64.json"; touch "$BAK/done"
echo old > "$BAK/Lua/modprofile.json"
for f in "$Z/mods/default.txt" "$Z/options.ini" "$Z/PZButter.properties" "$Z/Lua/ModOptions.ini" "$PZ/ProjectZomboid64.json" "$Z/Lua/modprofile.json"; do echo run > "$f"; done

recover_pending "$Z" "$PZ" || { echo "FAIL: no pointer must be a success"; fail=1; }
check "no pointer leaves files" "$(cat "$Z/options.ini")" run

mark_pending "$Z" "$BAK"
recover_pending "$Z" "$PZ" >/dev/null || { echo "FAIL: recovery returned $?"; fail=1; }
for f in "$Z/mods/default.txt" "$Z/options.ini" "$Z/Lua/ModOptions.ini" "$PZ/ProjectZomboid64.json"; do check "$f" "$(cat "$f")" user; done
check "fresh profile export survives the restore" "$(cat "$Z/Lua/modprofile.json")" run
check "file absent before the run is removed" "$([[ -e "$Z/PZButter.properties" ]] && echo there || echo gone)" gone
check "pointer removed" "$([[ -e "$Z/$PENDING" ]] && echo there || echo gone)" gone

# a restore that cannot write keeps the pointer and says which file
mark_pending "$Z" "$BAK"; rm "$Z/options.ini"; mkdir -p "$Z/options.ini/blocked"
out="$(restore_run "$BAK" "$Z" "$PZ" 2>&1)" && { echo "FAIL: a failed copy must return non-zero"; fail=1; }
[[ "$out" == *options.ini* ]] || { echo "FAIL: failed file not named: $out"; fail=1; }
check "pointer kept" "$([[ -e "$Z/$PENDING" ]] && echo there || echo gone)" there

# a pointer to a vanished backup must stop the run, not back up the patched files over the evidence
mark_pending "$Z" "$T/gone/.backup"
recover_pending "$Z" "$PZ" >/dev/null 2>&1 && { echo "FAIL: missing backup must fail"; fail=1; }
(( fail == 0 )) && echo "test_run_restore: ok"
exit "$fail"
