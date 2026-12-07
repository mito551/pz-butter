#!/usr/bin/env bash
# run.sh --fps: dry-run prints the options.ini edits; a bad value exits 2.
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
fail=0
expect() { # want, args...
    local want="$1"; shift
    local out; out="$(bash "$HERE/run.sh" --scene S3 --list bare --save Sandbox/x --dry-run "$@" 2>&1 | grep '^\[fps\]')"
    if [[ "$out" != "[fps] options.ini: $want" ]]; then echo "FAIL ($*): got '$out', want '$want'"; fail=1; fi
}
expect "frameRate=244 uncappedFPS=false vsync=false"
expect "frameRate=244 uncappedFPS=false vsync=false" --fps uncapped
expect "frameRate=120 uncappedFPS=false vsync=false" --fps 120
expect "uncappedFPS=false vsync=true" --fps vsync
bash "$HERE/run.sh" --scene S3 --list bare --save Sandbox/x --dry-run --fps 30x >/dev/null 2>&1
rc=$?
if (( rc != 2 )); then echo "FAIL: --fps 30x exited $rc, want 2"; fail=1; fi
(( fail == 0 )) && echo "test_run_fps: ok"
exit "$fail"
