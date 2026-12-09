#!/usr/bin/env bash
set -euo pipefail

MOD_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
SRC="$MOD_DIR/tools/java"
OUT="$MOD_DIR/tools/.build_classes"
JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/VPPerf.jar"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"   # Viewpoint is patched by class name: its jar is not needed to compile

rm -rf "$OUT"
mkdir -p "$OUT" "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/vp" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    # the viewpoint fakes shadow the real classes by classpath order, so they get their own output dir and only PackCacheTest sees them
    FAKE_OUT="$MOD_DIR/tools/.fake_classes"
    rm -rf "$FAKE_OUT"
    mkdir -p "$FAKE_OUT"
    javac --release 25 -cp "$CP" -d "$FAKE_OUT" $(find "$SRC/testfakes" -name '*.java' | sort)
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"
    mkdir -p "$TEST_OUT"
    javac --release 25 -cp "$FAKE_OUT:$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$FAKE_OUT:$TEST_OUT:$OUT:$CP" MemoTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" GateTest
    java -ea -cp "$FAKE_OUT:$TEST_OUT:$OUT:$CP" PackCacheTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" VpKnobsTest
    # the shader edit against the installed Viewpoint's own loader (nothing from the jar is kept)
    VP_JAR="${VP_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3809306528" -name Viewpoint.jar 2>/dev/null | head -1)}"
    if [ -n "$VP_JAR" ]; then
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" PackLampJarTest
        java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" ViewpointJarTest | grep -v '^\[ZB\]'
    else echo "Viewpoint jar tests skipped (no Viewpoint.jar)"; fi
    rm -rf "$TEST_OUT"
fi

if [ "${1:-}" = "bench" ]; then
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"; mkdir -p "$TEST_OUT"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" "$SRC/test/MemoBench.java"
    java -cp "$TEST_OUT:$OUT:$CP" MemoBench
    rm -rf "$TEST_OUT" "$OUT"
    exit 0
fi

(cd "$OUT" && jar cf "$JAR" .)
rm -rf "$OUT"
echo "built $JAR"
