#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"

JAR_DIR="$MOD_DIR/42/media/java/client"
JAR="$JAR_DIR/PRPerf.jar"

mkdir -p "$JAR_DIR"
javac --release 25 -cp "$CP" -d "$OUT" $(find "$SRC/pr" -name '*.java' | sort)

if [ "${1:-}" = "test" ]; then
    javac --release 25 -cp "$OUT:$CP" -d "$TEST_OUT" $(find "$SRC/test" -name '*.java' | sort)
    java -ea -cp "$TEST_OUT:$OUT:$CP" ReflectRatesTest "${PR_JAR:-$HOME/.steam/steam/steamapps/workshop/content/108600/3835034413/mods/ProjectReflectionsV2/42/media/java/client/ProjectReflectionsV2.jar}"
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "built $JAR"
