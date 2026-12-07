#!/usr/bin/env bash
# Shared shell helpers for tools/run.sh and tools/mp.sh. Sourced, not run.
# shellcheck shell=bash

die() { echo "${0##*/}: aborting: $*" >&2; exit 1; }

run_stamp() { date +%Y-%m-%d_%H%M%S; }

# Mod ids from a default.txt-style file, sorted and deduplicated.
mod_ids() {
    python3 - "$1" <<'PY'
import re, sys
try:
    s = open(sys.argv[1]).read()
except FileNotFoundError:
    print("")
    sys.exit(0)
ids = re.findall(r'mod\s*=\s*([^,\s}]+)', s)
print(",".join(sorted(set(ids))))
PY
}

# pz_ini_set FILE K=V...: set each key in a key=value file (Windows line ends kept), appending a key that is absent.
pz_ini_set() {
    python3 - "$@" <<'PY'
import re, sys
path, kvs = sys.argv[1], sys.argv[2:]
raw = open(path, newline="").read()
eol = "\r\n" if "\r\n" in raw else "\n"
lines = raw.split(eol)
for kv in kvs:
    k, v = kv.split("=", 1)
    for i, l in enumerate(lines):
        if re.match(re.escape(k) + r"\s*=", l):
            lines[i] = f"{k}={v}"
            break
    else:
        lines.insert(len(lines) - 1 if lines and lines[-1] == "" else len(lines), f"{k}={v}")
open(path, "w", newline="").write(eol.join(lines))
PY
}

# Add "mod = ID," to a default.txt / mods.txt list (inside its mods { } block when there is one). No-op if listed.
add_mod() {
    python3 - "$1" "$2" <<'PY'
import re, sys
path, mid = sys.argv[1], sys.argv[2]
s = open(path).read()
if re.search(r'mod\s*=\s*' + re.escape(mid) + r'\s*,', s):
    sys.exit(0)
m = re.search(r'(^mods\s*\{.*?)(^\})', s, flags=re.S | re.M)
line = "    mod = %s,\n" % mid
s = s[:m.start(2)] + line + s[m.start(2):] if m else s + ("" if s.endswith("\n") or not s else "\n") + line
open(path, "w").write(s)
PY
}

# Remove "mod = ID," from a default.txt / mods.txt list. No-op if not listed.
remove_mod() {
    python3 - "$1" "$2" <<'PY'
import re, sys
path, mid = sys.argv[1], sys.argv[2]
s = open(path).read()
open(path, "w").write(re.sub(r'^[ \t]*mod\s*=\s*' + re.escape(mid) + r'\s*,[ \t]*\r?\n', '', s, flags=re.M))
PY
}

manifest_write() {
    local dir="$1" out="$2"
    python3 "$TOOLS/manifest.py" write "$dir" "$out"
}

manifest_check() {
    local dir="$1" manifest="$2"
    python3 "$TOOLS/manifest.py" check "$dir" "$manifest"
}

# Back one file up, or record that it was absent. NAME is the name under BAK.
backup_file() {
    local src="$1" bak="$2" name="$3"
    if [[ -f "$src" ]]; then
        cp -p "$src" "$bak/$name" || die "backup $src failed"
    else
        touch "$bak/.absent.$name" || die "backup marker for $name failed"
    fi
}

restore_file() {
    local src="$1" bak="$2" name="$3"
    if [[ -f "$bak/$name" ]]; then
        mkdir -p "$(dirname "$src")"
        cp -p "$bak/$name" "$src" 2>/dev/null || true
    elif [[ -f "$bak/.absent.$name" ]]; then
        rm -f "$src"
    fi
}

# What run.sh changes in a profile and puts back. A run that dies without its trap (kill -9, power loss) leaves
# $Z/$PENDING pointing at its backup, and the next run restores from it before it backs anything up.
PENDING=pzbutter-pending-restore

mark_pending() { local z="$1" bak="$2"; printf '%s\n' "$bak" > "$z/$PENDING.tmp" && mv "$z/$PENDING.tmp" "$z/$PENDING"; }

# Non-zero (pointer kept, files named) when any file could not be put back.
restore_run() {
    local bak="$1" z="$2" game="$3" f dst bad=""
    [[ -f "$bak/done" ]] || { echo "[restore] no complete backup at $bak" >&2; return 1; }
    if [[ -f "$bak/ProjectZomboid64.json" ]]; then
        cp -pT "$bak/ProjectZomboid64.json" "$game/ProjectZomboid64.json" || bad+=" ProjectZomboid64.json"
    fi
    for f in default.txt options.ini PZButter.properties latestSave.ini; do
        dst="$z/$f"; [[ "$f" == default.txt ]] && dst="$z/mods/default.txt"
        if [[ -f "$bak/$f" ]]; then
            cp -pT "$bak/$f" "$dst" || bad+=" $f"
        elif [[ -f "$bak/.absent.$f" ]]; then
            rm -f "$dst" || bad+=" $f"
        fi
    done
    # mod settings (ModOptions.ini, XEG_prefs, ThisIsYourLife gates ...) live in Lua/; the game rewrites them during a run
    # modprofile.* (json and txt) is the run's own output (profiler export): the runner collects it after the restore
    if [[ -d "$bak/Lua" ]]; then rsync -a --exclude='*_qa_*' --exclude='modprofile.*' "$bak/Lua/" "$z/Lua/" || bad+=" Lua/"; fi
    if [[ -n "$bad" ]]; then echo "[restore] FAILED for:$bad (backup: $bak)" >&2; return 1; fi
    rm -f "$z/$PENDING"
}

recover_pending() {
    local z="$1" game="$2" bak
    [[ -f "$z/$PENDING" ]] || return 0
    bak="$(<"$z/$PENDING")"
    echo "[restore] an earlier run was not restored; restoring from $bak"
    restore_run "$bak" "$z" "$game" || { echo "[restore] check the files by hand, then delete $z/$PENDING" >&2; return 1; }
}

# PIDs listening on a UDP port, one per line. Empty when free or unknown.
port_pids() {
    local port="$1"
    command -v ss >/dev/null 2>&1 || return 0
    ss -H -lunp "sport = :$port" 2>/dev/null \
        | grep -o 'pid=[0-9]*' \
        | cut -d= -f2 \
        | sort -u
}

# --- Proton (the Windows build under Steam Play) -----------------------------------------------------------------------
# No projectzomboid.sh: Steam starts ProjectZomboid64.exe, which reads vmArgs from ProjectZomboid64.json beside it; the game's
# profile folder (Zomboid) lives in the prefix; ZombieBuddy loads from its Workshop mod, so there is no -javaagent.
pz_detect_proton() { [[ ! -x "$PZ_DIR/projectzomboid.sh" && -f "$PZ_DIR/ProjectZomboid64.exe" ]]; }
pz_prefix_z() { echo "$(cd "$PZ_DIR/../.." && pwd)/compatdata/108600/pfx/drive_c/users/steamuser/Zomboid"; }
# the game process: PROTON=1 matches the wine process of the exe, else the native one
pz_pids() { if (( ${PROTON:-0} )); then pgrep -f '^S:.*ProjectZomboid64\.exe'; else pgrep -x ProjectZomboid6; fi; }
# a Linux path as the Windows JVM sees it (wine maps / to Z:)
pz_winpath() { printf 'Z:%s' "${1//\//\\}"; }
# A path inside the prefix's own C: drive as C:\..., any other as Z:\.... JFR checks its recording file through the Z: alias of the prefix and fails with
# "not able to write to file ...: No more files" (Proton update of 2026-12-04, C-177); C: works. Other flags (gc.log, -Xlog) accept either.
pz_cpath() {
    local c; c="$(realpath -m "$(cd "$PZ_DIR/../.." && pwd)/compatdata/108600/pfx/drive_c")"
    local p; p="$(realpath -m "$1")"
    if [[ "$p" == "$c"/* ]]; then p="${p#"$c"}"; printf 'C:%s' "${p//\//\\}"; else pz_winpath "$1"; fi
}
# pz_json_add FILE ARG...: appends JVM arguments to vmArgs (a later duplicate of a -X flag wins in the JVM)
pz_json_add() {
    local f="$1"; shift
    python3 - "$f" "$@" <<'PY'
import json, sys
f, args = sys.argv[1], sys.argv[2:]
d = json.load(open(f))
d["vmArgs"] = d.get("vmArgs", []) + args
json.dump(d, open(f, "w"), indent="\t")
PY
}
