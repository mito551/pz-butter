#!/usr/bin/env bash
# superops A/B in one session (C-172): arms alternate per rep, one JVM per cell. Only while no game runs. usage: tools/sobench.sh [warmS] [rounds] [n] [reps]
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ="${PZ_GAME:-/home/mitori/.steam/steam/steamapps/common/ProjectZomboid}"
CP="$HERE/build/test-classes:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar"
for rep in $(seq "${4:-3}"); do
  for w in W1 W2 W3; do
    for arm in stock x:lg+et x:lg+et+so xf:lg+et+so xf:so; do
      nice -n 19 /usr/lib/jvm/java-25-openjdk/bin/java -Duser.home=/tmp/lsbench-home -cp "$CP" pzbutter.LuaSuperOpsBench "$arm" "$w" "${1:-20}" "${2:-9}" "${3:-20000}" 2>&1 | grep -v "^\[PZButter\]\|^WARNING" | cut -c1-60
    done
  done
done
