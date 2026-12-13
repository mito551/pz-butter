#!/usr/bin/env bash
# Attended play on a body-mod list: play.sh sm|smb. Menu opens, you make the world in game.
# default.txt, PZButter.properties, launcher json and mod settings are restored by this same command when the game exits.
set -u
CASE="${1:?usage: [NOPROF=1] play.sh sm|smp|smb}"
HERE="$(cd "$(dirname "$0")" && pwd -P)"
TOOLS=~/Projects/coding/pz-butter-wt/runs-plan36/tools
source "$TOOLS/runlib.sh"
PZ_DIR="$(python3 "$(dirname "${BASH_SOURCE[0]}")/../pzdir.py")"; Z="$HOME/Zomboid"; PROTON=1
RUN_DIR="$HERE/play-$CASE${NOPROF:+-noprof}-$(date +%m%d-%H%M%S)"; BAK="$RUN_DIR/.backup"
# C-152: host state once a second into $1: <epoch ms> <MemAvailable MB> <SwapFree MB> <psi memory some avg10> <psi memory full avg10>
# <psi io some avg10> <load1>, to line a long frame up against the host (join on the epoch ms of the frame log)
host_sample() {
    local out="$1" psi
    psi() { sed -n "s/^$2 .*avg10=\([0-9.]*\).*/\1/p" "/proc/pressure/$1"; }
    while :; do
        echo "$(date +%s%3N) $(awk '/^MemAvailable/{a=$2} /^SwapFree/{f=$2} END{printf "%d %d", a/1024, f/1024}' /proc/meminfo) $(psi memory some) $(psi memory full) $(psi io some) $(cut -d' ' -f1 /proc/loadavg)" >> "$out"
        sleep 1
    done
}
if [[ -n "${PLAY_DRY:-}" ]]; then   # no game, no settings touched: only the sampler runs, for PLAY_DRY_S (10) seconds
    mkdir -p "$RUN_DIR" && : > "$RUN_DIR/host.log" || exit 1
    host_sample "$RUN_DIR/host.log" & dry=$!
    sleep "${PLAY_DRY_S:-10}"; kill "$dry" 2>/dev/null; wait "$dry" 2>/dev/null
    cp -f "$Z"/pzbutter/*.out "$Z/console.txt" "$RUN_DIR/" 2>/dev/null
    echo "dry run: $(wc -l < "$RUN_DIR/host.log") samples in $RUN_DIR/host.log"; exit 0
fi
pgrep -x steam >/dev/null || { echo "start Steam first"; exit 1; }
pz_pids >/dev/null 2>&1 && { echo "a game is already running"; exit 1; }
recover_pending "$Z" "$PZ_DIR" || exit 1
mkdir -p "$BAK" "$RUN_DIR/jfr-repo" || exit 1
for f in options.ini PZButter.properties latestSave.ini; do [[ -f "$Z/$f" ]] && cp -p "$Z/$f" "$BAK/$f" || touch "$BAK/.absent.$f"; done
cp -p "$Z/mods/default.txt" "$BAK/default.txt" || exit 1
cp -p "$PZ_DIR/ProjectZomboid64.json" "$BAK/ProjectZomboid64.json" || exit 1
rsync -a --exclude='*_qa_*' "$Z/Lua/" "$BAK/Lua/" || exit 1
touch "$BAK/done"; mark_pending "$Z" "$BAK"
SAMPLER=
done_restore() {
    [[ -n "$SAMPLER" ]] && kill "$SAMPLER" 2>/dev/null
    cp -f "$Z"/Lua/modprofile.* "$RUN_DIR/" 2>/dev/null
    # C-152: this session's pzbutter output (frame log ...), which the next session overwrites
    cp -f "$Z"/pzbutter/*.out "$Z/console.txt" "$RUN_DIR/" 2>/dev/null
    # a hard exit skips dumponexit: put the on-disk chunks of the recording together
    if [[ ! -s "$RUN_DIR/game.jfr" ]]; then
        chunks="$(find "$RUN_DIR/jfr-repo" -name '*.jfr' -printf '%h\n' 2>/dev/null | sort -u | head -1)"
        if [[ -n "$chunks" ]]; then jfr assemble "$chunks" "$RUN_DIR/game.jfr" && echo "game.jfr assembled from $chunks"; else echo "NO JFR: no game.jfr and no chunks"; fi
    fi
    restore_run "$BAK" "$Z" "$PZ_DIR" && echo "restored; results in $RUN_DIR"
}
trap done_restore EXIT
trap 'exit 130' INT TERM
# list: the case list plus the profiler and its exporter
sed '/^}/d' "$HERE/list-$CASE.txt" > "$Z/mods/default.txt"
if [[ -n "${NOPROF:-}" ]] || grep -q modPerformanceProfiler42 "$HERE/list-$CASE.txt"; then echo '}' >> "$Z/mods/default.txt"; else printf '    mod = modPerformanceProfiler42,\n    mod = PZB_DevProfileExportKey,\n}\n' >> "$Z/mods/default.txt"; fi
cp "$Z/mods/default.txt" "$RUN_DIR/modlist.used.txt"
# features at the run default (as in the scripted runs), no scene, no auto continue
printf 'enabled=true\nframeLog=true\nlogoSkip=true\n' > "$Z/PZButter.properties"
W() { pz_winpath "$1"; }
JDK_JFC="$(find "$PZ_DIR" -name profile.jfc 2>/dev/null | head -1)"; cp "$JDK_JFC" "$RUN_DIR/profile.jfc" || exit 1
# PZOptPreloader's AOT flags (AOTCacheOutput, aotManaged ...) are in the launcher json: with them JFR never starts (the scripted
# runs, whose console has jdk.jfr.repository, ran without them). Dropped for this session only; the backup puts them back.
python3 - "$PZ_DIR/ProjectZomboid64.json" <<'PY'
import json, sys
f = sys.argv[1]; d = json.load(open(f))
d["vmArgs"] = [a for a in d.get("vmArgs", []) if not (a.startswith(("-XX:AOT", "-XX:-AOT", "-XX:+AOT", "-Xlog:aot", "-Dpzoptpreloader")))]
json.dump(d, open(f, "w"), indent="\t")
PY
pz_json_add "$PZ_DIR/ProjectZomboid64.json" "-XX:StartFlightRecording=settings=$(W "$RUN_DIR/profile.jfc"),filename=$(W "$RUN_DIR/game.jfr"),dumponexit=true" "-Xlog:gc*,safepoint:file=$(W "$RUN_DIR/gc.log"):time,uptime,tags" || exit 1
host_sample "$RUN_DIR/host.log" 2>/dev/null &
SAMPLER=$!
steam -applaunch 108600 > "$RUN_DIR/stdout.txt" 2>&1 &
echo "launched $CASE; waiting for the game to exit"
for i in $(seq 1 180); do pz_pids >/dev/null 2>&1 && break; sleep 2; done
while pz_pids >/dev/null 2>&1; do sleep 5; done
