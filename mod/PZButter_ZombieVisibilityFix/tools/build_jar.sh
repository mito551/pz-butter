#!/bin/sh
# Builds 42/media/java/client/ZVFFix.jar from tools/java (main sources + tests with `test`).
set -e
cd "$(dirname "$0")/.."
PZ=${PZ:-$HOME/.local/share/Steam/steamapps/common/ProjectZomboid}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

mkdir -p 42/media/java/client
MAIN=$(find tools/java -path 'tools/java/test' -prune -o -name '*.java' -print)
javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" $MAIN
jar --create --file 42/media/java/client/ZVFFix.jar -C "$OUT" zvffix

if [ "$1" = "test" ]; then
    TESTS=$(find tools/java/test -name '*.java')
    javac --release 25 -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" $TESTS
    java -ea -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" NumTest
    java -ea -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" GoldenTest
    java -ea -cp "$OUT:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" VisTest
fi
