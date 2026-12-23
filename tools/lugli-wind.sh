#!/usr/bin/env bash
# Plan 41 Task 5 (R-255): windGate side, PZ Butter's vs Lugli's, S3, two blocks (devWind=calm and devWind=0.15), ABBA via tools/ab.py. Proton.
#   SAVE=Sandbox/<name> [SPOT=x,y,z] [RUNS=5] tools/lugli-wind.sh OUT_DIR
# SPOT: one vegetation cell, used for every launch (default: the suites' standard S3 spot, whose bush density is NOT verified:
#   read the `windGate: N flips in 60 s` line of the first run; if N is small, pick a denser cell and rerun with SPOT=).
# Needs: build/ current, the save made by tools/newsave.sh for the Lugli list, tools/zbprep.py approval, the user's OK for launches.
# Read: python3 tools/ab.py output (ab.json in OUT_DIR/<block>): mean step_ms, p50/p99, 1 % low per arm; flip counts from the console logs.
set -uo pipefail
cd "$(dirname "$0")/.."
OUT="${1:?out dir}"; RUNS="${RUNS:-5}"; SPOT="${SPOT:-13652,3136,0}"
export PZ_DIR="${PZ_DIR:-$(python3 tools/pzdir.py root)}"
source tools/runlib.sh
Z="${Z:-$HOME/Zomboid}"
SAVE="${SAVE:?SAVE=Sandbox/<name> from tools/newsave.sh}"
ADD="--add-mod PZButter --add-mod Lugli_Optimizations --add-mod Lugli_FastLoading"
mkdir -p "$OUT"
swap begin --by lugli-wind.sh --owner $$ "$Z/mods/PZButter" || die "the installed mod is not saved; nothing was changed"
trap 'rc=$?; swap end --owner $$ || (( rc )) || rc=5; exit $rc' EXIT   # the installed mod and what zbprep.py changed
trap 'exit 130' INT TERM
cp -a build/mod/PZButter/. "$Z/mods/PZButter/" || die "install failed"
tools/zbprep.py on PZButter || die "zbprep failed"
for wind in calm 0.15; do
    block="wind-$wind"; mkdir -p "$OUT/$block"
    python3 tools/ab.py --scene S3 --list full --save "$SAVE" --runs "$RUNS" --order ABBA \
        --arm "pzb=devWind=$wind devTeleport=$SPOT devLugliSide=windgate=pzb" \
        --arm "lugli=devWind=$wind devTeleport=$SPOT devLugliSide=windgate=lugli" \
        --arm-run-args "pzb=$ADD" --arm-run-args "lugli=$ADD" \
        --out "$OUT/$block" --json "$OUT/$block/ab.json" 2>&1 | tee "$OUT/log-$block.txt"
done
echo "[lugliwind] all done"
