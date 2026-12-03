#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"
# build_jar.sh [test]: builds the committed jar, or runs the tests without touching it
JAR="$MOD_DIR/42/media/java/client/ShelfPerf.jar"
mkdir -p "$(dirname "$JAR")"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/shelf" -name '*.java' | sort)
if [ "${1:-}" = "test" ]; then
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
echo "built $JAR"
