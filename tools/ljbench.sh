#!/usr/bin/env bash
# luaJit microbenchmark (C-172): arms alternate, one JVM per arm and workload, 3 JVMs each. Only while no game runs.
# usage: [CLASSES=dir] tools/lsbench.sh [warmSeconds] [rounds] [n]    (CLASSES defaults to build/test-classes from ./build.sh)
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ="${PZ_GAME:-/home/mitori/.steam/steam/steamapps/common/ProjectZomboid}"
CP="${CLASSES:-$HERE/build/test-classes}:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar"
for rep in 1 2 3; do
  for w in W1 W2 W3; do
    for arm in stock woven fused jit jit+fused; do
      nice -n 19 /usr/lib/jvm/java-25-openjdk/bin/java -Duser.home=/tmp/lsbench-home -cp "$CP" pzbutter.LuaSuperOpsBench "$arm" "$w" "${1:-20}" "${2:-9}" "${3:-20000}" 2>&1 | grep -v "^\[PZButter\]\|^WARNING"
    done
  done
done
