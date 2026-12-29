#!/usr/bin/env bash
# Build PZButter.jar and the mod folder into build/. --install copies the mod into ~/Zomboid/mods/PZButter.
# --quick skips every test and check (compile, guard weave, jar, sign): for trying a change, not for committing it.
# --dev ships the full jar (developer and harness code included, the tests' own tree); without it the jar is the lean user build:
# tools/devsplit.py strips what tools/dev-manifest.txt names, the stripped tree is compiled and guard-woven again, and that is what ships (C-346).
# The tests run on the tree that ships, as on GitHub; --dev tests the full tree (run it before a push), --both tests the two.
set -euo pipefail
QUICK=0 INSTALL=0 DEV=0 BOTH=0
for a in "$@"; do
    case "$a" in
        --quick) QUICK=1 ;;
        --install) INSTALL=1 ;;
        --dev) DEV=1 ;;
        --both) BOTH=1 ;;
        test) ;;   # the default already tests
        *) echo "usage: build.sh [--quick] [--dev | --both] [--install]" >&2; exit 2 ;;
    esac
done
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
export PZ_GAME="${PZ_GAME:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/tools/pzdir.py")}"   # Windows layout: the jars sit in the game root
HERE="$(cd "$(dirname "$0")" && pwd)"
B="$HERE/build"
ZB_JAR="${ZB_JAR:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/tools/pzdir.py" zb)}"   # next to the game jar, or in the Steam root (Linux layout)
export ZB_JAR
export PZ_WORKSHOP="${PZ_WORKSHOP:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/tools/pzdir.py" workshop 2>/dev/null || true)}"   # the test JVMs have their own home: tests against installed mods (VpJar) look here
CP="$PZ_GAME/projectzomboid.jar:$ZB_JAR${PZ_EXTRA_CP:+:$PZ_EXTRA_CP}"   # PZ_EXTRA_CP: more game jars (CI)

# Plan 23: one owner for the console prefix
if grep -rn '"\[PZButter\]' "$HERE/src" --include='*.java' | grep -v '/Log.java:'; then echo "use Log" >&2; exit 1; fi
if grep -rn '"Zomboid/' "$HERE/src" --include='*.java' | grep -v '/Dirs.java:'; then echo "use Dirs" >&2; exit 1; fi
rm -rf "$B/classes" "$B/test-classes" "$B/mod"
# pz-horde port: the horde code compiles against a widened stub jar (every member public, tools/HordeStub.java)
# and touches those members at runtime through HordeOpen, which FastTransform applies at first class definition.
"$JDK/bin/java" "$HERE/tools/HordeStub.java" stub "$PZ_GAME/projectzomboid.jar" "$B/pz-open.jar"
mapfile -t SRC < <(find "$HERE/src" -name '*.java')
"$JDK/bin/javac" --release 25 -cp "$B/pz-open.jar:$ZB_JAR" -d "$B/classes" "${SRC[@]}"
"$JDK/bin/java" "$HERE/tools/HordeStub.java" open "$PZ_GAME/projectzomboid.jar" "$B/classes" "$B/classes/pzbutter/horde-open.txt"
WOVEN=("$B/classes")
mkdir -p "$B/classes/pzbutter"
cp "$HERE"/src/pzbutter/workers-*.txt "$B/classes/pzbutter/"
cp "$HERE"/src/pzbutter/census-*.txt "$B/classes/pzbutter/"
cp "$HERE"/src/pzbutter/*.comp "$B/classes/pzbutter/"
cp "$HERE"/mod/PZButter/42/media/pzbutter/lua-rules.txt "$B/classes/pzbutter/"
if (( ! QUICK )); then
"$JDK/bin/javac" --release 25 -cp "$B/classes:$CP" -d "$B/test-classes" $(find "$HERE/test" -name '*.java')
cp -r "$B/classes/." "$B/test-classes/"   # sources compile once; tests only add to them
WOVEN+=("$B/test-classes")
fi
# Plan 38b D2: @Guarded methods get their guard check and catch-all woven in, in both outputs (tests run what ships)
"$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "${WOVEN[@]}"
echo "[build] compile and guard weave: ${SECONDS}s"
if (( ! QUICK )); then   # every key, for the strip below and the Python tools
    "$JDK/bin/java" -Duser.home="$B/no-home" -cp "$B/test-classes:$CP" pzbutter.Dump keys > "$B/keys.tsv"
fi
JARCLASSES="$B/classes"
if (( ! DEV )); then
    # C-346: the lean tree. What ships is the stripped tree, compiled and guard-woven on its own.
    t=$SECONDS
    rm -rf "$B/lean-classes"
    python3 "$HERE/tools/devsplit.py" "$HERE/src" "$B/lean-src" "$B/keys.tsv"
    mapfile -t LSRC < <(find "$B/lean-src" -name '*.java')
    "$JDK/bin/javac" --release 25 -cp "$B/pz-open.jar:$ZB_JAR" -d "$B/lean-classes" "${LSRC[@]}"
    "$JDK/bin/java" "$HERE/tools/HordeStub.java" open "$PZ_GAME/projectzomboid.jar" "$B/lean-classes" "$B/lean-classes/pzbutter/horde-open.txt"
    cp "$HERE"/src/pzbutter/workers-*.txt "$HERE"/src/pzbutter/*.comp "$B/lean-classes/pzbutter/"
    cp "$HERE/mod/PZButter/42/media/pzbutter/lua-rules.txt" "$B/lean-classes/pzbutter/"
    "$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "$B/lean-classes"
    JARCLASSES="$B/lean-classes"
    echo "[build] lean tree compile and guard weave: $((SECONDS - t))s"
fi
if (( QUICK )); then echo "quick build: tests and checks skipped"; else
"$JDK/bin/java" "$HERE/tools/Footprints.java" --selftest   # Plan 38b F1 (the full table: tools/footprints.sh, offline)
mkdir -p "$B/test-classes/pzbutter/golden" && cp "$HERE"/test/pzbutter/golden/* "$B/test-classes/pzbutter/golden/"
# tests get their own home: SceneDriver/DevMarks tests wrote 21 world.ready marks into a live run's ~/Zomboid/pzbutter/marks.out
TEST_TMP="${TMPDIR:-/tmp}/pzbutter-build.$$"   # all lowercase, not mktemp: BootDirPatchesTest looks up lowercased paths
mkdir -m 700 "$TEST_TMP"; trap 'rm -rf "$TEST_TMP"' EXIT   # trap only after mkdir succeeds: never delete a folder this run did not make
export TMPDIR="$TEST_TMP"   # python and shell tests; java ignores TMPDIR, so each run below sets java.io.tmpdir
# The independent test phases run at the same time (SelfTest, the game-jar weave check, and the light checks), each with its own
# home and temp folder; their output is printed in a fixed order afterwards. A phase's time is its last line: "[build] <name>: Ns".
JOBS="$TEST_TMP/jobs"; mkdir "$JOBS"
JOB_NAMES=() JOB_PIDS=()
tj() { "$JDK/bin/java" -Duser.home="$TEST_TMP/$JOB/home" -Djava.io.tmpdir="$TEST_TMP/$JOB/tmp" "$@"; }   # test JVM of the running job
job() {   # job <name> <function> [args]: names are lowercase (BootDirPatchesTest looks up lowercased paths)
    local n="$1" f="$2"; shift 2
    mkdir -p "$TEST_TMP/$n/home" "$TEST_TMP/$n/tmp"
    ( JOB="$n"; export TMPDIR="$TEST_TMP/$n/tmp"; SECONDS=0; rc=0; "$f" "$@" || rc=$?; echo "[build] $n: ${SECONDS}s"; exit $rc ) >"$JOBS/$n.log" 2>&1 &
    JOB_NAMES+=("$n") JOB_PIDS+=($!)
}
# the tests of one tree: <its test classes> [--lean]
job_selftest() { local c="$1"; shift; tj -ea -Dpz.game="$PZ_GAME" -cp "$c:$CP" pzbutter.SelfTest --skip-heavy --keep-going "$@"; }
job_heavy() { local c="$1"; shift; tj -ea -Dpz.game="$PZ_GAME" -cp "$c:$CP" pzbutter.SelfTest "$@"; }   # SelfTest.HEAVY: the slow classes, one JVM each
# every hook woven by the real ZombieBuddy onto the game jar (own JVM: it rewrites loaded game classes)
job_weavecheck() { tj -ea -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading -cp "$1:$CP" pzbutter.WeaveCheck; }
tree_jobs() {   # tree_jobs <name prefix> <its test classes> [--lean]
    local p="$1" c="$2" t; shift 2
    job "${p}selftest" job_selftest "$c" "$@"
    for t in $HEAVY_LIST; do job "${p}selftest-${t,,}" job_heavy "$c" "$t" "$@"; done
    job "${p}weavecheck" job_weavecheck "$c"
}
fail=0
finish_jobs() {   # waits for the running jobs and prints their output in order
    local i
    for i in "${!JOB_NAMES[@]}"; do
        wait "${JOB_PIDS[$i]}" || fail=1
        cat "$JOBS/${JOB_NAMES[$i]}.log"
    done
    JOB_NAMES=() JOB_PIDS=()
}
job_light() {
    "$HERE"/tools/test_lua.sh || return 1
    "$HERE"/tools/test_casefs.sh || return 1
    # the Python tools read these and keys.tsv, never Java source: the coordination tables' sides, the patch targets
    tj -cp "$B/test-classes:$CP" pzbutter.Dump coord > "$B/coord-sides.tsv" || return 1
    tj -cp "$B/test-classes:$CP" pzbutter.Dump targets > "$B/targets.tsv" || return 1
    python3 -m unittest discover -s "$HERE/tools" -p 'test_*.py' || return 1
    python3 "$HERE/tools/check_arm.py" || return 1
    (cd "$HERE" && tj -cp "$B/test-classes:$CP" pzbutter.Dump settings --check) || { echo "SETTINGS.md is out of date: run tools/settings_md.sh" >&2; return 1; }
    # fix mods (Plan 17): every mod/PZButter_<Target>, shipped or not, must pass the package rules
    local fm=() inst=() ws="${PZ_GAME%/common/*}/workshop/content/108600"   # full-file overrides are checked against the installed targets (Plan 18 B-D8-9)
    mapfile -t fm < <(find "$HERE/mod" -mindepth 1 -maxdepth 1 -type d -name 'PZButter_*' | sort)
    [[ -d "$ws" ]] && inst=(--install "$ws")
    (( ${#fm[@]} == 0 )) || python3 "$HERE/tools/fixmods.py" "${inst[@]}" "${fm[@]}" || return 1
    "$HERE"/tools/test_workshop.sh
}
mkdir -p "$TEST_TMP/list/home" "$TEST_TMP/list/tmp"; JOB=list
HEAVY_LIST=$(tj -ea -cp "$B/test-classes:$CP" pzbutter.SelfTest --heavy); [[ -n "$HEAVY_LIST" ]] || { echo "SelfTest --heavy printed no names" >&2; exit 1; }
job light job_light
if (( ! DEV )); then   # what players get: the test classes without the full tree's classes, then the lean ones
    rm -rf "$B/lean-test"; cp -r "$B/test-classes" "$B/lean-test"
    (cd "$B/classes" && find . -type f -print0) | (cd "$B/lean-test" && xargs -0 rm -f)
    cp -r "$B/lean-classes/." "$B/lean-test/"
    tree_jobs lean- "$B/lean-test" --lean
    (( ! BOTH )) || finish_jobs   # one tree after the other: each fills the memory
fi
if (( DEV || BOTH )); then tree_jobs "" "$B/test-classes"; fi
finish_jobs
(( fail == 0 )) || { echo "build: a test phase failed (see above)" >&2; exit 1; }
[[ -d "${PZ_GAME%/common/*}/workshop/content/108600/3809306528" ]] && { t=$SECONDS; "$HERE"/tools/addon_weave.sh; echo "[build] addon_weave: $((SECONDS - t))s"; }
fi

echo "[build] all tests and checks done at ${SECONDS}s"
# Linux native: the case-insensitive file name shim (C-319), used with LD_PRELOAD (docs: tools/native/casefs.c); not part of the mod
if [[ "$(uname -s)" == Linux ]] && command -v gcc >/dev/null 2>&1; then
    mkdir -p "$B/native" && gcc -shared -fPIC -O2 -o "$B/native/casefs.so" "$HERE/tools/native/casefs.c" && echo "built $B/native/casefs.so"
fi
(( ! DEV )) || python3 "$HERE/tools/devsplit.py" "$HERE/src" "$B/lean-src" "$B/keys.tsv"   # a DEV key missing in the manifest fails here too, not first in the release build
echo "$( ((DEV)) && echo dev || echo lean )" > "$B/build-kind"
printf 'ZB-Preload: true\n' > "$B/MANIFEST.MF"
"$JDK/bin/jar" --create --file "$B/PZButter.jar" --manifest "$B/MANIFEST.MF" -C "$JARCLASSES" .
for c in Dirs Log; do "$JDK/bin/jar" tf "$B/PZButter.jar" | grep -qx "pzbutter/$c.class" || { echo "PZButter.jar lacks $c (Preload needs it)" >&2; exit 1; }; done
cp -r "$HERE/mod" "$B/mod"
# fix-mod advice is inlined into game classes: anything non-public it touches is an IllegalAccessError in game (2026-11-27)
mapfile -t FIXJARS < <(find "$B/mod" -path '*/PZButter_*' -name '*.jar' | sort)
(( QUICK || ${#FIXJARS[@]} == 0 )) || python3 "$HERE/tools/advice_access.py" "${FIXJARS[@]}"
mkdir -p "$B/mod/PZButter/42/media/java/common"
cp "$B/PZButter.jar" "$B/mod/PZButter/42/media/java/common/"
# ZombieBuddy signature (.zbs beside every jar in the build, unshipped fix mods included): ZB preloads only signed jars of trusted authors. Key and SteamID stay outside the repo.
ZBS_KEY="${PZB_ZBS_KEY:-$HOME/.config/pz-butter/zbs-ed25519.key}"
ZBS_ID="${PZB_ZBS_STEAMID:-$(cat "$HOME/.config/pz-butter/zbs-steamid" 2>/dev/null || true)}"   # set -e: a missing file must not end the build (CI has no key)
if [[ -f "$ZBS_KEY" && -n "$ZBS_ID" ]]; then
    while IFS= read -r jar; do
        "$JDK/bin/java" -cp "$ZB_JAR" "$HERE/tools/ZbsSign.java" sign "$ZBS_KEY" "$ZBS_ID" "$jar"
    done < <(find "$B/mod" -name '*.jar' | sort)
else
    echo "unsigned (no $ZBS_KEY or SteamID): ZombieBuddy will not preload any JAR in this build"
fi
echo "built $B/PZButter.jar"

if (( INSTALL )); then
    # a killed test's restore would put the old mods back over this build, and so would a running queue when it ends
    python3 "$HERE/tools/swap.py" recover "$HOME/Zomboid/mods/PZButter" || { echo "not installed" >&2; exit 1; }
    DEST="$HOME/Zomboid/mods/PZButter"
    if [[ -e "$DEST" && ! -e "$DEST/.pzbutter-build" ]]; then
        echo "$DEST exists and was not installed by build.sh; not touching it" >&2; exit 1
    fi
    rm -rf "$DEST"
    cp -r "$B/mod/PZButter" "$DEST"
    cp "$B/build-kind" "$DEST/.pzbutter-build"   # lean or dev
    echo "installed $DEST ($(cat "$B/build-kind") build)"
    # fix mods go beside it; enabling one in the game is its switch (mod/UNSHIPPED ones stay out)
    while IFS= read -r fm; do
        FDEST="$HOME/Zomboid/mods/$(basename "$fm")"
        if [[ -e "$FDEST" && ! -e "$FDEST/.pzbutter-build" ]]; then
            echo "$FDEST exists and was not installed by build.sh; not touching it" >&2; exit 1
        fi
        rm -rf "$FDEST"
        cp -r "$B/mod/$(basename "$fm")" "$FDEST"
        rm -rf "$FDEST/tools" "$FDEST/upstream"
        touch "$FDEST/.pzbutter-build"
        echo "installed $FDEST"
    done < <(python3 "$HERE/tools/fixmods.py" --shipped "$HERE/mod")
fi
