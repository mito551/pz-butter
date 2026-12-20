#!/usr/bin/env bash
# Rewrites SETTINGS.md from Keys (Dump settings). Run after ./build.sh has compiled build/test-classes.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-$(python3 "$HERE/tools/pzdir.py")}"
ZB_JAR="${ZB_JAR:-$(python3 "$HERE/tools/pzdir.py" zb)}"
cd "$HERE" && "$JDK/bin/java" -cp "build/test-classes:build/classes:$PZ_GAME/projectzomboid.jar:$ZB_JAR" pzbutter.Dump settings "$@"
