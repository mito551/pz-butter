#!/usr/bin/env bash
# Plan 38b F1: footprints (fields read and written, transitively) of every game method PZ Butter patches.
# Input: tools/targets.tsv (class, method, descriptor; pinned by tools/check_targets.py). Output: build/footprints.tsv.
# Offline and CPU-heavy for a few seconds: never run it while a game test run is active.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-/home/mitori/.steam/steam/steamapps/common/ProjectZomboid}"
mkdir -p "$HERE/build"
awk -F'\t' 'NF >= 3 { print $1 "." $2 $3 }' "$HERE/tools/targets.tsv" > "$HERE/build/footprint-methods.txt"
"$JDK/bin/java" "$HERE/tools/Footprints.java" "$PZ_GAME/projectzomboid.jar" "$HERE/build/footprint-methods.txt" > "$HERE/build/footprints.tsv"
echo "wrote $HERE/build/footprints.tsv"
