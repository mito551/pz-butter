#!/usr/bin/env bash
# Plan 30 Task 8: boot A/B on the full list (Proton). Arms: off, each row alone (bd zs zp zk vp), all.
#   tools/boot-ab.sh OUT_DIR [REPS]     default 3 reps; first a cold warm-up run for zs, zk and all (their caches), not counted.
# Setup it relies on: build/ is current; tools/zbprep.py approves our jars and drops PZO; the user agreed to launches (2026-11-20).
# Result: python3 tools/boot_ab.py OUT_DIR
set -uo pipefail
cd "$(dirname "$0")/.."
OUT="${1:?out dir}"; REPS="${2:-3}"
export PZ_DIR="${PZ_DIR:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
source tools/runlib.sh
Z="$(pz_prefix_z)"
SAVE="${SAVE:-Sandbox/2026-11-19_23-09-16_crash}"
BASE="bootSampler=true"
declare -A PROPS=( [off]="$BASE" [bd]="$BASE bootDirCache=true" [zs]="$BASE zbScanCache=true" [zp]="$BASE zbsFetchParallel=true"
                   [zk]="$BASE zbsKeyCacheHours=6" [vp]="$BASE"
                   [all]="$BASE bootDirCache=true zbScanCache=true zbsFetchParallel=true zbsKeyCacheHours=6" )
declare -A MODS=( [vp]="--add-mod PZButter_Viewpoint" [all]="--add-mod PZButter_Viewpoint" )
mkdir -p "$OUT"
cp -a build/mod/PZButter/. "$Z/mods/PZButter/"
mkdir -p "$Z/mods/PZButter_Viewpoint" && cp -a build/mod/PZButter_Viewpoint/. "$Z/mods/PZButter_Viewpoint/"
tools/zbprep.py on PZButter PZButter_Viewpoint
trap 'tools/zbprep.py off' EXIT

one() {   # arm outdir
    local arm="$1" dir="$2"
    echo "[ab] $(date +%T) start $arm -> $dir"
    # shellcheck disable=SC2086
    tools/run.sh --scene S2 --list full --save "$SAVE" --add-mod PZButter --remove-mod PZOptPreloader --remove-mod SizeMatter --remove-mod PZButter_SizeMatter ${MODS[$arm]:-} \
        --props "${PROPS[$arm]}" --timeout 1800 --out "$dir" > "$OUT/log-$arm-$(date +%H%M%S).txt" 2>&1
    local rc=$?
    echo "[ab] $(date +%T) done $arm rc=$rc"
}

for arm in zs zk all; do
    rm -rf "$Z/pzbutter/zbscan" "$Z/PZButter/zbskeys.txt"
    one "$arm" "$OUT/cold-$arm"
done
for rep in $(seq "$REPS"); do
    for arm in off bd zs zp zk vp all; do one "$arm" "$OUT/$arm"; done
done
echo "[ab] all done"
