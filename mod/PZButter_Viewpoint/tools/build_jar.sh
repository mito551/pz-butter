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
mkdir -p "$OUT/vp/perf" && cp "$SRC/vp/perf/"*.comp "$OUT/vp/perf/"

if [ "${1:-}" = "test" ]; then
    TEST_OUT="$MOD_DIR/tools/.test_classes"
    rm -rf "$TEST_OUT"
    mkdir -p "$TEST_OUT"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" MemoTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" GateTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" VpKnobsTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" vp.perf.LaddersTest
  java -ea -cp "$TEST_OUT:$OUT:$CP" vp.perf.DynResTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" vp.perf.ModelCacheFilesTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" vp.perf.ArtBuildTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" vp.perf.LodsTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" vp.perf.ModelCacheTest
    # the shader edit against the installed Viewpoint's own loader (nothing from the jar is kept)
    VP_JAR="${VP_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3809306528" -name Viewpoint.jar 2>/dev/null | head -1)}"
    if [ -n "$VP_JAR" ]; then
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.TiersTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.FeedTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.FboReleaseTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.PacingTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.OutlinesTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.PackChoiceTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.DdsTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.PackPumpTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.PoolCapsTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.ShellPackTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.GpuCullTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" vp.perf.FloorBcTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" PackLampJarTest
        java -ea -cp "$TEST_OUT:$OUT:$CP:$VP_JAR" VpCharactersTest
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
