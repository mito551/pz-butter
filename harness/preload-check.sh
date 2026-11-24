#!/usr/bin/env bash
# Headless ZombieBuddy preload check on the real build/mod/PZButter/42 and the real worker list. Three runs:
# frameThreads=4 -> ACTIVE with every marker; frameThreads=0 -> OFF, no marker; an AOT cache (recorded, then used) -> ACTIVE with every marker.
# Never starts the game; the scratch user.home keeps ~/Zomboid and ~/.zombie_buddy untouched.
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-/home/mitori/Sonic/SteamLibrary/steamapps/common/ProjectZomboid}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
MOD="$HERE/build/mod/PZButter/42"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T/zb" "$T/home/Zomboid" "$T/cls"

"$JDK/bin/javac" --release 25 -cp "$MOD/media/java/common/PZButter.jar" -d "$T/cls" "$HERE/test/pzbutter/PreloadProbe.java"
"$JDK/bin/jar" --create --file "$T/probe.jar" -C "$T/cls" .   # a jar: a directory on the classpath stops an AOT cache dump
cat > "$T/zb/config.json" <<J
{"preload_mods":{"PZButter":{"infPath":"$MOD/mod.info","jarPath":"$MOD/media/java/common/PZButter.jar"}}}
J

fail() { echo "preload check FAILED: $1" >&2; echo "$OUT" >&2; exit 1; }

run() {   # run <frameThreads> <expect state> <expect reason> <expect markers: all|none> [jvm args...]
    local ft="$1" st="$2" why="$3" mk="$4"; shift 4
    printf 'enabled=true\nluaWorkerGate=true\nframeThreads=%s\n' "$ft" > "$T/home/Zomboid/PZButter.properties"
    OUT="$("$JDK/bin/java" "$@" -Duser.home="$T/home" \
        -javaagent:"$PZ_GAME/ZombieBuddy.jar=policy=allow-all,allow_unsigned_mods=true,config_dir=$T/zb" \
        -cp "$T/probe.jar:$PZ_GAME/projectzomboid.jar" pzbutter.PreloadProbe 2>&1)" || fail "run frameThreads=$ft: probe exited non-zero"
    grep -qx "state=$st" <<<"$OUT" || fail "run frameThreads=$ft: state is not $st"
    grep -qx "reason=$why" <<<"$OUT" || fail "run frameThreads=$ft: reason is not '$why'"
    local m; m="$(sed -n 's/^markers=//p' <<<"$OUT")"
    if [[ "$mk" == all ]]; then [[ "${m%/*}" == "${m#*/}" && "${m#*/}" -gt 0 ]] || fail "run frameThreads=$ft: markers $m, want all"
    else [[ "${m%/*}" == 0 ]] || fail "run frameThreads=$ft: markers $m, want none"; fi
    echo "run frameThreads=$ft $*: $st ${why:+($why)} markers=$m"
}

run 4 ACTIVE "" all
run 0 OFF "frameThreads=0" none
# aotCache's launcher form: record without AOT class linking, then use. The preload must still rewrite every listed class.
AX=--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED
run 4 ACTIVE "" all "$AX" -XX:AOTCacheOutput="$T/c.aot" -XX:-AOTClassLinking
[[ -s "$T/c.aot" ]] || fail "record run wrote no cache"
run 4 ACTIVE "" all "$AX" -XX:AOTCache="$T/c.aot"
grep -qx "archive=true" <<<"$OUT" || fail "use run: the JVM did not use the cache"
run 0 OFF "frameThreads=0" none -Dpzprobe.fail=1   # forced throw after addTransformer
grep -qx "fail.state=OFF" <<<"$OUT" || fail "forced throw: state is not OFF"
grep -qx "fail.reason=premain: java.lang.ClassNotFoundException: no.such.Missing" <<<"$OUT" || fail "forced throw: wrong reason"
grep -qx "fail.marker=false" <<<"$OUT" || fail "forced throw: a listed class loaded afterwards carries the marker (transformer left registered)"

# devCensus run: install the census even with no worker pool (frameThreads=0).
printf 'enabled=true\nluaWorkerGate=true\ndevCensus=true\nframeThreads=0\n' > "$T/home/Zomboid/PZButter.properties"
OUT="$("$JDK/bin/java" "$@" -Duser.home="$T/home" \
    -javaagent:"$PZ_GAME/ZombieBuddy.jar=policy=allow-all,allow_unsigned_mods=true,config_dir=$T/zb" \
    -cp "$T/probe.jar:$PZ_GAME/projectzomboid.jar" pzbutter.PreloadProbe 2>&1)" || fail "run devCensus: probe exited non-zero"
censusLine="$(sed -n 's/^census=//p' <<<"$OUT")"
[[ "$censusLine" == "on ("* ]] || fail "run devCensus: census status is not on: $censusLine"
classes="$(sed -E 's/^on \([0-9]+ sites, ([0-9]+) classes, [0-9]+ missed\)$/\1/' <<<"$censusLine")"
missed="$(sed -E 's/^on \([0-9]+ sites, [0-9]+ classes, ([0-9]+) missed\)$/\1/' <<<"$censusLine")"
[[ "$classes" =~ ^[0-9]+$ && "$missed" =~ ^[0-9]+$ ]] || fail "run devCensus: cannot parse classes/missed from: $censusLine"
[[ $((missed * 100)) -lt $((classes * 5)) ]] || fail "run devCensus: missed $missed >= 5% of $classes classes"
echo "run devCensus: on (missed=$missed / classes=$classes)"

echo "preload ok"
