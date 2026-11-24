#!/usr/bin/env bash
# Plan 31 R5: compile this repo's src + the unit tests and run one unit's tests. Usage: bench/p31-test.sh <repo dir> <slack|tick>
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-/home/mitori/.steam/steam/steamapps/common/ProjectZomboid}"
R="$(cd "$1" && pwd)"; CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"; O="$(mktemp -d)"; trap 'rm -rf "$O"' EXIT
mapfile -t SRC < <(find "$R/src" -name '*.java')
"$JDK/bin/javac" --release 25 -nowarn -cp "$CP" -d "$O" "${SRC[@]}" "$R"/test/pzbutter/P31UnitRunner.java "$R"/test/pzbutter/SlackWorkTest.java "$R"/test/pzbutter/LuaTickTest.java 2>&1 | grep -E "error" -A3 || true
"$JDK/bin/java" -ea -Duser.home="$O" -cp "$O:$CP" pzbutter.P31UnitRunner "$2"
