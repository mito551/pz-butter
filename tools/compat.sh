#!/usr/bin/env bash
# What of PZ Butter does not fit another version of the game, without starting it: tools/compat.sh <old projectzomboid.jar> [classes dir] [test classes dir]
# 1) game members the code names that the version lacks, 2) hooks that find no method, 3) rewrites that fit the installed game but not this one.
set -u
export LC_ALL=C
cd "$(dirname "$(readlink -f "$0")")/.."
old=$1; C=${2:-build/classes}; T=${3:-build/test-classes}
J=${JAVA_HOME:-/usr/lib/jvm/java-25-openjdk}/bin/java; now=$(python3 tools/pzdir.py)/projectzomboid.jar; ZB=$(python3 tools/pzdir.py zb)
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
run() { local j=$1; shift; timeout 110 "$J" -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading -Duser.home="$W" -cp "$T:$C:$j:$ZB:$(dirname "$j")/*" "$@"; }
echo "== members"; "$J" tools/CompatScan.java "$C" "$old"
echo "== hooks"; run "$old" pzbutter.WeaveCheck 2>&1 | grep -aE '\[!\]|weave problems|unbound|NoClassDef|WeaveCheck ok' | sort -u
echo "== rewrites"; run "$old" pzbutter.RewriteFit "$old" > "$W/old" 2> "$W/err" || tail -5 "$W/err"; run "$now" pzbutter.RewriteFit "$now" > "$W/now" 2> "$W/err" || tail -5 "$W/err"
comm -23 <(sort "$W/old") <(sort "$W/now"); echo "$(wc -l < "$W/old") do not fit here, $(wc -l < "$W/now") do not fit the installed game"
