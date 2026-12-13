#!/usr/bin/env bash
# PackCache (Viewpoint packCache) against fake viewpoint.packs/render classes, in its own output dir so the fakes never shadow the real
# Viewpoint jar. Run ./build.sh first. Usage: tools/pack_cache_test.sh
set -uo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}"
B="$HERE/build"
[ -d "$B/classes" ] || { echo "pack_cache_test: run ./build.sh first" >&2; exit 2; }
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
javac --release 25 -proc:none -nowarn -cp "$B/classes:$CP" -d "$OUT" $(find "$HERE/tools/pack-cache-test" -name '*.java') || exit 1
java -ea -cp "$OUT:$B/classes:$CP" PackCacheTest
