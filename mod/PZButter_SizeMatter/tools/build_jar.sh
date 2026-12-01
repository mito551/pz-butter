#!/usr/bin/env bash
# build_jar.sh [test]: compile, with "test" run the offline checks against the installed Size Matters jar, and write SMPerf.jar.
set -euo pipefail

MOD_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
WORKSHOP="${PZ_WORKSHOP:-${PZ_GAME%/common/*}/workshop/content/108600}"
SM_JAR="${SM_JAR:-$WORKSHOP/3821185516/mods/SizeMatter/42/media/java/SizeMatter.jar}"
OUT="$MOD_DIR/tools/.build_classes"
JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/SMPerf.jar"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"   # Size Matters is patched by class name: its jar is not needed to compile

rm -rf "$OUT"
mkdir -p "$OUT" "$JAR_DIR"
javac --release 25 -proc:none -cp "$CP" -d "$OUT" $(find "$MOD_DIR/tools/java" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    [ -f "$SM_JAR" ] || { echo "Size Matters jar not found: $SM_JAR" >&2; exit 1; }
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"
    mkdir -p "$TEST_OUT"
    javac --release 25 -proc:none -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$MOD_DIR/tools/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$SM_JAR:$CP" pzbutter.sm.SmCheck
    rm -rf "$TEST_OUT"
fi

(cd "$OUT" && jar cf "$JAR" .)
rm -rf "$OUT"
echo "built $JAR"
