#!/usr/bin/env bash
# C-257 R-266 / R-268: pz-luajit arms on the full list (Proton). One run.sh launch per arm and scene, arms rotated per round.
#   tools/lj_batch.sh OUT_DIR "SCENES" ROUNDS ARM...     arms: stock | lj | ljpzb | ljpzbraw
#     stock    = agent installed, kill switch on (enabled=false in pz-luajit.properties), PZ Butter enabled=false
#     lj       = agent active, PZ Butter enabled=false
#     ljpzb    = agent active, PZ Butter default (luajitCoord yields)
#     ljpzbraw = agent active, PZ Butter default, devLuajitSide=all=pzb (nothing yields)
# Everything it changes (launcher json, ZombieBuddy approvals, pz-luajit.properties) is put back by the trap, in this command.
set -uo pipefail
cd "$(dirname "$0")/.."
OUT="${1:?out dir}"; SCENES="${2:?scenes}"; ROUNDS="${3:?rounds}"; shift 3; ARMS=("$@")
export PZ_DIR="${PZ_DIR:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
source tools/runlib.sh
Z="$(pz_prefix_z)"
SAVE="${SAVE:-Sandbox/2026-12-11_03-28-28}"
LJ=~/Projects/coding/pz-luajit
JSON="$PZ_DIR/ProjectZomboid64.json"
RUNLOG="$OUT/driver.log"
mkdir -p "$OUT"
if pgrep -f 'run\.sh|featbatch|build\.sh|ProjectZomboid64' >/dev/null; then echo "a run or build is live; refusing" >&2; exit 3; fi
[[ -f "$LJ/build/pz-luajit.jar" ]] || { echo "pz-luajit not built" >&2; exit 4; }
cp -a "$Z/pz-luajit.properties" "$OUT/pz-luajit.properties.orig" 2>/dev/null || true
cp -a build/mod/PZButter/. "$Z/mods/PZButter/"
tools/zbprep.py on PZButter
# pz-luajit is already in the launcher json (-agentpath ... pz-luajit-agent.dll, user install): a second install-agent entry would load it twice. The arms differ by the kill switch only.
cleanup() {
    if [[ -f "$OUT/pz-luajit.properties.orig" ]]; then cp "$OUT/pz-luajit.properties.orig" "$Z/pz-luajit.properties"; else rm -f "$Z/pz-luajit.properties"; fi
    tools/zbprep.py off
    echo "[lj] $(date +%T) restored json, pz-luajit.properties, zb approvals" | tee -a "$RUNLOG"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

BASE="frameLog=true devAutoContinue=true devSceneQuit=true bootSampler=true"
one() {   # arm scene round
    local arm="$1" scene="$2" round="$3" props lj_on=true rc
    case "$arm" in
        stock)    props="enabled=false $BASE"; lj_on=false ;;
        lj)       props="enabled=false $BASE" ;;
        ljpzb)    props="enabled=true $BASE" ;;
        ljpzbraw) props="enabled=true $BASE devLuajitSide=all=pzb" ;;
        *) echo "unknown arm $arm" >&2; return 2 ;;
    esac
    printf 'enabled=%s\n' "$lj_on" > "$Z/pz-luajit.properties"
    local dir="$OUT/$arm/r$round-$scene"
    echo "[lj] $(date +%T) start $arm $scene r$round" | tee -a "$RUNLOG"
    # shellcheck disable=SC2086
    tools/run.sh --scene "$scene" --list full --save "$SAVE" --props "$props" --timeout 1500 --out "$dir" > "$OUT/log-$arm-$scene-r$round.txt" 2>&1
    rc=$?
    echo "[lj] $(date +%T) done $arm $scene r$round rc=$rc" | tee -a "$RUNLOG"
}
for round in $(seq "$ROUNDS"); do
    n=${#ARMS[@]}
    for scene in $SCENES; do
        for ((i = 0; i < n; i++)); do one "${ARMS[$(((i + round - 1) % n))]}" "$scene" "$round"; done
    done
done
echo "[lj] all done" | tee -a "$RUNLOG"
