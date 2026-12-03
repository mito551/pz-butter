#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"
javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" $(find tools/java -name '*.java')
for v in 42 42.20; do
    mkdir -p "$v/media/java/client"
    jar --create --file "$v/media/java/client/BGI_Perf.jar" -C "$OUT" bgi
done
echo "built BGI_Perf.jar for 42 and 42.20"
