#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"
# build_jar.sh [test]: compile, with "test" run the offline checks against the installed Size Matters jar, and write SMPerf.jar.

WORKSHOP="${PZ_WORKSHOP:-${PZ_GAME%/common/*}/workshop/content/108600}"
SM_JAR="${SM_JAR:-$WORKSHOP/3821185516/mods/SizeMatter/42/media/java/SizeMatter.jar}"
JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/SMPerf.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -proc:none -cp "$CP" -d "$OUT" $(find "$MOD_DIR/tools/java" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    [ -f "$SM_JAR" ] || { echo "Size Matters jar not found: $SM_JAR" >&2; exit 1; }
    javac --release 25 -proc:none -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$MOD_DIR/tools/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$SM_JAR:$CP" pzbutter.sm.SmCheck
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
