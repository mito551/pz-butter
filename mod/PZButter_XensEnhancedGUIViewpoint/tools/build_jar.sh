#!/usr/bin/env bash
# build_jar.sh [test [--unpatched]]: builds the committed jar, or runs the test without touching it
set -euo pipefail
MOD_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
WORKSHOP="${WORKSHOP:-$HOME/.steam/steam/steamapps/workshop/content/108600}"
SRC="$MOD_DIR/tools/java"
OUT="$MOD_DIR/tools/.build_classes"
JAR="$MOD_DIR/42/media/java/client/XEGViewpointFix.jar"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
rm -rf "$OUT"; mkdir -p "$OUT" "$(dirname "$JAR")"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/xegvp" -name '*.java' | sort)
if [ "${1:-}" = "test" ]; then
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"; mkdir -p "$TEST_OUT"
    TARGET="$(find "$WORKSHOP/3819012597" -name XEGCamera.jar | head -1):$(find "$WORKSHOP/3809306528" -name Viewpoint.jar | head -1)"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" "$SRC/test/WeaveTest.java"
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$TARGET" WeaveTest ${2:-} | grep -v '^\[ZB\]'
    rm -rf "$TEST_OUT" "$OUT"
    exit 0
fi
(cd "$OUT" && jar cf "$JAR" .)
rm -rf "$OUT"
echo "built $JAR"
