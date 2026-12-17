#!/usr/bin/env bash
# luaJit microbenchmark (C-172): arms alternate, one JVM per arm and workload, 3 JVMs each. Only while no game runs.
# usage: [CLASSES=dir] [WL="W2 W2i"] [ARMS="stock jit"] [JOPTS="-XX:..."] tools/lsbench.sh [warmSeconds] [rounds] [n]    (CLASSES defaults to build/test-classes from ./build.sh)
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PZ="${PZ_GAME:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/pzdir.py")}"
CP="${CLASSES:-$HERE/build/test-classes}:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar"
for rep in 1 2 3; do
  for w in ${WL:-W1 W2 W3}; do
    for arm in ${ARMS:-stock woven jit}; do
      nice -n 19 /usr/lib/jvm/java-25-openjdk/bin/java ${JOPTS:-} -Duser.home=/tmp/lsbench-home -cp "$CP" pzbutter.LuaBench "$arm" "$w" "${1:-20}" "${2:-9}" "${3:-20000}" 2>&1 | grep -v "^\[PZButter\]\|^WARNING"
    done
  done
done
