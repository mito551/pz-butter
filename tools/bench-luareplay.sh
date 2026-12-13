#!/usr/bin/env bash
# LuaReplay microbenchmark (hunt-luareplay sealed evaluator). Usage: tools/bench-luareplay.sh [repo dir whose src/ is measured]
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
R="$(cd "${1:-$HERE}" && pwd)"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
O="$(mktemp -d)"; trap 'rm -rf "$O"' EXIT
mapfile -t SRC < <(find "$R/src" -name '*.java')
"$JDK/bin/javac" --release 25 -nowarn -cp "$CP" -d "$O" "${SRC[@]}" "$HERE/bench/pzbutter/LuaReplayBench.java" >/dev/null
"$JDK/bin/java" -Duser.home="$O" -cp "$O:$CP" pzbutter.LuaReplayBench 2>&1 | grep "^luareplay"
