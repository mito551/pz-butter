#!/usr/bin/env bash
# PZ Butter: one measurement run.
set -u

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
TOOLS="$SCRIPT_DIR"
# shellcheck source=tools/runlib.sh
source "$TOOLS/runlib.sh"
PZ_DIR="${PZ_DIR:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py" root)}"
PROTON=0
if pz_detect_proton; then PROTON=1; Z="${Z:-$(pz_prefix_z)}"; fi
Z="${Z:-$HOME/Zomboid}"

SCENE=""
LIST=""
SAVE=""
PROPS=""
PERF=0
MANGO=0
APITRACE=0
RENDERER="nvidia"
JFR_PERIOD=10
OUT="${HOME}/Zomboid/pzbutter-runs"
DRY=0
TIMEOUT=""
TIMEOUT_SET=0
FPS="uncapped"
INI_EDITS=""   # --ini "key=value ...": more options.ini edits for this run (puddles on for a puddle check); restored by the trap like --fps
JVM_EXTRA=""
ADD_MODS=()
GHOST_MODS=()   # --add-ghost-mod: an id with no folder, to test what the game does with a missing mod (R-261)
NOJFR=0
REMOVE_MODS=()

while [[ $# -gt 0 ]]; do
    case "$1" in
        --scene) SCENE="$2"; shift 2 ;;
        --list) LIST="$2"; shift 2 ;;
        --save) SAVE="$2"; shift 2 ;;
        --props) PROPS="$2"; shift 2 ;;
        --perf) PERF=1; shift ;;
        --mangohud) MANGO=1; shift ;;
        --apitrace) APITRACE=1; shift ;;
        --renderer) RENDERER="$2"; shift 2 ;;
        --jfr-period) JFR_PERIOD="$2"; shift 2 ;;
        --out) OUT="$2"; shift 2 ;;
        --dry-run) DRY=1; shift ;;
        --fps) FPS="$2"; shift 2 ;;
        --ini) INI_EDITS="$2"; shift 2 ;;
        --timeout) TIMEOUT="$2"; TIMEOUT_SET=1; shift 2 ;;
        --jvm) JVM_EXTRA="${JVM_EXTRA:+$JVM_EXTRA }$2"; shift 2 ;;   # repeatable: values are appended
        --no-jfr) NOJFR=1; shift ;;
        --add-mod) ADD_MODS+=("$2"); shift 2 ;;
        --add-ghost-mod) GHOST_MODS+=("$2"); shift 2 ;;
        --remove-mod) REMOVE_MODS+=("$2"); shift 2 ;;
        *) echo "unknown arg: $1"; exit 2 ;;
    esac
done

if [[ -z "$SCENE" || -z "$LIST" || -z "$SAVE" ]]; then
    echo "usage: run.sh --scene NAME --list bare|full|save --save MODE/SAVE [--props \"k=v ...\"] [--add-ghost-mod ID] [--perf] [--mangohud] [--apitrace] [--renderer nvidia|zink] [--jfr-period MS] [--out DIR] [--fps uncapped|N|vsync] [--ini "key=value ..."] [--dry-run] [--timeout SEC] [--jvm \"...\"] [--add-mod ID]... [--remove-mod ID]..."; exit 2
fi
if [[ "$LIST" != "bare" && "$LIST" != "full" && "$LIST" != "save" ]]; then echo "list must be bare, full or save"; exit 2; fi

case "$FPS" in uncapped|vsync) ;; *[!0-9]*|"") echo "--fps must be uncapped, vsync or a number"; exit 2 ;; *) ;; esac

case "$FPS" in
    # The game's loadOptions turns uncappedFPS=true into a 60 fps cap, so "uncapped" is its highest cap, 244.
    uncapped) FPS_EDITS="frameRate=244 uncappedFPS=false vsync=false" ;;
    vsync) FPS_EDITS="uncappedFPS=false vsync=true" ;;
    *) FPS_EDITS="frameRate=$FPS uncappedFPS=false vsync=false" ;;
esac
FPS_EDITS="$FPS_EDITS${INI_EDITS:+ $INI_EDITS}"
echo "[fps] options.ini: $FPS_EDITS"

# scene presets
case "$SCENE" in
    S2) SCENE_PROPS="devScene=stand devSceneSettleSec=0 devSceneSec=20" ;;
    S3) SCENE_PROPS="devScene=stand devSceneSec=60" ;;
    S4) SCENE_PROPS="devScene=walk devSceneSec=90" ;;
    S5) SCENE_PROPS="devScene=drive devSceneSec=60 devDriveKmh=120" ;;
    S6) SCENE_PROPS="devScene=stand devPopulation=200 devSceneSec=60" ;;
    S7) SCENE_PROPS="devScene=off devMark=true" ;;
    S8) SCENE_PROPS="devScene=walk devSceneSec=60 devWeather=storm devHour=22" ;;
    S9) SCENE_PROPS="devScene=ui devSceneSec=60" ;;
    S10) SCENE_PROPS="devScene=map devSceneSec=60" ;;
    *) echo "unknown scene: $SCENE"; exit 2 ;;
esac

if (( PERF == 1 )) && [[ $SCENE == S7 ]]; then echo "--perf is incompatible with S7"; exit 2; fi
if (( MANGO == 1 )); then
    command -v mangohud >/dev/null 2>&1 || die "mangohud is not on PATH"
fi
if (( APITRACE == 1 )); then
    if ! command -v apitrace >/dev/null 2>&1; then
        if (( DRY )); then echo "[apitrace] not on PATH (would refuse in real run)"; else die "apitrace is not on PATH (dnf install apitrace)"; fi
    fi
fi
if [[ "$RENDERER" != "nvidia" && "$RENDERER" != "zink" ]]; then echo "renderer must be nvidia or zink"; exit 2; fi

MESA_VER="$(rpm -q mesa-dri-drivers 2>/dev/null || true)"
NVIDIA_VER="$(nvidia-smi --query-gpu=driver_version --format=csv,noheader 2>/dev/null | head -1 || true)"
if [[ "$RENDERER" == "zink" ]]; then
    export __GLX_VENDOR_LIBRARY_NAME=mesa
    export MESA_LOADER_DRIVER_OVERRIDE=zink
    echo "[renderer] zink: __GLX_VENDOR_LIBRARY_NAME=mesa MESA_LOADER_DRIVER_OVERRIDE=zink"
    echo "[renderer] mesa=${MESA_VER:-unknown} nvidia=${NVIDIA_VER:-unknown}"
fi

MODE="${SAVE%%/*}"
SAVE_NAME="${SAVE#*/}"
if [[ -z "$MODE" || -z "$SAVE_NAME" || "$MODE" == "$SAVE" ]]; then echo "save must be MODE/SAVE"; exit 2; fi
SRC_SAVE="$Z/Saves/$MODE/$SAVE_NAME"
[[ -n $MODE && -n $SAVE_NAME && -d $SRC_SAVE ]] || die "no save at $SRC_SAVE (--save MODE/SAVE)"

# build checks (before step 3)
BUILD_MOD="$REPO_ROOT/build/mod/PZButter"
BUILD_JAR="$BUILD_MOD/42/media/java/common/PZButter.jar"
INSTALLED_JAR="$Z/mods/PZButter/42/media/java/common/PZButter.jar"
echo "[build] signed-build check"
if ! find "$BUILD_MOD" -name '*.zbs' -print -quit 2>/dev/null | grep -q .; then
    if (( DRY )); then echo "[build] signed-build check: FAIL"; fi
    die "build is not signed or missing"
fi
if (( DRY )); then echo "[build] signed-build check: OK"; fi
# 2026-11-26 G0 ran an old jar: build == installed says nothing about the checked-out source
echo "[build] stale-build check"
NEWER="$(find "$REPO_ROOT/src" "$REPO_ROOT/mod/PZButter" -type f -newer "$BUILD_JAR" -print -quit 2>/dev/null || true)"
if [[ -n "$NEWER" ]]; then
    if (( DRY )); then echo "[build] stale-build check: FAIL ($NEWER)"; fi
    die "build is older than the source ($NEWER): run ./build.sh and install it"
fi
if (( DRY )); then echo "[build] stale-build check: OK"; fi
echo "[build] jar-equality check"
BUILD_SHA=""; INSTALLED_SHA=""
[[ -f "$BUILD_JAR" ]] && BUILD_SHA="$(sha256sum "$BUILD_JAR" | awk '{print $1}')"
[[ -f "$INSTALLED_JAR" ]] && INSTALLED_SHA="$(sha256sum "$INSTALLED_JAR" | awk '{print $1}')"
if [[ -z "$BUILD_SHA" || "$BUILD_SHA" != "$INSTALLED_SHA" ]]; then
    if (( DRY )); then echo "[build] jar-equality check: FAIL (build=${BUILD_SHA:-<missing>} installed=${INSTALLED_SHA:-<missing>})"; fi
    die "install this build and start the game once (approve it in ZombieBuddy): cp -a $BUILD_MOD $Z/mods/PZButter"
fi
if (( DRY )); then echo "[build] jar-equality check: OK"; fi

# step 1
echo "[step1] checking game process"
if pz_pids >/dev/null 2>&1; then
    if (( DRY )); then echo "[step1] a game process is running (would refuse in real run)"; else echo "refusing: a game process is running"; exit 1; fi
fi
# the launcher JSON sets -Dzomboid.steam=1: without Steam the game quits at once (SteamAPI_Init failed), whatever the list
if ! pgrep -x steam >/dev/null 2>&1; then
    if (( DRY )); then echo "[step1] steam not running (would refuse in real run)"; else echo "refusing: steam is not running"; exit 1; fi
fi
MEM_START_TS="$(date '+%Y-%m-%d %H:%M:%S')"   # the host-OOM report counts kills from here
echo "[step1] ok"

RUN_STAMP="$(date +%Y-%m-%d_%H%M%S)"
OUT="$(realpath -m -- "$OUT")"   # the launch cds into $Z
RUN_BASE="${OUT%/}/${RUN_STAMP}-${SCENE}-${LIST}"
RUN_DIR="$RUN_BASE"
_run_n=2
while [[ -e "$RUN_DIR" ]]; do
    RUN_DIR="${RUN_BASE}-${_run_n}"
    _run_n=$((_run_n + 1))
done
mkdir -p "$RUN_DIR" || die "cannot create run dir $RUN_DIR"
# C-332: a launch on a swapping or memory-short machine measures nothing. MEMGATE=0 skips the check.
if (( ! DRY )) && [[ "${MEMGATE:-1}" != 0 ]]; then
    bash "$(dirname "${BASH_SOURCE[0]}")/memgate.sh" "$RUN_DIR/memgate.log" || die "memory gate: machine not quiet (see $RUN_DIR/memgate.log)"
fi
SYSMON_PID=""
PERF_PID=""
RESTORE_RC=0
_CLEANED=0
BENCH_CREATED=0
GAME_STARTED=0
TIMED_OUT=0
GAME_PID_ACTUAL=""

cleanup() {
    [[ "$_CLEANED" -eq 0 ]] || return 0
    _CLEANED=1
    if [[ -n "$SYSMON_PID" ]] && kill -0 "$SYSMON_PID" 2>/dev/null; then kill "$SYSMON_PID" 2>/dev/null; wait "$SYSMON_PID" 2>/dev/null; fi
    if [[ -n "$PERF_PID" ]] && kill -0 "$PERF_PID" 2>/dev/null; then kill "$PERF_PID" 2>/dev/null; wait "$PERF_PID" 2>/dev/null; fi
    if [[ "$GAME_STARTED" -eq 1 && -n "$GAME_PID_ACTUAL" ]] && kill -0 "$GAME_PID_ACTUAL" 2>/dev/null; then kill "$GAME_PID_ACTUAL" 2>/dev/null; fi
    if [[ "$BENCH_CREATED" -eq 1 && -n "${BENCH_SAVE:-}" ]]; then
        case "$BENCH_SAVE" in
            */pzbutter-bench-*) rm -rf "$BENCH_SAVE" "$BENCH_LOD"; echo "[trap] removed bench copy" ;;
        esac
    fi
    swap end --owner $$ || RESTORE_RC=5
    # host OOM kills since the launch go into the run log (progress.txt readers grep for it)
    if [[ -n "${MEM_START_TS:-}" ]]; then
        _oom="$(journalctl -k --since "$MEM_START_TS" 2>/dev/null | grep -E 'Out of memory: Killed process' | sed -E 's/.*Killed process ([0-9]+) \(([^)]*)\).*/\2 (pid \1)/' | paste -sd, - || true)"
        [[ -z "$_oom" ]] || echo "[mem] HOST OOM KILL during this run: $_oom"
    fi
}
# exit 5: the run itself is good, but the user's files are not back (RESTORE FAILED above says what to do)
trap 'rc=$?; cleanup; exit $(( rc ? rc : RESTORE_RC ))' EXIT
trap 'cleanup; exit 130' INT TERM

# properties array
PROPS_ENTRIES=()
add_prop_entry() {
    if [[ "$1" != *=* ]]; then
        echo "invalid property entry '$1' (expected key=value)" >&2
        exit 1
    fi
    PROPS_ENTRIES+=("$1")
}
parse_props_string() {
    local s="$1" e
    for e in $s; do
        [[ -n "$e" ]] || continue
        add_prop_entry "$e"
    done
}
parse_props_string "enabled=true frameLog=true devAutoContinue=true devSceneQuit=true lowerCpuMode=0"   # lowerCpuMode defaults to 1 (sleeps while the window is behind or the game is paused): a run must not be throttled when its window loses focus
parse_props_string "$SCENE_PROPS"
if [[ -n "$PROPS" ]]; then parse_props_string "$PROPS"; fi
# C-199: since Plan 39 a role=part key follows its unit, a role=fix key is always on and a role=param line is dropped, so a line for any is ignored. A test that sets one
# would run with the feature on and look like a result: stop here. For a test: --jvm "-Dpzbutter.devOff=key1,key2" or "-Dpzbutter.devOn=key1,key2=value".
for e in "${PROPS_ENTRIES[@]}"; do
    k="${e%%=*}"
    role=$(grep -F "r.key(\"$k\"," "$REPO_ROOT/src/pzbutter/Keys.java" | grep -oE 'role=(part|fix|param)\b' | head -1); role=${role#role=}
    [[ -z "$role" ]] || die "--props $e is ignored: $k has role=$role (a part follows its unit, a fix is always on, a param line is dropped). For a test use --jvm \"-Dpzbutter.devOff=$k\" or \"-Dpzbutter.devOn=$k=VALUE\""
done
# nothing reads -Dpzbutter.KEY=value: three rain runs measured the defaults that way (2026-12-28)
for e in $JVM_EXTRA; do
    [[ "$e" =~ ^-Dpzbutter\.([A-Za-z0-9]+)=(.*)$ ]] || continue
    grep -qF "r.key(\"${BASH_REMATCH[1]}\"," "$REPO_ROOT/src/pzbutter/Keys.java" && die "--jvm $e has no effect. Use --jvm \"-Dpzbutter.devOn=${BASH_REMATCH[1]}=${BASH_REMATCH[2]}\" (several: comma between them)"
done

# a routes.txt line may carry a third field devTeleport=x,y,z (the route's own start square): added unless --props sets one,
# so a route does not depend on where the save spawns the player
route_start() {
    printf '%s\n' "${PROPS_ENTRIES[@]}" | grep -q '^devTeleport=' && return 0
    local tp
    tp="$(grep -v '^#' "$TOOLS/routes.txt" 2>/dev/null | grep -m1 "^[[:space:]]*$1[[:space:]]" | awk '{print $3}')"
    [[ "$tp" == devTeleport=* ]] && add_prop_entry "$tp"
    return 0
}

# walk scenes: S4/S8 take devRoute from tools/routes.txt when --props has none (explicit --props wins)
case "$SCENE" in
    S4|S8)
        if ! printf '%s\n' "${PROPS_ENTRIES[@]}" | grep -q '^devRoute='; then
            ROUTE_LINE="$(grep -v '^#' "$TOOLS/routes.txt" 2>/dev/null | grep -m1 "^[[:space:]]*$MODE/$SAVE_NAME[[:space:]]." | awk '{print $2}')"
            if [[ -z "$ROUTE_LINE" ]]; then
                echo "$SCENE requires --props devRoute=... (or a $MODE/$SAVE line in tools/routes.txt)"
                exit 2
            fi
            add_prop_entry "$ROUTE_LINE"
            route_start "$MODE/$SAVE_NAME"
        fi
        ;;
esac

# the drive scene takes its route from the ":S5" line of the same save when --props has none (optional: no line, no route)
if [[ "$SCENE" == S5 ]] && ! printf '%s\n' "${PROPS_ENTRIES[@]}" | grep -q '^devRoute='; then
    ROUTE_LINE="$(grep -v '^#' "$TOOLS/routes.txt" 2>/dev/null | grep -m1 "^[[:space:]]*$MODE/$SAVE_NAME:S5[[:space:]]" | awk '{print $2}')"
    if [[ -n "$ROUTE_LINE" ]]; then add_prop_entry "$ROUTE_LINE"; route_start "$MODE/$SAVE_NAME:S5"; fi
fi

PROPS_LINE="${PROPS_ENTRIES[*]}"

# default timeout (unless provided or S7)
if [[ -z "$TIMEOUT" && "$SCENE" != "S7" ]]; then
    settle_val=0; scene_val=0
    for e in "${PROPS_ENTRIES[@]}"; do
        case "$e" in
            devSceneSettleSec=*) settle_val="${e#*=}" ;;
            devSceneSec=*) scene_val="${e#*=}" ;;
        esac
    done
    TIMEOUT=$(( settle_val + scene_val + 300 ))
fi
if [[ -n "$TIMEOUT" ]]; then
    [[ "$TIMEOUT" =~ ^[0-9]+$ ]] || die "timeout must be an integer"
fi

# step 3: save the user's files (first recovers what a killed run left); the trap puts them back
SWAPPED=("$Z/mods/default.txt" "$Z/options.ini" "$Z/PZButter.properties" "$Z/latestSave.ini")
# The mod under test deletes the user's saved copy (woven.jar) and edits the launcher json: with a json that still names the jar their game does not start.
if (( PROTON )); then SWAPPED+=("$PZ_DIR/ProjectZomboid64.json"); elif [[ -z ${IN_QUEUE:-} ]]; then SWAPPED+=("$PZ_DIR/projectzomboid/ProjectZomboid64.json" "$Z/pzbutter/woven"); fi
if (( DRY )); then
    echo "[step3] + would save ${SWAPPED[*]} and $Z/Lua (dry-run: skipped)"
else
    # mod settings (ModOptions.ini, XEG_prefs, ThisIsYourLife gates ...) live in Lua/; the game rewrites them during a run
    swap begin --by run.sh --owner $$ --merge "$Z/Lua" "${SWAPPED[@]}" || die "the user's files are not saved; nothing was changed"
fi

START_TIME="$(date -Iseconds)"

# step 4 source save manifest + copy
BENCH_NAME="pzbutter-bench-${RUN_STAMP}"
BENCH_SAVE="$Z/Saves/$MODE/$BENCH_NAME"
BENCH_LOD="$Z/viewpoint-lod/${MODE}_$BENCH_NAME"   # Viewpoint keeps 16-19 MB of far view per world; 912 of these had piled up (4 GB)
echo "[step4] manifest write $SRC_SAVE"
if (( DRY )); then
    echo "+ manifest write $SRC_SAVE $RUN_DIR/source.manifest.json (dry-run: skipped)"
else
    manifest_write "$SRC_SAVE" "$RUN_DIR/source.manifest.json" || die "manifest write failed"
    cp -a "$SRC_SAVE" "$BENCH_SAVE" || die "save copy failed"
    BENCH_CREATED=1
    printf '%s\n%s\n' "$BENCH_NAME" "$MODE" > "$Z/latestSave.ini" || die "latestSave update failed"
fi

# step5 mod list
echo "[step5] mod list: $LIST"
if [[ "$LIST" == "bare" ]]; then
    if (( DRY )); then
        echo "+ write bare default.txt (dry-run: skipped)"
    else
        printf 'VERSION = 1,\n\nmods\n{\n    mod = ZombieBuddy,\n    mod = PZButter,\n}\n\nmaps\n{\n}\n' > "$Z/mods/default.txt" || die "mod list write failed"
    fi
elif [[ "$LIST" == "save" ]]; then
    # the list is the save's own: a per-target test save carries target + requirements + patch mod
    if (( DRY )); then
        echo "+ default.txt := $SRC_SAVE/mods.txt (dry-run: skipped)"
    else
        cp "$SRC_SAVE/mods.txt" "$Z/mods/default.txt" || die "mod list copy from the save failed"
    fi
else
    echo "[step5] leaving default.txt as the user has it"
fi
if (( ! DRY )); then
    cp "$Z/mods/default.txt" "$RUN_DIR/modlist.used.txt" || die "mod list copy failed"
fi

# I2 mods.txt compare
if [[ "$LIST" == "bare" ]]; then
    CHOSEN_IDS="PZButter,ZombieBuddy"
elif [[ "$LIST" == "save" ]]; then
    CHOSEN_IDS="$(mod_ids "$SRC_SAVE/mods.txt")"
else
    CHOSEN_IDS="$(mod_ids "$Z/mods/default.txt")"   # step 5 left it as the user has it
fi
if (( DRY )); then
    CMP_MODS_PATH="$SRC_SAVE/mods.txt"
else
    CMP_MODS_PATH="$BENCH_SAVE/mods.txt"
fi
BENCH_IDS="$(mod_ids "$CMP_MODS_PATH")"
echo "[I2] chosen mods: $CHOSEN_IDS"
echo "[I2] bench mods:  $BENCH_IDS"
if [[ "$CHOSEN_IDS" != "$BENCH_IDS" ]]; then
    echo "mod list mismatch:"
    echo "  chosen: $CHOSEN_IDS"
    echo "  bench:  $BENCH_IDS"
    die "save mod list does not match chosen list"
fi

# step 5b: A/B of a fix mod (Plan 17) is "list" against "list plus the fix mod" on the same save. After I2, so I2
# still compares the user's own list with the save. The trap restores default.txt; the bench copy is per run.
for m in "${ADD_MODS[@]}"; do
    # a Workshop mod (PZO's PZOptPreloader) lives under steamapps/workshop, not in Zomboid/mods
    [[ -d "$Z/mods/$m" ]] || compgen -G "$PZ_DIR/../../workshop/content/108600/*/mods/$m" >/dev/null \
        || python3 -c 'import sys; sys.path.insert(0, sys.argv[1]); import modlist; sys.exit(0 if sys.argv[2] in modlist.installed() else 1)' "$(dirname "${BASH_SOURCE[0]}")" "$m" \
        || die "--add-mod $m: not installed in $Z/mods or the Workshop folder (./build.sh --install installs the fix mods)"
    if (( DRY )); then
        echo "+ add mod $m to $Z/mods/default.txt and $BENCH_SAVE/mods.txt (dry-run: skipped)"
    else
        add_mod "$Z/mods/default.txt" "$m" || die "--add-mod $m: default.txt edit failed"
        add_mod "$BENCH_SAVE/mods.txt" "$m" || die "--add-mod $m: bench mods.txt edit failed"
        echo "[step5b] added $m"
    fi
done
# R-261: a listed id that has no folder at all (the game must cope; nothing is checked here on purpose)
for m in "${GHOST_MODS[@]}"; do
    if (( DRY )); then
        echo "+ add ghost mod $m (no folder) to $Z/mods/default.txt and $BENCH_SAVE/mods.txt (dry-run: skipped)"
    else
        add_mod "$Z/mods/default.txt" "$m" || die "--add-ghost-mod $m: default.txt edit failed"
        add_mod "$BENCH_SAVE/mods.txt" "$m" || die "--add-ghost-mod $m: bench mods.txt edit failed"
        echo "[step5b] added ghost mod $m"
    fi
done
# its twin: an A/B of a local _Perf mod is "list without it" against "list with it"
for m in "${REMOVE_MODS[@]}"; do
    if (( DRY )); then
        echo "+ remove mod $m from $Z/mods/default.txt and $BENCH_SAVE/mods.txt (dry-run: skipped)"
    else
        remove_mod "$Z/mods/default.txt" "$m" || die "--remove-mod $m: default.txt edit failed"
        remove_mod "$BENCH_SAVE/mods.txt" "$m" || die "--remove-mod $m: bench mods.txt edit failed"
        echo "[step5b] removed $m"
    fi
done
if (( (${#ADD_MODS[@]} || ${#GHOST_MODS[@]} || ${#REMOVE_MODS[@]}) && ! DRY )); then cp "$Z/mods/default.txt" "$RUN_DIR/modlist.used.txt" || die "mod list copy failed"; fi
ADDED_MODS="$(IFS=,; echo "${ADD_MODS[*]}")"
REMOVED_MODS="$(IFS=,; echo "${REMOVE_MODS[*]}")"

# step6 properties
echo "[step6] write properties"
if (( DRY )); then
    echo "+ would write properties (dry-run: skipped)"
else
    printf '%s\n' "${PROPS_ENTRIES[@]}" > "$Z/PZButter.properties" || die "properties write failed"
fi
if (( ! DRY )); then
    cp "$Z/PZButter.properties" "$RUN_DIR/PZButter.properties" || die "properties copy failed"
fi

# step 6b: frame cap for this run (options.ini is saved in step 3 and restored by the trap)
if (( ! DRY )); then
    [[ -f "$Z/options.ini" ]] || die "no $Z/options.ini to edit (--fps)"
    pz_ini_set "$Z/options.ini" $FPS_EDITS || die "options.ini edit failed"
    cp "$Z/options.ini" "$RUN_DIR/options.used.ini" || die "options copy failed"
fi

# step7 jvm options
JFC="$RUN_DIR/game.jfc"
JDK_JFC="$(find "$PZ_DIR" -name profile.jfc 2>/dev/null | head -1)"
if [[ -z "$JDK_JFC" || ! -f "$JDK_JFC" ]]; then
    die "profile.jfc not found"
fi
if (( ! DRY )); then
    cp "$JDK_JFC" "$JFC" || die "jfc copy failed"
    python3 - "$JFC" "$JFR_PERIOD" <<'PY'
import re, sys
p, ms = sys.argv[1], sys.argv[2]
s = open(p).read()
ev = re.search(r'<event name="jdk\.ExecutionSample">.*?</event>', s, flags=re.S)
st = ev and re.search(r'(<setting name="period"[^>]*>)(.*?)(</setting>)', ev.group(0), flags=re.S)
if not st:
    print("profile.jfc: no jdk.ExecutionSample period setting", file=sys.stderr)
    sys.exit(1)
# a period that already equals the wanted one is fine: write the file either way
block = ev.group(0)[:st.start(2)] + ms + " ms" + ev.group(0)[st.end(2):]
s = s[:ev.start()] + block + s[ev.end():]
# Viewpoint times every UI element while its UiTime event is enabled (0.8 ms a frame, 3.3 ms with LuaJIT, CMP 2026-12-22): keep it off
s = s.replace("</configuration>", '  <event name="Viewpoint.UiTime"><setting name="enabled">false</setting></event>\n</configuration>')
open(p, "w").write(s)
PY
    if [[ $? -ne 0 ]]; then die "jfc period patch failed"; fi
else
    echo "+ would copy $JDK_JFC -> $JFC and set jdk.ExecutionSample period ${JFR_PERIOD}ms"
fi

JVM_STR="${JVM_EXTRA:+$JVM_EXTRA }-XX:StartFlightRecording=settings=$JFC,filename=$RUN_DIR/game.jfr,dumponexit=true -Xlog:gc*,safepoint:file=$RUN_DIR/gc.log:time,uptime,tags -XX:+UnlockDiagnosticVMOptions -XX:+DumpPerfMapAtExit"
LAUNCH_ENV=""
if (( MANGO )); then
    LAUNCH_ENV="MANGOHUD=1 "
fi
TRACE_PREFIX=""
if (( APITRACE )); then TRACE_PREFIX="apitrace trace --api=gl --output=$RUN_DIR/game.trace "; fi
if (( MANGO )); then
    LAUNCH_LINE="${TRACE_PREFIX}mangohud $PZ_DIR/projectzomboid.sh -javaagent:ZombieBuddy.jar $JVM_STR --"
else
    LAUNCH_LINE="${TRACE_PREFIX}$PZ_DIR/projectzomboid.sh -javaagent:ZombieBuddy.jar $JVM_STR --"
fi

if (( PROTON )); then
    (( MANGO || APITRACE || PERF )) && die "--mango, --apitrace and --perf are not supported on Proton yet"
    # Windows JVM: wine paths, no perf map (Linux only); the args go into ProjectZomboid64.json at launch
    JVM_STR="${JVM_EXTRA:+$JVM_EXTRA }-XX:StartFlightRecording=settings=$(pz_cpath "$JFC"),filename=$(pz_cpath "$RUN_DIR/game.jfr"),dumponexit=true -Xlog:gc*,safepoint:file=$(pz_winpath "$RUN_DIR/gc.log"):time,uptime,tags"
    # the process that writes an AOT cache at exit gets the same flags: a recording there would overwrite the run's
    if (( NOJFR )); then JVM_STR="${JVM_STR/-XX:StartFlightRecording=* -Xlog:gc/-Xlog:gc}"; fi
    LAUNCH_LINE="steam -applaunch 108600 (ProjectZomboid64.json vmArgs += $JVM_STR)"
fi
echo "[step7] jvm: $JVM_STR"

# ZombieBuddy jar hash
ZB_GAME_JAR="$PZ_DIR/projectzomboid/ZombieBuddy.jar"
(( PROTON )) && ZB_GAME_JAR="$PZ_DIR/ZombieBuddy.jar"
if [[ ! -f "$ZB_GAME_JAR" ]]; then
    if (( DRY )); then echo "[step7] warning: ZombieBuddy.jar not found at $ZB_GAME_JAR"; else die "ZombieBuddy.jar not found at $ZB_GAME_JAR"; fi
fi
PZ_REV="$(git -C "$REPO_ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)"
ZB_SHA=""
[[ -f "$ZB_GAME_JAR" ]] && ZB_SHA="$(sha256sum "$ZB_GAME_JAR" | awk '{print $1}')"

if (( DRY )); then
    echo "[step8] (dry-run) launch line:"
    echo "  $LAUNCH_LINE"
    echo "[step9] (dry-run) would wait for game exit and collect files"
    echo "[step10] (dry-run) would run manifest check and delete bench copy"
    TIMEOUT_VALUE="${TIMEOUT:-none}"
    cat > "$RUN_DIR/run.opts" <<EOF
scene=$SCENE
list=$LIST
save=$SAVE
props=$PROPS_LINE
chosen_mods=$CHOSEN_IDS
bench_mods=$BENCH_IDS
added_mods=$ADDED_MODS
removed_mods=$REMOVED_MODS
jvm=$JVM_STR
jvm_extra=$JVM_EXTRA
apitrace=$APITRACE
renderer=$RENDERER
mesa=$MESA_VER
nvidia=$NVIDIA_VER
timeout=$TIMEOUT_VALUE
launch=$LAUNCH_LINE
pz_rev=$PZ_REV
zombiebuddy_sha256=$ZB_SHA
start=$START_TIME
end=(dry-run)
EOF
    if [[ "$SCENE" == "S7" ]]; then WINDOW_HINT="w1"; else WINDOW_HINT="scene"; fi
    echo "[step12] profiling command:"
    echo "  python3 $TOOLS/frames.py $RUN_DIR/frames.out --marks $RUN_DIR/marks.out --window $WINDOW_HINT"
    END_TIME="$(date -Iseconds)"
    echo "dry run done: $RUN_DIR"
    exit 0
fi

# move marks aside before launch
if [[ -f "$Z/pzbutter/marks.out" ]]; then
    mv "$Z/pzbutter/marks.out" "$RUN_DIR/marks.out.prev" || die "marks move failed"
fi
# lua.out is appended forever (C-331: a run's copy held 20,800 lines from 2026-11-13 on): start every launch with an empty one
if [[ -f "$Z/pzbutter/lua.out" ]]; then
    mv "$Z/pzbutter/lua.out" "$RUN_DIR/lua.out.prev" || die "lua.out move failed"
fi

# step 8 launch
# A shell outside the desktop session (ssh, an agent) has no display: use the session's Xwayland :0.
if [[ -z ${DISPLAY:-} ]]; then
    export DISPLAY=:0
    for a in /run/user/$(id -u)/.mutter-Xwaylandauth.*; do [[ -f $a ]] && export XAUTHORITY=$a; done
fi
[[ -z ${PZB_HEADLESS:-} && -z ${WAYLAND_DISPLAY:-} && -S /run/user/$(id -u)/wayland-0 ]] && export WAYLAND_DISPLAY=wayland-0
# The game reads the clipboard at start (and ImGui later); a remote-desktop clipboard owner never answers
# and the game hangs. A local owner answers at once. This empties the clipboard.
[[ -z ${PZB_HEADLESS:-} ]] && command -v wl-copy >/dev/null 2>&1 && printf ' ' | timeout 5 wl-copy 2>/dev/null
# files the game leaves are copied only when this launch wrote them (a game that never starts leaves the last run's)
LAUNCH_MARK="$RUN_DIR/.launch"; touch "$LAUNCH_MARK"
echo "[step8] launching: $LAUNCH_LINE"
if (( MANGO )); then
    export MANGOHUD=1
    export MANGOHUD_CONFIG="output_folder=$RUN_DIR,autostart_log=1,log_interval=0"
fi
cd "$Z" 2>/dev/null || true
if (( PROTON )); then
    # shellcheck disable=SC2086
    pz_json_add "$PZ_DIR/ProjectZomboid64.json" $JVM_STR || die "ProjectZomboid64.json patch failed"
    steam -applaunch 108600 > "$RUN_DIR/stdout.txt" 2>&1 &
elif (( APITRACE )); then
    if (( MANGO )); then
        apitrace trace --api=gl --output="$RUN_DIR/game.trace" mangohud "$PZ_DIR/projectzomboid.sh" -javaagent:ZombieBuddy.jar $JVM_STR -- > "$RUN_DIR/stdout.txt" 2>&1 &
    else
        apitrace trace --api=gl --output="$RUN_DIR/game.trace" "$PZ_DIR/projectzomboid.sh" -javaagent:ZombieBuddy.jar $JVM_STR -- > "$RUN_DIR/stdout.txt" 2>&1 &
    fi
elif (( MANGO )); then
    mangohud "$PZ_DIR/projectzomboid.sh" -javaagent:ZombieBuddy.jar $JVM_STR -- > "$RUN_DIR/stdout.txt" 2>&1 &
else
    "$PZ_DIR/projectzomboid.sh" -javaagent:ZombieBuddy.jar $JVM_STR -- > "$RUN_DIR/stdout.txt" 2>&1 &
fi
GAME_PID=$!
GAME_STARTED=1
GAME_PID_ACTUAL=""
for i in $(seq 1 180); do
    GAME_PID_ACTUAL="$(pz_pids | head -1)"
    [[ -n "$GAME_PID_ACTUAL" ]] && break
    sleep 1
done
if [[ -z "$GAME_PID_ACTUAL" ]]; then
    echo "no game process started; see $RUN_DIR/stdout.txt"; exit 1
fi
echo "[step8] game pid=$GAME_PID_ACTUAL"
python3 "$TOOLS/sysmon.py" "$RUN_DIR/sysmon.csv" --pid "$GAME_PID_ACTUAL" &
SYSMON_PID=$!
if (( PERF )); then
    PERF_SECONDS=30
    for e in "${PROPS_ENTRIES[@]}"; do
        case "$e" in
            devSceneSec=*) s="${e#*=}"; [[ "$s" =~ ^[0-9]+$ ]] && (( s < PERF_SECONDS )) && PERF_SECONDS=$s ;;
        esac
    done
fi
if (( PERF )); then
    (
      while kill -0 "$GAME_PID_ACTUAL" 2>/dev/null; do
        if [[ -f "$Z/pzbutter/marks.out" ]] && grep -q 'scene.start' "$Z/pzbutter/marks.out" 2>/dev/null; then break; fi
        sleep 1
      done
      perf record -k CLOCK_MONOTONIC -g --call-graph dwarf -p "$GAME_PID_ACTUAL" -o "$RUN_DIR/perf.data" -- sleep "$PERF_SECONDS"
    ) &
    PERF_PID=$!
fi

# step 9 wait
echo "[step9] waiting for game exit"
ZB_CHECKS=0; ZB_REJECTED=0
DEADLINE=""
if [[ -n "$TIMEOUT" ]]; then
    DEADLINE=$(( $(date +%s) + TIMEOUT ))
fi
while kill -0 "$GAME_PID_ACTUAL" 2>/dev/null; do
    if [[ -n "$DEADLINE" && $(date +%s) -ge "$DEADLINE" ]]; then
        echo "[step9] timeout expired; killing game pid $GAME_PID_ACTUAL"
        kill "$GAME_PID_ACTUAL" 2>/dev/null || true
        # the next run refuses while a game process exists: wait until it is really gone
        for _ in $(seq 30); do kill -0 "$GAME_PID_ACTUAL" 2>/dev/null || break; sleep 1; done
        kill -0 "$GAME_PID_ACTUAL" 2>/dev/null && { echo "[step9] still running after 30 s; SIGKILL"; kill -9 "$GAME_PID_ACTUAL" 2>/dev/null || true; }
        for _ in $(seq 30); do pz_pids >/dev/null 2>&1 || break; sleep 1; done
        TIMED_OUT=1
        break
    fi
    # C-307: ZombieBuddy rejected the jars (Steam answered HTTP 429 to its signature check): the game idles at the menu, so end the run now and mark it void
    if (( ZB_CHECKS < 150 )); then
        ZB_CHECKS=$((ZB_CHECKS + 1))
        if [[ "$Z/console.txt" -nt "$LAUNCH_MARK" ]] && grep -qE "$([[ -e $HOME/Zomboid/pzbutter-runs/q1215/outlight/allow_invalid ]] && echo 'Waiting for Java mods approval' || echo 'ZBS verification invalid|Waiting for Java mods approval')" "$Z/console.txt" 2>/dev/null; then
            echo "[step9] ZombieBuddy rejected a jar or waits for approval (ZBS verification invalid / Waiting for Java mods approval): void run, killing game pid $GAME_PID_ACTUAL"
            ZB_REJECTED=1
            kill "$GAME_PID_ACTUAL" 2>/dev/null || true
            for _ in $(seq 30); do kill -0 "$GAME_PID_ACTUAL" 2>/dev/null || break; sleep 1; done
            kill -0 "$GAME_PID_ACTUAL" 2>/dev/null && kill -9 "$GAME_PID_ACTUAL" 2>/dev/null || true
            for _ in $(seq 30); do pz_pids >/dev/null 2>&1 || break; sleep 1; done
            break
        fi
    fi
    sleep 2
done
echo "[step9] game exited"
if [[ -n "$PERF_PID" ]]; then wait "$PERF_PID" 2>/dev/null; fi
if [[ -n "$SYSMON_PID" ]]; then kill "$SYSMON_PID" 2>/dev/null; wait "$SYSMON_PID" 2>/dev/null; SYSMON_PID=""; fi

fresh() { [[ -f "$1" && "$1" -nt "$LAUNCH_MARK" ]] || { [[ -f "$1" ]] && echo "[step9] not copied (older than this launch): $1"; false; }; }
fresh "$Z/console.txt" && cp "$Z/console.txt" "$RUN_DIR/"
# the game's own stdout: every "[ZB] patching" line and Byte Buddy error, including those before console.txt starts
fresh "$Z/projectzomboid.sh.log" && cp "$Z/projectzomboid.sh.log" "$RUN_DIR/game-stdout.log"
for f in "$Z"/pzbutter/*.out*; do fresh "$f" && cp "$f" "$RUN_DIR/"; done
if [[ -f "/tmp/perf-${GAME_PID_ACTUAL}.map" ]]; then cp "/tmp/perf-${GAME_PID_ACTUAL}.map" "$RUN_DIR/" 2>/dev/null || true; fi
[[ -f "$BENCH_SAVE/mods.txt" ]] && cp "$BENCH_SAVE/mods.txt" "$RUN_DIR/save-mods.txt" 2>/dev/null || true

END_TIME="$(date -Iseconds)"

WORKERS_LINE="$(grep '\[PZButter\] workers:' "$RUN_DIR/console.txt" 2>/dev/null | tr '\n' '; ' || true)"

# step 10 manifest check + delete bench copy
echo "[step10] checking source save against manifest"
manifest_check "$SRC_SAVE" "$RUN_DIR/source.manifest.json"; rc=$?
if (( rc != 0 )); then echo "source save differs (listed above)"; fi
if [[ "$BENCH_CREATED" -eq 1 ]]; then rm -rf "$BENCH_SAVE" "$BENCH_LOD"; BENCH_CREATED=0; fi

# step 11 run.opts
ZB_JAR="$ZB_GAME_JAR"
ZB_SHA2="$ZB_SHA"
[[ -f "$ZB_JAR" ]] && ZB_SHA2="$(sha256sum "$ZB_JAR" | awk '{print $1}')"
cat > "$RUN_DIR/run.opts" <<EOF
scene=$SCENE
list=$LIST
save=$SAVE
props=$PROPS_LINE
chosen_mods=$CHOSEN_IDS
bench_mods=$BENCH_IDS
added_mods=$ADDED_MODS
removed_mods=$REMOVED_MODS
jvm=$JVM_STR
apitrace=$APITRACE
renderer=$RENDERER
mesa=$MESA_VER
nvidia=$NVIDIA_VER
launch=$LAUNCH_LINE
pz_rev=$PZ_REV
zombiebuddy_sha256=$ZB_SHA2
workers=$WORKERS_LINE
timeout=$([[ "$TIMED_OUT" -eq 1 ]] && echo yes || echo no)
start=$START_TIME
end=$END_TIME
EOF

# step 12
if [[ "$SCENE" == "S7" ]]; then WINDOW_HINT="w1"; else WINDOW_HINT="scene"; fi
echo "[step12] profile with:"
echo "  python3 $TOOLS/frames.py $RUN_DIR/frames.out --marks $RUN_DIR/marks.out --window $WINDOW_HINT"
if (( ZB_REJECTED )); then
    echo "run VOID: ZombieBuddy rejected jars (ZBS verification invalid; usually Steam HTTP 429) or waits for approval of a changed mod: $RUN_DIR"
    echo "result=void (ZBS verification invalid or waiting for mod approval)" >> "$RUN_DIR/run.opts"
    exit 4
fi
if [[ $SCENE != S7 ]] && ! grep -q "^mark scene.start " "$RUN_DIR/marks.out" 2>/dev/null; then
    echo "run FAILED: no scene.start mark (see $RUN_DIR/game-stdout.log and console.txt): $RUN_DIR"
    echo "result=failed (no scene.start)" >> "$RUN_DIR/run.opts"
    exit 3
fi
if grep -qE '(Workshop/PZButter|content/108600)[^ ]*/PZButter\.jar' "$RUN_DIR/game-stdout.log" 2>/dev/null; then
    echo "run FAILED: the game loaded another copy of PZButter.jar than the installed build: $RUN_DIR"
    echo "result=failed (wrong PZButter.jar)" >> "$RUN_DIR/run.opts"
    exit 3
fi
echo "[coverage]"
python3 "$TOOLS/coverage.py" "$RUN_DIR" || true
echo "run complete: $RUN_DIR"
