#!/usr/bin/env bash
# On-demand tests of the merged mod patches against the installed target jars (not part of build.sh: they need the
# Workshop mods). Run ./build.sh first. Usage: tools/addon_weave.sh [TestName...]
set -uo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}"
W="${PZ_WORKSHOP:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py" workshop)}"
B="$HERE/build"
[ -d "$B/classes" ] && [ -d "$B/test-classes" ] || { echo "addon_weave: run ./build.sh first" >&2; exit 2; }
JARS=""
for j in 3809306528/Viewpoint 3828905319/ShelfContents3D 3819012597/XEGCamera 3843942344/ViewpointAtmospherics \
         3822754688/ViewpointImmersiveWeathers; do
    f=$(find "$W/${j%/*}" -name "${j#*/}.jar" 2>/dev/null | head -1)
    [ -n "$f" ] && JARS="$JARS:$f" || echo "addon_weave: ${j#*/}.jar not installed" >&2
done
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar$JARS"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac --release 25 -proc:none -nowarn -cp "$B/classes:$B/test-classes:$CP" -d "$OUT" "$HERE"/tools/addon-weave/*.java || exit 1
tests=("$@")
[ ${#tests[@]} -gt 0 ] || for f in "$HERE"/tools/addon-weave/*Test.java; do tests+=("$(basename "$f" .java)"); done
fail=0
for t in "${tests[@]}"; do
    if java -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow \
        -cp "$OUT:$B/classes:$B/test-classes:$CP" "pzbutter.$t" >"$OUT/$t.log" 2>&1; then
        echo "ok   $t"
    else
        echo "FAIL $t"; grep -m4 -E 'Exception|Error|^\s+at pzbutter' "$OUT/$t.log"; fail=1
    fi
done
exit $fail
