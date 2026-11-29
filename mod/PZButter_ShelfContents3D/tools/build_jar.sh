#!/usr/bin/env bash
# build_jar.sh [test]: builds the committed jar, or runs the tests without touching it
set -euo pipefail
MOD_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
SRC="$MOD_DIR/tools/java"
OUT="$MOD_DIR/tools/.build_classes"
JAR="$MOD_DIR/42/media/java/client/ShelfPerf.jar"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
rm -rf "$OUT"; mkdir -p "$OUT" "$(dirname "$JAR")"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/shelf" -name '*.java' | sort)
if [ "${1:-}" = "test" ]; then
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"; mkdir -p "$TEST_OUT"
    TARGET="${TARGET_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3828905319" -name '*.jar' | head -1)}"
    # Viewpoint: the target's method signatures name its classes
    TARGET="$TARGET:$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3809306528" -name '*.jar' | paste -sd: -)"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$TARGET" WeaveTest | grep -v '^\[ZB\]'
    rm -rf "$TEST_OUT" "$OUT"
    exit 0
fi
(cd "$OUT" && jar cf "$JAR" .)
rm -rf "$OUT"
echo "built $JAR"
