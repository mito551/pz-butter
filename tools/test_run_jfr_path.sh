#!/usr/bin/env bash
# Run from tools/: bash test_run_jfr_path.sh
# pz_cpath: a path inside the Proton prefix's C: drive is passed to the JVM as C:\..., anything else as Z:\... (JFR fails to start on a Z:\ path into the
# prefix since the 2026-12-04 Proton update: "not able to write to file ...: No more files", C-177).
set -u
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
export PZ_DIR="$T/steamapps/common/ProjectZomboid"
mkdir -p "$PZ_DIR" "$T/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/Zomboid"
source ./runlib.sh
fail=0
want() { [[ "$1" == "$2" ]] || { echo "FAIL: got '$1', want '$2'"; fail=1; }; }
want "$(pz_cpath "$T/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/Zomboid/pzbutter-runs/r/game.jfr")" 'C:\users\steamuser\Zomboid\pzbutter-runs\r\game.jfr'
want "$(pz_cpath "$T/elsewhere/game.jfr")" "Z:${T//\//\\}\\elsewhere\\game.jfr"
(( fail == 0 )) && echo "test_run_jfr_path: ok"
exit "$fail"
