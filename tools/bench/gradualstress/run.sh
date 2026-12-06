#!/bin/sh
# Median ns/call of the GS-1 hot path: the Kahlua wrapper (BenchGSL) and the pure Java arithmetic (BenchGSJ).
# Usage: tools/bench/run.sh [calls per round]
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
PZ=${PZ:-/home/mitori/.local/share/Steam/steamapps/common/ProjectZomboid}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar" -d "$OUT" "$HERE/../../../src/pzbutter/GsStress.java" "$HERE/BenchGSJ.java"
java -cp "$OUT:$PZ/projectzomboid.jar:$PZ/*" pzbutter.BenchGSJ "${1:-200000}"

javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar" -d "$OUT" "$HERE/BenchGSL.java"
LUA="$HERE/../../../mod/PZButter/42/media/lua/shared/PZButter/Mods/GradualStress/PZB_GS_Runtime.lua"
# one scenario per JVM: Kahlua interpreter JIT profiles leak across phases otherwise
for SCN in enabled disabled fallback; do
    cd "$PZ" && java -Xbatch -XX:+UseSerialGC -cp "$OUT:$PZ/projectzomboid.jar:$PZ/*" BenchGSL "$LUA" "$SCN" "${1:-100000}"
done
