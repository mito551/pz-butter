#!/bin/sh
# Builds 42/media/java/ETWPerf.jar from tools/java/*.java against the game in PZ_GAME (default: tools/pzdir.py).
set -e
cd "$(dirname "$0")"
ROOT=$(cd ../../../.. && pwd)
PZ_GAME=${PZ_GAME:-$(python3 "$ROOT/tools/pzdir.py")}
ZB_JAR=${ZB_JAR:-$(python3 "$ROOT/tools/pzdir.py" zb)}
OUT=$(mktemp -d)   # a fresh folder each time, so nothing is deleted
trap 'rm -r "$OUT"' EXIT
javac --release 25 -proc:none -cp "$PZ_GAME/projectzomboid.jar:$ZB_JAR" -d "$OUT" *.java
jar --create --file ../../42/media/java/ETWPerf.jar -C "$OUT" etw
