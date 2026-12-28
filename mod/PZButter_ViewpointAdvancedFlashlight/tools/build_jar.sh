#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

# Viewpoint's jar is needed at compile time only.
VP="${VP:-$HOME/.steam/steam/steamapps/workshop/content/108600/3809306528/mods/Viewpoint/42/media/java/client/Viewpoint.jar}"
JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/VafPort.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -proc:none -cp "$CP:$VP" -d "$OUT" $(find "$SRC" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    javac --release 25 -proc:none -cp "$OUT:$CP:$VP" -d "$TEST_OUT" tools/test/TuneCheck.java
    java -ea -cp "$TEST_OUT:$OUT:$CP:$VP" TuneCheck
    # the look handler is found in the stock mod's own file (the game folder has the Lua library the check needs)
    LUA="${VAF_LUA:-$(dirname "$VP" | sed 's#/108600/.*##')/108600/3818857682/mods/ViewpointAdvancedFlashlight/42/media/lua/client/ViewpointAdvancedFlashlight.lua}"
    javac --release 25 -proc:none -cp "$OUT:$CP:$VP" -d "$TEST_OUT" tools/test/pzbutter/vaf/LookCheck.java
    (cd "$PZ_GAME" && java -ea -cp "$TEST_OUT:$OUT:$CP:$VP:${LUA%/lua/client/*}/java/client/ViewpointAdvancedFlashlight.jar" pzbutter.vaf.LookCheck "$LUA")
fi

(cd "$OUT" && jar cfm "$JAR" "$MOD_DIR/tools/MANIFEST.MF" .)
echo "built $JAR"
