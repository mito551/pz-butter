#!/usr/bin/env bash
# C-071: tools/bench/run.sh stock|woven  (needs the installed Atmospherics and Viewpoint jars; compiles into a temp dir)
set -euo pipefail
MOD_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
PZ_GAME="${PZ_GAME:-$HOME/.steam/steam/steamapps/common/ProjectZomboid}"
CP="$PZ_GAME/projectzomboid.jar:$PZ_GAME/ZombieBuddy.jar"
WS="$HOME/.local/share/Steam/steamapps/workshop/content/108600"
TARGETS="$(find "$WS/3843942344" -name 'ViewpointAtmospherics.jar' | head -1):$(find "$WS/3809306528" -name 'Viewpoint.jar' | head -1)"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
javac --release 25 -cp "$CP" -d "$T" $(find "$MOD_DIR/tools/java/atm" -name '*.java')
javac --release 25 -cp "$T:$CP:$TARGETS" -d "$T" $(find "$MOD_DIR/tools/java/test" -name '*.java') "$MOD_DIR/tools/bench/TypeBench.java"
java -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading --sun-misc-unsafe-memory-access=allow -cp "$T:$CP:$TARGETS" TypeBench "$1" 2>&1 | grep -v '^\[ZB\]'
