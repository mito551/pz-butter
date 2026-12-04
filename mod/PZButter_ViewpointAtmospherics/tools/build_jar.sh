#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/AtmPerf.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/atm" -name '*.java' | sort) $(kit_src atm.perf)

if [ "${1:-}" = "test" ]; then
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" AtmGateTest
    # the advice woven by the real ZombieBuddy onto the installed Atmospherics and Viewpoint jars, in a plain JVM (agent self-attach)
    WS="$HOME/.local/share/Steam/steamapps/workshop/content/108600"
    TARGETS="${AT_JAR:-$(find "$WS/3843942344" -name 'ViewpointAtmospherics.jar' | head -1)}:${VP_JAR:-$(find "$WS/3809306528" -name 'Viewpoint.jar' | head -1)}"
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$TARGETS" WeaveTest | grep -v '^\[ZB\]'
    rm -rf "$TEST_OUT" "$OUT"
    exit 0   # testing never rewrites the committed jar: build it with no argument
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
