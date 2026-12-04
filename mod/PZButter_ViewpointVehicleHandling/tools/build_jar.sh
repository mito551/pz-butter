#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/VHPerf.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/vh" -name '*.java' | sort) $(kit_src vh.perf)

if [ "${1:-}" = "test" ] || [ "${1:-}" = "bench" ]; then
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    # the target jar goes on the test path so the tests can resolve every class and member the advice names
    VH_JAR="${VH_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3822754688" -name '*.jar' | head -1)}"
    # Atmospherics (3843942344): its door generation feeds C4
    VH_JAR="$VH_JAR:${AT_JAR:-$(find "$HOME/.local/share/Steam/steamapps/workshop/content/108600/3843942344" -name '*.jar' | head -1)}"
    if [ "$1" = "bench" ]; then
        java -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$VH_JAR" DrawBench | grep -v '^\[ZB\]'
        rm -rf "$TEST_OUT" "$OUT"
        exit 0
    fi
    java -ea -cp "$TEST_OUT:$OUT:$CP:$VH_JAR" VhGateTest
    # the advice woven by the real ZombieBuddy onto the target jar, in a plain JVM (agent self-attach)
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$VH_JAR" WeaveTest | grep -v '^\[ZB\]'
    rm -rf "$TEST_OUT" "$OUT"
    exit 0   # testing never rewrites the committed jar: build it with no argument
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
