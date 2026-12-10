#!/usr/bin/env bash
# C-190: tools/run.sh inside a headless gamescope (no monitor, fixed nested refresh), to see whether the Proton game paces to a steady vsync there.
#   HZ=120 W=1920 H=1080 tools/headless-run.sh <run.sh arguments>
# The child gets gamescope's own Xwayland as DISPLAY; PZB_HEADLESS=1 keeps run.sh off the real Wayland socket and clipboard.
set -euo pipefail
HZ=${HZ:-120} W=${W:-1920} H=${H:-1080}
command -v gamescope >/dev/null || { echo "headless-run: gamescope not installed (dnf install gamescope)" >&2; exit 1; }
here=$(cd "$(dirname "$0")" && pwd)
exec env -u DISPLAY -u XAUTHORITY -u WAYLAND_DISPLAY PZB_HEADLESS=1 \
    gamescope --backend headless -W "$W" -H "$H" -w "$W" -h "$H" -r "$HZ" -- "$here/run.sh" "$@"
