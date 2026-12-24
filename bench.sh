#!/usr/bin/env bash
# Microbenchmarks. Usage: ./bench.sh [repo dir whose src/ is measured] [parker|stamps|learner|widths|uislice|readset]
# With no unit: the frame clock's per-frame cost (FrameBench).
# Units: parker | stamps | learner | widths | soundgate | cutaway | splash | edge | plan | gate | luagate | replay | luafiles | dedupe | scenecull | simlod | spotted | cullsort | globals | statsget | vbosize | vboslots | glrecord | scratch | batch | calm | recalcmemo | bc3 | animskip (DeliveryBench); standalone: luglipaeth | lugliparse (Plan 41, Lugli's FL jar on the CP for these two only).
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
PZ_GAME="${PZ_GAME:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/tools/pzdir.py")}"
HERE="$(cd "$(dirname "$0")" && pwd)"
R="$(cd "${1:-$HERE}" && pwd)"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
O="$(mktemp -d)"
trap 'rm -rf "$O"' EXIT

mapfile -t SRC < <(find "$R/src" -name '*.java')
if [[ "${2:-}" == globals ]]; then   # Plan 29: standalone (DeliveryBench does not compile on every branch)
    "$JDK/bin/javac" --release 25 -cp "$CP" -d "$O" "${SRC[@]}" "$HERE"/bench/pzbutter/LuaGlobalsBench.java
    "$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "$O" >/dev/null   # bench what ships: @Guarded methods woven (Plan 38b D2)
    "$JDK/bin/java" -cp "$O:$CP" pzbutter.LuaGlobalsBench; exit
fi
if [[ "${2:-}" == owncost ]]; then   # own cost of target mods' handlers: original | shipped | new, one JVM per arm
    WS="$(python3 "$HERE/tools/pzdir.py" workshop)"; shift 2
    ZB="${ZB_JAR:-$(python3 "$HERE/tools/pzdir.py" zb)}"; CP="$PZ_GAME/projectzomboid.jar:$ZB"
    "$JDK/bin/java" -Xmx1g "$HERE/tools/HordeStub.java" stub "$PZ_GAME/projectzomboid.jar" "$O/pz-open.jar"   # as build.sh: the horde code needs it
    "$JDK/bin/javac" -J-Xmx1g --release 25 -nowarn -proc:none -cp "$O/pz-open.jar:$ZB" -d "$O" "${SRC[@]}" "$R"/mod/PZButter_EvolvingTraitsWorld/tools/java/*.java "$HERE"/bench/pzbutter/OwnCostBench.java
    "$JDK/bin/java" -Xmx1g "$HERE/tools/GuardWeave.java" "$CP" "$O" >/dev/null
    J=("$JDK/bin/java" -Xms1g -Xmx1g -ea:pzbutter... -Drepo="$R" -Dworkshop="$WS" --enable-native-access=ALL-UNNAMED -cp "$O:$CP:$PZ_GAME/*" pzbutter.OwnCostBench)
    cd "$PZ_GAME"   # Kahlua reads stdlib from the working directory
    for t in "${@:-gs}"; do
        "${J[@]}" replay "$t"
        for round in 1 2; do for every in 0 50; do for arm in original shipped new; do "${J[@]}" time "$t" "$arm" "$every"; done; done; done
    done
    exit
fi
if [[ "${2:-}" == roomsquares || "${2:-}" == windgate ]]; then   # Plan 32: standalone benches
    B=RoomSquaresBench; [[ "$2" == windgate ]] && B=WindGateBench
    "$JDK/bin/javac" --release 25 -nowarn -cp "$CP" -d "$O" "${SRC[@]}" "$HERE"/bench/pzbutter/$B.java
    "$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "$O" >/dev/null   # bench what ships: @Guarded methods woven (Plan 38b D2)
    "$JDK/bin/java" -cp "$O:$CP" pzbutter.$B; exit
fi
if [[ "${2:-}" == luglipaeth || "${2:-}" == lugliparse ]]; then   # Plan 41: Lugli comparison benches
    LUGLI="$(python3 "$(dirname "${BASH_SOURCE[0]}")/tools/pzdir.py" workshop)/3787104045/mods/Lugli_FastLoading/42.20/media/java/client/FastLoading.jar"
    B=LugliPaethBench; [[ "$2" == lugliparse ]] && B=LugliParseBench
    "$JDK/bin/javac" --release 25 -nowarn -cp "$CP:$LUGLI" -d "$O" "${SRC[@]}" "$HERE"/bench/pzbutter/$B.java
    "$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "$O" >/dev/null   # bench what ships: @Guarded methods woven (Plan 38b D2)
    "$JDK/bin/java" -cp "$O:$CP:$LUGLI" pzbutter.$B; exit
fi
"$JDK/bin/javac" --release 25 -cp "$CP" -d "$O" "${SRC[@]}" "$HERE"/bench/pzbutter/*.java
"$JDK/bin/java" "$HERE/tools/GuardWeave.java" "$CP" "$O" >/dev/null   # bench what ships: @Guarded methods woven (Plan 38b D2)
if [[ "${2:-}" == ecs ]]; then "$JDK/bin/java" -cp "$O:$CP" pzbutter.EcsBench
elif [[ -n "${2:-}" ]]; then "$JDK/bin/java" -cp "$O:$CP" pzbutter.DeliveryBench "$2"
else "$JDK/bin/java" -cp "$O:$CP" pzbutter.FrameBench; fi
