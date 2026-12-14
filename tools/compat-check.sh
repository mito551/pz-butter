#!/usr/bin/env bash
# C-241 layer 2: PZ Butter with the other Java mods. Two launches (Proton, scene S6, 300 s each), then tools/compat_runtime.py.
#   SAVE=Sandbox/<name> tools/compat-check.sh OUT_DIR
# Arms: "both" = PZ Butter + Lugli Optimizations + Lugli Fast Loading (+ Chad Optimizer when installed: add --add-mod ChadOptimizer through EXTRA);
#       "alone" = Lugli alone (every PZ Butter feature group off; the same list), the reference for "the other mod's parts are unchanged".
# Result: exit 0 and "compat runtime: 0 fail" in OUT_DIR/result.txt. A void launch (run.sh exit 4) fails the check at once.
set -uo pipefail
cd "$(dirname "$0")/.."
OUT="${1:?out dir}"
export PZ_DIR="${PZ_DIR:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}"
source tools/runlib.sh
Z="$(pz_prefix_z)"
SAVE="${SAVE:?SAVE=Sandbox/<name> from tools/newsave.sh}"
EXTRA="${EXTRA:-}"
GROUPS_OFF="frameFeatures=false systemFeatures=false bootFeatures=false luaFeatures=false uiFeatures=false renderFeatures=false entitiesFeatures=false soundFeatures=false worldFeatures=false engineFeatures=false serverFeatures=false modsFeatures=false"
ADD="--add-mod PZButter --add-mod Lugli_Optimizations --add-mod Lugli_FastLoading $EXTRA"
mkdir -p "$OUT"
cp -a build/mod/PZButter/. "$Z/mods/PZButter/"
tools/zbprep.py on PZButter
trap 'tools/zbprep.py off' EXIT
one() {   # arm props
    local arm="$1" props="$2"
    echo "[compat] $(date +%T) start $arm"
    # shellcheck disable=SC2086
    tools/run.sh --scene S6 --list full --save "$SAVE" $ADD --no-jfr --props "$props" --timeout 300 --out "$OUT/$arm" > "$OUT/log-$arm.txt" 2>&1
    local rc=$?
    echo "[compat] $(date +%T) done $arm rc=$rc"
    return $rc
}
one alone "bootSampler=true $GROUPS_OFF" || { echo "alone arm failed (rc above): result void" | tee "$OUT/result.txt"; exit 4; }
one both "bootSampler=true" || { echo "both arm failed (rc above): result void" | tee "$OUT/result.txt"; exit 4; }
RUN_ALONE=$(ls -d "$OUT"/alone/*/ | head -1); RUN_BOTH=$(ls -d "$OUT"/both/*/ | head -1)
python3 tools/compat_runtime.py "$RUN_BOTH" --alone "$RUN_ALONE" --chad-aside "$Z/chad-optimizer-aside.txt" | tee "$OUT/result.txt"
exit "${PIPESTATUS[0]}"
