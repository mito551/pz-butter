#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/WSPerf.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/ws" -name '*.java' | sort) $(kit_src ws.perf)

if [ "${1:-}" = "test" ]; then
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" WindTest
    java -ea -cp "$TEST_OUT:$OUT:$CP" KitGateTest
    # the advice woven by the real ZombieBuddy onto the installed Wind Sway jar, in a plain JVM (agent self-attach)
    WS_JAR="${WS_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3823558761" -name 'ViewpointWindSway.jar' | head -1)}"
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$WS_JAR" WeaveTest | grep -v '^\[ZB\]'
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
