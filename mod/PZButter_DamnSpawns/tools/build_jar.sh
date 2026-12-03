#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"
mkdir -p 42/media/java/client
MAIN=$(find tools/java -name '*.java' -print)
javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" $MAIN
jar --create --file 42/media/java/client/DSPerf.jar -C "$OUT" ds
echo "built 42/media/java/client/DSPerf.jar"