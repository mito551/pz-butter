#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/VPPPerf.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/vpp" -name '*.java' | sort) $(kit_src vpp.perf)

if [ "${1:-}" = "test" ]; then
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" PhysicsGateTest "${VPP_JAR:-$HOME/.steam/steam/steamapps/workshop/content/108600/3817135911/mods/ViewpointPhysicsProps/42/media/java/client/ViewpointPhysicsProps.jar}"
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
