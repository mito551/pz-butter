#!/usr/bin/env bash
# Regenerates test/pzbutter/golden/{defaults,upgrade-out}.properties from Keys (Dump defaults / Dump upgrade). Run after ./build.sh.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-$(python3 "$HERE/tools/pzdir.py")}"
ZB_JAR="${ZB_JAR:-$(python3 "$HERE/tools/pzdir.py" zb)}"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
G="$HERE/test/pzbutter/golden"
run() { (cd "$HERE" && "$JDK/bin/java" -Duser.home="$TMP/home" -Djava.io.tmpdir="$TMP" -cp "build/test-classes:build/classes:$PZ_GAME/projectzomboid.jar:$ZB_JAR" pzbutter.Dump "$@"); }
mkdir -p "$TMP/home"
run defaults > "$TMP/d.properties"
run upgrade "$G/upgrade-in.properties" > "$TMP/u.properties"
cp "$TMP/d.properties" "$G/defaults.properties"
cp "$TMP/u.properties" "$G/upgrade-out.properties"
