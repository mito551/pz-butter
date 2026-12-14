# Plan 38 T19: the set-up every mod/PZButter_*/tools/build_jar.sh repeated. Sourced as the first line of each:
#   source "$(dirname "$0")/../../../tools/addon.sh"
# Gives: MOD_DIR (the add-on folder, also the working directory), PZ_GAME and PZ (the game folder), CP (game + ZombieBuddy jars),
# SRC (tools/java), OUT and TEST_OUT (fresh temporary folders, removed on exit). Each script keeps its own build and test lines.
set -eo pipefail   # no -u: the older scripts read "$1" with no argument given
MOD_DIR="$(cd "$(dirname "${BASH_SOURCE[1]}")/.." && pwd)"
PZ_GAME="${PZ_GAME:-${PZ:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}}"
PZ="$PZ_GAME"
ZB_JAR="${ZB_JAR:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py" zb)}"
CP="$PZ_GAME/projectzomboid.jar:$ZB_JAR"
SRC="$MOD_DIR/tools/java"
OUT="$(mktemp -d)"
TEST_OUT="$(mktemp -d)"
trap 'rm -rf "$OUT" "$TEST_OUT"' EXIT
cd "$MOD_DIR"

# kit_src <package>: the add-on kit (mod/_kit/java/kit: Gate, Check) copied into the add-on's package; prints the files to compile.
kit_src() {
    local dir="$OUT.kit/${1//.//}"
    mkdir -p "$dir"
    for f in "$MOD_DIR/../_kit/java/kit/"*.java; do sed "s/^package kit;/package $1;/" "$f" > "$dir/$(basename "$f")"; done
    find "$dir" -name '*.java' | sort
}
trap 'rm -rf "$OUT" "$TEST_OUT" "$OUT.kit"' EXIT
