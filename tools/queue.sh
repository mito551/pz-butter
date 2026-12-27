#!/usr/bin/env bash
# Unattended test queue: one tools/run.sh launch per row of QUEUE_DIR/rows.txt.
#   SAVE=Sandbox/<name> [END="2027-01-01 08:00"] tools/queue.sh QUEUE_DIR        DRY=1: check every row with run.sh --dry-run, launch nothing
# Row: id|scene|env|props|extra run.sh arguments. A line that starts with # is skipped, and so is a row whose out/<id>.done exists (delete it to run
# the row again). Append only while the queue runs: it reads rows.txt by file handle.
# env words: wt=DIR (checkout whose build and run.sh are used; default this one), listbare | listfull | save=MODE/NAME, fps=N, nolugli, -
#   lj=off (PZ LuaJIT off), ljjar=FILE, stats, bcoff (no bytecode cache), keepjson (keep what the row before wrote into the launcher json)
#   cold starts: evict (mod files), clearprog | coldprog (shader programs: this row | this row, then the user's back), pzbcold, bccold, wovencold, bakecold
#   nmt (native memory split, 7 and 9.5 min in), bake (list the baked jars), play (someone plays, scene S7: 3 hours instead of 15 minutes)
# Pause: touch QUEUE_DIR/hold; delete it to go on (a build window). No ./build.sh --install then: every row installs its checkout's build by itself.
# RESTORE FAILED in the output: a run's files did not come back and the queue has paused itself. Repair it as the line above that says, then delete hold.
# The user's files come back when the queue ends (tools/swap.py), or at the next start of any script when it was killed.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$(dirname "$HERE")"
source "$HERE/runlib.sh"
Q="$(realpath -m -- "${1:?usage: SAVE=Sandbox/NAME tools/queue.sh QUEUE_DIR}")"
[[ -f $Q/rows.txt ]] || die "no $Q/rows.txt"
SAVE="${SAVE:?SAVE=Sandbox/NAME, the save of the rows without a save= word}"
DRY="${DRY:-0}"; GAP="${GAP:-30}"; MIN_MB="${MIN_MB:-8000}"
STOP_AT=""; if [[ -n ${END:-} ]]; then STOP_AT="$(date -d "$END" +%s)" || die "END is not a date: $END"; fi
export IN_QUEUE=1   # run.sh: the saved copy and the launcher json belong to the queue, one row may leave them to the next
export PZ_DIR="${PZ_DIR:-$(python3 "$HERE/pzdir.py" root)}"
Z="${Z:-$HOME/Zomboid}"; ZB="$HOME/.zombie_buddy"; GAME="$PZ_DIR/projectzomboid"
PJ="$GAME/ProjectZomboid64.json"; LJAR="$GAME/pz-luajit.jar"; LJ="$Z/pz-luajit.properties"
O="$Q/out"; T="$Q/trash"; COLD="$Q/cold"; mkdir -p "$O" "$T"; n=0

pause() { read -r -t "$1" <> <(:); }
aside() { local f; for f in "$@"; do [[ -e $f ]] || continue; n=$((n+1)); mv "$f" "$T/$(date +%H%M%S)-$$-$n-${f##*/}"; done; }
# The user's caches wait in $COLD while a row runs without them. Not in the swap: they are big, and the game makes them again.
cache_out() { local d; mkdir -p "$COLD"; for d in "$@"; do [[ -e $d ]] || continue; if [[ -e $COLD/${d##*/} ]]; then aside "$d"; else mv "$d" "$COLD/"; fi; done; }
cache_in() { local d; for d in "$@"; do [[ -e $COLD/${d##*/} ]] || continue; aside "$d"; mv "$COLD/${d##*/}" "$d"; done; }
PROGRAMS=("$Z/cache/pzbutter-programs" "$Z/cache/pzbutter-shaders" "$Z/viewpoint-programs")

memdump() {   # C-341
    local pid="" t
    for _ in {1..180}; do pid=$(pgrep '^ProjectZomboid' | head -1); [[ $pid ]] && break; pause 2; done
    for t in 420 150; do
        pause $t; kill -0 "$pid" 2>/dev/null || return
        jcmd "$pid" VM.native_memory summary > "$O/$1.nmt-$t.txt" 2>&1
        pmap -x "$pid" | sort -k3 -n | tail -30 > "$O/$1.pmap-$t.txt"
    done
}

cur=
install_build() {   # checkout nolugli: its PZButter mods, preloaded and approved
    local key d m mods=()
    key="$1 $2 $(sha256sum < "$1/build/mod/PZButter/42/media/java/common/PZButter.jar")" || return 1   # a rebuild during a pause counts as another build
    [[ $key == "$cur" ]] && return 0
    cur=
    rm -rf -- "$Z"/mods/PZButter*   # the user's own are in the swap's backup
    for d in "$1"/build/mod/PZButter*; do
        m=${d##*/}; cp -a "$d" "$Z/mods/$m" || return 1
        case $m in *DamnSpawns|*ViewpointExtendedSupport) ;; *) mods+=("$m") ;; esac
    done
    "$HERE/zbprep.py" off >/dev/null && "$HERE/zbprep.py" on "${mods[@]}" >/dev/null || return 1
    if (( $2 )); then "$HERE/zbprep.py" drop Lugli_FastLoading Lugli_Optimizations >/dev/null || return 1; fi
    cur=$key
}

files_back() {   # row: what its run left behind, put back; when that fails report it and wait until an agent has repaired it
    local out
    until out="$(swap recover 2>&1)"; do
        touch "$Q/hold"
        echo "$out"
        echo "RESTORE FAILED at $1 $(date +%T): the queue has paused. Repair it as the line above says, then: rm $Q/hold"
        while [[ -e $Q/hold ]]; do pause 5; done
    done
    [[ $out == *"nothing to restore"* ]] || echo "$out"
}

if (( ! DRY )); then
    if pgrep -f '^(/usr/bin/|/bin/)?bash (\./|[^ ]*/)?build\.sh' >/dev/null || pgrep -f '[P]rojectZomboid64' >/dev/null; then die "a build or the game is running"; fi
    for p in $(pgrep -f '[q]ueue\.sh'); do
        [[ $p == "$$" || $p == "$PPID" || $(ps -o ppid= -p "$p" 2>/dev/null | tr -d ' ') == "$$" ]] || die "another queue.sh runs (process $p)"
    done
    cache_in "${PROGRAMS[@]}" "$Z/pzbutter/cache"   # a killed queue left them out
    # the game loads a Workshop upload folder or a subscribed copy of PZ Butter before Zomboid/mods: saved, then moved aside for the queue
    COPIES=("$Z/Workshop/PZButter" "$(python3 "$HERE/pzdir.py" workshop)/3863088840")
    swap begin --by queue.sh --owner $$ "$ZB" "$PJ" "$LJ" "$LJAR" "$Z/LuaBudget.properties" "$Z/mods/default.txt" "$Z/mods/PZButter*" "$Z/pzbutter/woven" "${COPIES[@]}" \
        || die "the user's files are not saved; nothing was changed"
    trap 'rc=$?; cache_in "${PROGRAMS[@]}" "$Z/pzbutter/cache"; if swap end --owner $$; then echo "restored $(date +%T)"; else (( rc )) || rc=5; fi; exit $rc' EXIT
    for c in "${COPIES[@]}"; do aside "$c"; done
    trap 'exit 130' INT TERM
fi

while IFS='|' read -r id scene env props extra <&3; do
    [[ -z $id || $id == \#* || -e $O/$id.done ]] && continue
    while [[ -e $Q/hold ]]; do pause 5; done
    if [[ -n $STOP_AT ]] && (( $(date +%s) >= STOP_AT )); then echo "deadline: $id and later not started"; break; fi
    wt=$ROOT; list=save; sv=$SAVE; fps=uncapped; lj=true; ljjar=; nl=0; bad=
    evict=0; clearprog=0; coldp=0; keepjson=0; bcoff=0; bccold=0; pzbcold=0; wovencold=0; bakecold=0; stats=0; nmt=0; bake=0; play=0
    for w in $env; do
        case $w in
            -) ;;
            wt=*) wt=${w#wt=} ;; save=*) sv=${w#save=} ;; fps=*) fps=${w#fps=} ;; ljjar=*) ljjar=${w#ljjar=} ;;
            listbare) list=bare ;; listfull) list=full ;; nolugli) nl=1 ;; lj=off) lj=false ;; coldprog) coldp=1 ;;
            evict|clearprog|keepjson|bcoff|bccold|pzbcold|wovencold|bakecold|stats|nmt|bake|play) printf -v "$w" 1 ;;
            *) bad=$w ;;
        esac
    done
    [[ -z $bad ]] || { echo "$id skipped: unknown env word $bad"; continue; }
    read -r -a ex <<< "$extra"
    args=(--ini focusloss=false --fps "$fps" --scene "$scene" --list "$list" --remove-mod HydeCoVSMCompat "${ex[@]}" --save "$sv" --props "$props" --timeout $(( play ? 10800 : 900 )) --out "$O/$id")
    if (( DRY )); then
        r=$(cd "$wt" && tools/run.sh "${args[@]}" --dry-run 2>&1); rc=$?
        echo "$id rc=$rc $(grep -E 'aborting|unknown|invalid' <<< "$r" | head -2)"
        continue
    fi
    for _ in {1..20}; do
        avail=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
        (( avail >= MIN_MB )) && break
        echo "$id waiting for memory: $avail MB"; pause 30
    done
    files_back "$id"
    install_build "$wt" "$nl" || { echo "$id install failed"; continue; }
    { echo "enabled=$lj"; if (( bcoff )); then echo bytecodeCache=false; fi; if (( stats )); then echo stats=true; fi; } > "$LJ"
    if (( ! keepjson )); then swap reset "$PJ" || { echo "$id launcher json reset failed"; continue; }; fi
    if [[ -n $ljjar ]]; then cp -p "$ljjar" "$LJAR"; else swap reset "$LJAR"; fi || { echo "$id pz-luajit.jar failed"; continue; }
    if (( bccold )); then aside "$Z/pz-luajit/bccache.pack"; fi
    if (( wovencold )); then aside "$Z"/pzbutter/woven/woven*.jar; fi
    if (( bakecold )); then aside "$Z/pzbutter/aot" "$Z/pzbutter/luajit" "$Z/pzbutter/woven"; fi
    if (( pzbcold )); then cache_out "$Z/pzbutter/cache"; fi
    if (( evict )); then python3 "$HERE/evict_cache.py" "$(python3 "$HERE/pzdir.py" workshop)" "$Z/mods" > "$O/$id.evict.txt" 2>&1; fi
    if (( clearprog )); then aside "$Z/cache/pzbutter-programs"; fi
    if (( nmt )); then memdump "$id" & mpid=$!; fi
    for _ in {1..6}; do
        if (( coldp )); then cache_out "${PROGRAMS[@]}"; fi
        echo "$id start $(date +%T) availMB=$avail"
        (cd "$wt" && exec timeout -k 30 $(( play ? 11400 : 1500 )) tools/run.sh "${args[@]}") > "$O/$id.log" 2>&1
        rc=$?
        echo "$id rc=$rc $(date +%T)"
        files_back "$id"
        if (( rc == 5 )); then rc=0; fi   # the run was good, only its restore had failed
        [[ $rc == 4 ]] || break           # 4: ZombieBuddy rejected a jar (Steam HTTP 429) or waits for an approval
        if [[ -f $Q/approve.py ]]; then python3 -I "$Q/approve.py" "$ZB/mod_approvals.json" "$(ls -t "$Z"/Logs/*_DebugLog.txt | head -1)" >> "$O/approvals.txt"; fi
        pause 150
    done
    if (( coldp )); then cache_in "${PROGRAMS[@]}"; fi
    if (( nmt )); then kill "$mpid" 2>/dev/null; fi
    if [[ $extra == *PZB_DevProfileExport* ]]; then
        P=$Z/mod_storage/modperformanceprofiler42reupload/modprofile
        for x in json txt; do [[ -e $P.$x ]] && cp -p "$P.$x" "$O/$id.modprofile.$x"; done
    fi
    if (( bake )); then
        for j in "$Z"/pzbutter/{woven,luajit}/*.jar; do [[ -e $j ]] && echo "$(stat -c %s "$j") bytes $(unzip -l "$j" | grep -c '\.class$') classes $j"; done > "$O/$id.bake.txt"
    fi
    cp "$Z/pz-luajit.log" "$O/$id.pz-luajit.log" 2>/dev/null
    if (( rc == 0 )); then touch "$O/$id.done"; fi
    pause "$GAP"   # Steam answers HTTP 429 to signature checks when launches come back to back
done 3< "$Q/rows.txt"
echo "queue done $(date +%T)"
