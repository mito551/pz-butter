#!/usr/bin/env bash
# Make the per-target test saves (feature-testing plan Task 2 step 5): one Sandbox/pzb-test-<Target> per mod row of
# tools/featmatrix.tsv whose scenes are not a GAP, on default.txt = bare + target + requirements + patch mod.
# The user's default.txt is backed up first and restored at the end. Saves that exist are skipped.
#   tools/mksaves.sh [ID...]    (default: every mod row)
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
Z="${Z:-$HOME/Zomboid}"
# A fresh backup every time: an old .bak left by an earlier run once replaced the user's current list (2026-11-30).
BAK="$(mktemp "$Z/mods/default.txt.mksaves.XXXXXX")"
cp -p "$Z/mods/default.txt" "$BAK" || exit 1
trap 'cp -p "$BAK" "$Z/mods/default.txt" && rm -f "$BAK"; echo "[mksaves] default.txt restored"' EXIT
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
