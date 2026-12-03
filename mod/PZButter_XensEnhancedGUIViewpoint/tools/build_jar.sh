#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"
# build_jar.sh [test [--unpatched]]: builds the committed jar, or runs the test without touching it
WORKSHOP="${WORKSHOP:-$HOME/.steam/steam/steamapps/workshop/content/108600}"
JAR="$MOD_DIR/42/media/java/client/XEGViewpointFix.jar"
mkdir -p "$(dirname "$JAR")"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/xegvp" -name '*.java' | sort)
if [ "${1:-}" = "test" ]; then
    rm -rf "$TEST_OUT"; mkdir -p "$TEST_OUT"
    TARGET="$(find "$WORKSHOP/3819012597" -name XEGCamera.jar | head -1):$(find "$WORKSHOP/3809306528" -name Viewpoint.jar | head -1)"
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" "$SRC/test/WeaveTest.java"
    java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$TEST_OUT:$OUT:$CP:$TARGET" WeaveTest ${2:-} | grep -v '^\[ZB\]'
    rm -rf "$TEST_OUT" "$OUT"
    exit 0
fi
(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
