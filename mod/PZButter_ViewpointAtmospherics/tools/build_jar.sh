#!/usr/bin/env bash
set -euo pipefail

MOD_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
SRC="$MOD_DIR/tools/java"
OUT="$MOD_DIR/tools/.build_classes"
JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/AtmPerf.jar"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"   # Viewpoint and Atmospherics are patched by class name: their jars are not needed to compile

rm -rf "$OUT"
mkdir -p "$OUT" "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/atm" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"
    mkdir -p "$TEST_OUT"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" AtmGateTest
    rm -rf "$TEST_OUT"
fi

(cd "$OUT" && jar cf "$JAR" .)
rm -rf "$OUT"
echo "built $JAR"
