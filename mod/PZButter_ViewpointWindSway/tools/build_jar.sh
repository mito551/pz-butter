#!/usr/bin/env bash
set -euo pipefail

MOD_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
SRC="$MOD_DIR/tools/java"
OUT="$MOD_DIR/tools/.build_classes"
JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/WSPerf.jar"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"   # Viewpoint is patched by class name: its jar is not needed to compile

rm -rf "$OUT"
mkdir -p "$OUT" "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/ws" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"
    mkdir -p "$TEST_OUT"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" WindTest
    # the advice woven by the real ZombieBuddy onto the installed Wind Sway jar, in a plain JVM (agent self-attach)
    WS_JAR="${WS_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3823558761" -name 'ViewpointWindSway.jar' | head -1)}"
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$WS_JAR" WeaveTest | grep -v '^\[ZB\]'
    rm -rf "$TEST_OUT"
fi

(cd "$OUT" && jar cf "$JAR" .)
rm -rf "$OUT"
echo "built $JAR"
