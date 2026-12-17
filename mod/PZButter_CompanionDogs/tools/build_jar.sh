#!/usr/bin/env bash
source "$(dirname "$0")/../../../tools/addon.sh"
# Builds 42/media/java/client/CDPerf.jar from tools/java (main sources + optional test).

mkdir -p 42/media/java/client
MAIN=$(find tools/java -path 'tools/java/test' -prune -o -name '*.java' -print)
javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" $MAIN
jar --create --file 42/media/java/client/CDPerf.jar -C "$OUT" cd

if [ "$1" = "test" ]; then
    TESTS=$(find tools/java/test -name '*.java')
    javac --release 25 -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" $TESTS
    java -ea -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" SpotBookTest
    java -ea -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" CorpseScanTest
fi