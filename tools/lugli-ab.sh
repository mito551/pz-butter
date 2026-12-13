#!/usr/bin/env bash
# Plan 41 Task 4: Lugli coordination A/B on boot-to-menu (cluster W) and menu-to-world (cluster P). Proton.
#   tools/lugli-ab.sh OUT_DIR [REPS]    default 5 counted rounds; first a warm-up round of every arm, not counted.
# Arms: PP/PL/LP/LL are the four devLugliSide pairings; lugli is the uncoordinated Lugli reference
#   (all 12 PZB feature groups off; bootSampler/devAutoContinue survive — they are DIAG/DEV, not group switches).
# Setup it relies on: build/ is current; a save made by tools/newsave.sh; tools/zbprep.py approves our jars; user agreed to launches.
# Result: BOOT_AB_BASE=lugli python3 tools/boot_ab.py OUT_DIR
set -uo pipefail
cd "$(dirname "$0")/.."
OUT="${1:?out dir}"; REPS="${2:-5}"
export PZ_DIR="${PZ_DIR:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}"
source tools/runlib.sh
Z="$(pz_prefix_z)"
SAVE="${SAVE:?SAVE=Sandbox/<name> from tools/newsave.sh}"
INSTR="bootSampler=true devAutoContinue=true"
GROUPS_OFF="frameFeatures=false systemFeatures=false bootFeatures=false luaFeatures=false uiFeatures=false renderFeatures=false entitiesFeatures=false soundFeatures=false worldFeatures=false engineFeatures=false serverFeatures=false modsFeatures=false"
declare -A PROPS=( [PP]="$INSTR devLugliSide=P=pzb,W=pzb" [PL]="$INSTR devLugliSide=P=pzb,W=lugli"
                   [LP]="$INSTR devLugliSide=P=lugli,W=pzb" [LL]="$INSTR devLugliSide=P=lugli,W=lugli"
                   [lugli]="$INSTR $GROUPS_OFF" )
ARMS=(PP PL LP LL lugli)
ADD="--add-mod PZButter --add-mod Lugli_Optimizations --add-mod Lugli_FastLoading"
mkdir -p "$OUT"
cp -a build/mod/PZButter/. "$Z/mods/PZButter/"
tools/zbprep.py on PZButter
trap 'tools/zbprep.py off' EXIT

one() {   # arm outdir
    local arm="$1" dir="$2"
    echo "[lugliab] $(date +%T) start $arm -> $dir"
    # shellcheck disable=SC2086
    tools/run.sh --scene S2 --list full --save "$SAVE" $ADD --no-jfr \
        --props "${PROPS[$arm]}" --timeout 900 --out "$dir" > "$OUT/log-$arm-$(date +%H%M%S).txt" 2>&1
    local rc=$?
    echo "[lugliab] $(date +%T) done $arm rc=$rc"
}

# warm-up round: every arm once, uncounted (boot_ab.py skips warm-*)
if [[ -z "${SKIP_WARM:-}" ]]; then
    for arm in "${ARMS[@]}"; do one "$arm" "$OUT/warm-$arm"; done
fi
for rep in $(seq "$REPS"); do   # rotate arm order each round to spread any drift
    n=${#ARMS[@]}
    for i in $(seq 0 $((n - 1))); do
        arm="${ARMS[$(( (i + rep - 1) % n ))]}"
        one "$arm" "$OUT/$arm"
    done
done
echo "[lugliab] all done"
