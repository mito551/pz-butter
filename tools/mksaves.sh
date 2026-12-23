#!/usr/bin/env bash
# Make the per-target test saves (feature-testing plan Task 2 step 5): one Sandbox/pzb-test-<Target> per mod row of
# tools/featmatrix.tsv whose scenes are not a GAP, on default.txt = bare + target + requirements + patch mod.
# The user's default.txt is saved first and put back at the end (tools/swap.py). Saves that exist are skipped.
#   tools/mksaves.sh [ID...]    (default: every mod row)
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
Z="${Z:-$HOME/Zomboid}"
source "$HERE/runlib.sh"
swap begin --by mksaves.sh --owner $$ "$Z/mods/default.txt" || die "the user's mod list is not saved; nothing was changed"
trap 'rc=$?; swap end --owner $$ || (( rc )) || rc=5; exit $rc' EXIT
trap 'exit 130' INT TERM
mapfile -t ROWS < <(python3 - "$@" <<'PY'
import sys
sys.path.insert(0, "tools")
import featmatrix as f
want = set(sys.argv[1:])
for r in f.load("tools/featmatrix.tsv"):
    if r["kind"] == "mod" and not r["scenes"].startswith("GAP") and (not want or r["id"] in want):
        print(r["save"].split("/")[1] + "\t" + r["list"])
PY
)
cd "$HERE/.." || exit 1
for row in "${ROWS[@]}"; do
    name="${row%%$'\t'*}"; ids="${row#*$'\t'}"
    if [[ -d "$Z/Saves/Sandbox/$name" ]]; then echo "[mksaves] $name exists"; continue; fi
    IFS=',' read -r -a arr <<< "$ids"
    python3 tools/modlist.py write "$Z/mods/default.txt" "${arr[@]}" || { echo "[mksaves] $name: list failed"; continue; }
    python3 tools/modlist.py check "$Z/mods/default.txt" || { echo "[mksaves] $name: mods missing, skipped"; continue; }
    echo "[mksaves] $(date +%T) $name: $ids"
    bash tools/newsave.sh "$name" || echo "[mksaves] $name FAILED"
    sha256sum "$Z/Saves/Sandbox/$name/mods.txt" 2>/dev/null | sed "s|^|[mksaves] $name mods.txt |"
done
