#!/usr/bin/env bash
# BootDirs microbenchmark (Plan 30). Usage: tools/bench-bootdirs.sh [repo dir whose src/ is measured]
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
R="$(cd "${1:-$HERE}" && pwd)"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
O="$(mktemp -d)"; trap 'rm -rf "$O"' EXIT
mapfile -t SRC < <(find "$R/src" -name '*.java')
"$JDK/bin/javac" --release 25 -nowarn -cp "$CP" -d "$O" "${SRC[@]}" "$HERE/bench/pzbutter/BootDirsBench.java" >/dev/null 2>&1
"$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "$O" >/dev/null   # bench what ships: @Guarded methods woven (Plan 38b D2)
"$JDK/bin/java" -Duser.home="$O" -cp "$O:$CP" pzbutter.BootDirsBench 2>&1 | grep "^bootdirs"
