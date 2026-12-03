#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/WKTPerf.jar"
CP="$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar"

mkdir -p "$JAR_DIR"

# Compile library classes.
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/wkt" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" SeenBufferTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" CarriedTest
fi

# Build jar from classes.
(cd "$OUT" && jar cf "$JAR" .)

echo "built $JAR"
