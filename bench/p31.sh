#!/usr/bin/env bash
# Plan 31 R5 benchmark. Usage: bench/p31.sh <repo dir> <slack|tick>   (measures that repo's src/; run one at a time)
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-/home/mitori/.steam/steam/steamapps/common/ProjectZomboid}"
R="$(cd "$1" && pwd)"; CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"; O="$(mktemp -d)"; trap 'rm -rf "$O"' EXIT
mapfile -t SRC < <(find "$R/src" -name '*.java')
case "$2" in slack) B=SlackWorkBench;; tick) B=LuaTickBench;; esac
"$JDK/bin/javac" --release 25 -nowarn -cp "$CP" -d "$O" "${SRC[@]}" "$R/bench/pzbutter/$B.java" 2>&1 | grep -v "^Note\|warning\|Unsafe\|\^" || true
"$JDK/bin/java" "$(dirname "$0")/../tools/GuardWeave.java" "$CP" "$O" >/dev/null   # bench what ships: @Guarded methods woven (Plan 38b D2)
"$JDK/bin/java" -cp "$O:$CP" pzbutter.$B
