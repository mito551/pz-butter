#!/usr/bin/env bash
# Runs every test class of the main suite (test/pzbutter/SelfTest.java) one after another and lists ALL failures, instead of stopping at
# the first one as SelfTest does. For a port to a new game build (C-320). Run ./build.sh first (it leaves build/test-classes behind even when
# a test fails). Output: one "FAILED <Test>: <error> <message> @ <top frames>" line per failing step; nothing when all pass.
# Usage: tools/selftest_all.sh [--with-heavy]
set -u
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ_GAME="${PZ_GAME:-$(python3 "$HERE/tools/pzdir.py")}"
ZB_JAR="${ZB_JAR:-$(python3 "$HERE/tools/pzdir.py" zb)}"
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T/src/pzbutter" "$T/out" "$T/home" "$T/tmp"
python3 - "$HERE/test/pzbutter/SelfTest.java" "$T/src/pzbutter/SelfTestAll.java" <<'PY'
import re, sys
src = open(sys.argv[1]).read().split("\n")
out = []; inmain = False
for l in src:
    if "public static void main(String[] args) throws Exception {" in l: inmain = True; out.append(l); continue
    if inmain and l == "    }": inmain = False
    m = re.match(r'^(\s+)((?:if \(!skipHeavy\) )?)([\w.]+\(\));\s*(//.*)?$', l)
    if inmain and m:
        out.append('        try { %s%s; } catch (Throwable t) { System.err.println("FAILED %s: " + t.getClass().getSimpleName() + " " + String.valueOf(t.getMessage()).replace("\\n", " ") + " @ " + java.util.Arrays.stream(t.getStackTrace()).limit(3).map(x -> x.getClassName().replace("pzbutter.", "") + "." + x.getMethodName() + ":" + x.getLineNumber()).collect(java.util.stream.Collectors.joining(" < "))); }' % (m.group(2), m.group(3), m.group(3)))
    else: out.append(l)
open(sys.argv[2], "w").write("\n".join(out).replace("class SelfTest", "class SelfTestAll").replace("SelfTest.", "SelfTestAll."))
PY
CP="$PZ_GAME/projectzomboid.jar:$ZB_JAR"
"$JDK/bin/javac" --release 25 -nowarn -proc:none -cp "$HERE/build/test-classes:$CP" -d "$T/out" "$T/src/pzbutter/SelfTestAll.java" 2>&1 | grep -v "warning\|Note" | head -5
ARG="--skip-heavy"; [[ "${1:-}" == --with-heavy ]] && ARG=""
"$JDK/bin/java" -ea -Duser.home="$T/home" -Djava.io.tmpdir="$T/tmp" -Dpz.game="$PZ_GAME" -cp "$T/out:$HERE/build/test-classes:$CP" pzbutter.SelfTestAll $ARG 2>&1 | grep "^FAILED" | cut -c1-420
