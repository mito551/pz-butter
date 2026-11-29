#!/usr/bin/env bash
# Proton baseline: stock (PZ Butter loaded, every default-on key off) against PZO (same, plus PZOptPreloader), through tools/run.sh.
#   tools/baseline-batch.sh [REPS]      default 3 reps per scene per arm: S3 and S6, alternating the arms; one PZO warm-up first.
# Plan: docs/superpowers/plans/2026-11-16-proton-baseline-runs.md. Ask before running (the game opens on the user's PC).
set -uo pipefail
cd "$(dirname "$0")/.."
REPS="${1:-3}"
SAVE="Sandbox/pzb-bare-4222"
OUT="$HOME/Zomboid/pzbutter-runs/baseline-$(date +%Y-%m-%d)"
ZB_CFG="$HOME/.steam/steam/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/.zombie_buddy/config.json"
PZO_JAR='S:\\steamapps\\workshop\\content\\108600\\3818209799\\mods\\PZOptPreloader\\42.22\\media\\java\\PZOptPreloader.jar'
PZO_INF='S:\\steamapps\\workshop\\content\\108600\\3818209799\\mods\\PZOptPreloader\\42.22\\mod.info'
OFF="$(python3 - <<'PY'
import re
# every key whose default turns something on, from the golden file the tests keep current; the master switch stays
for k,v in re.findall(r'^([A-Za-z0-9]+)=(true|on|auto)$',open('test/pzbutter/golden/defaults.properties').read(),re.M):
    if k!='enabled': print(k+('=false' if v=='true' else '=off'),end=' ')
PY
) persistentVbo=false glBufferBindCache=false"
mkdir -p "$OUT"; cp -p "$ZB_CFG" "$OUT/zb-config.before.json"

# ZombieBuddy loads PZO's preloader when its config lists it, whatever the mod list says: set the config per arm
zb_pzo() {   # on|off
    python3 - "$ZB_CFG" "$1" "$PZO_INF" "$PZO_JAR" <<'PY'
import json,sys
p,mode,inf,jar=sys.argv[1:5]
c=json.load(open(p))
if mode=="on":   # PZO's preloader must come first in the list, ahead of PZButter, or its early class preparation is refused
    c["preload_mods"]={"PZOptPreloader":{"infPath":inf.replace("\\\\","\\"),"jarPath":jar.replace("\\\\","\\")},**{k:v for k,v in c["preload_mods"].items() if k!="PZOptPreloader"}}
else: c["preload_mods"].pop("PZOptPreloader",None)
json.dump(c,open(p,"w"),indent=2)
PY
}
trap 'cp -p "$OUT/zb-config.before.json" "$ZB_CFG"; echo "[batch] zb config restored"' EXIT

run_one() {   # arm scene
    local arm="$1" scene="$2" t0 x
    t0="$(date '+%Y-%m-%d %H:%M:%S')"
    if [[ "$arm" == pzo ]]; then zb_pzo on; else zb_pzo off; fi
    echo "[batch] $(date +%T) $arm $scene"
    if [[ "$arm" == pzo ]]; then
        tools/run.sh --scene "$scene" --list bare --save "$SAVE" --props "$OFF" --add-mod PZOptPreloader --out "$OUT/$arm"
    else
        tools/run.sh --scene "$scene" --list bare --save "$SAVE" --props "$OFF" --out "$OUT/$arm"
    fi
    echo "[batch] exit $? ; xid lines since $t0: $(journalctl --since "$t0" -g 'NVRM: Xid' --no-pager 2>/dev/null | grep -c 'NVRM: Xid')"
}

echo "[batch] warm-up (PZO records its AOT cache; discard this run)"
run_one pzo S3
for scene in S3 S6; do
    for ((i = 1; i <= REPS; i++)); do
        run_one stock "$scene"
        run_one pzo "$scene"
    done
done
echo "[batch] done: $OUT"
