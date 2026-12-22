#!/usr/bin/env bash
# Runs every test class of the main suite (test/pzbutter/SelfTest.java) one after another and lists ALL failures, instead of stopping at
# the first one as SelfTest does. For a port to a new game build (C-320). Run ./build.sh first (it leaves build/test-classes behind even when
# a test fails). Output: one "FAILED <Test>: <error> <message> @ <top frames>" line per failing step; nothing when all pass.
# Usage: tools/selftest_all.sh [--with-heavy]
set -u
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$(python3 "$HERE/tools/pzdir.py")}"
ZB_JAR="${ZB_JAR:-$(python3 "$HERE/tools/pzdir.py" zb)}"
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
T="/tmp/pzb-selftest-$$"; trap 'rm -rf "$T"' EXIT   # lowercase: BootDirPatchesTest needs a path that survives the game's lowercasing
mkdir -p "$T/home" "$T/tmp"
CP="$PZ_GAME/projectzomboid.jar:$ZB_JAR"
ARG="--skip-heavy"; [[ "${1:-}" == --with-heavy ]] && ARG=""
"$JDK/bin/java" -ea -Duser.home="$T/home" -Djava.io.tmpdir="$T/tmp" -Dpz.game="$PZ_GAME" -cp "$HERE/build/test-classes:$HERE/build/classes:$CP" pzbutter.SelfTest --keep-going $ARG 2>&1 | grep "^FAILED" | cut -c1-420
