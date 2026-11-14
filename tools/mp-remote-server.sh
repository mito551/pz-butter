#!/usr/bin/env bash
# MP_SERVER_CMD for tools/mp.sh: the bench server runs on another machine over ssh, the client stays local.
#   MP_REMOTE=user@host MP_SERVER_HOST=<its LAN IP> MP_SERVER_CMD=tools/mp-remote-server.sh tools/mp.sh --scene M1 ...
# mp.sh feeds this script's stdin (the server console) and reads its stdout (console.txt). The bench save, server ini
# and PZ Butter build are copied over first; the server's logs come back after it stops. Nothing is deleted on either side.
set -u
H="${MP_REMOTE:?set MP_REMOTE=user@host}"
N="${MP_BENCH_NAME:?run through tools/mp.sh}"
P="${MP_BENCH_PORT:-16261}"
Z="${Z:-$HOME/Zomboid}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
RZ="${MP_REMOTE_Z:-Zomboid}"                                   # relative to the remote home
RG="${MP_REMOTE_GAME:-.local/share/Steam/steamapps/common/Project Zomboid Dedicated Server}"   # the Linux Dedicated Server app (380870)
RCLIENT="${MP_REMOTE_CLIENT:-.local/share/Steam/steamapps/common/ProjectZomboid/projectzomboid}"   # where the laptop keeps ZombieBuddy.jar
STEAM="${MP_SERVER_STEAM:-1}"
# the java on the remote outlives a killed ssh and keeps the UDP ports: stop this server by its name when the wrapper ends
trap 'ssh -o BatchMode=yes "$H" "pkill -f \"servername $N -admin\"" >/dev/null 2>&1' EXIT
ssh -o BatchMode=yes "$H" "bash -c 'mkdir -p ~/$RZ/Saves/Multiplayer ~/$RZ/Server ~/$RZ/mods ~/$RZ/pzbutter'" || exit 1
rsync -a "$Z/Saves/Multiplayer/$N/" "$H:$RZ/Saves/Multiplayer/$N/" || exit 1
rsync -a "$Z/Server/$N.ini" "$H:$RZ/Server/" || exit 1
rsync -a "$Z/PZButter.properties" "$H:$RZ/PZButter.properties" || exit 1
[[ -d "$HERE/build/mod/PZButter" ]] && rsync -a "$HERE/build/mod/PZButter/" "$H:$RZ/mods/PZButter/"
ssh -o BatchMode=yes "$H" "bash -c 'cd \"\$HOME/$RG\" && [ -f ZombieBuddy.jar ] || cp \"\$HOME/$RCLIENT/ZombieBuddy.jar\" . ; export LD_LIBRARY_PATH=\$PWD/linux64:\$PWD:\$PWD/jre64/lib && exec ./jre64/bin/java -Djava.awt.headless=true -Xms2048m -Xmx2048m -XX:+UseZGC -Dzomboid.steam=$STEAM -Dzomboid.znetlog=1 -Djava.library.path=linux64/ -XX:-OmitStackTraceInFastThrow -Djava.security.egd=file:/dev/urandom -javaagent:./ZombieBuddy.jar -cp java/.:java/projectzomboid.jar zombie.network.GameServer -servername $N -adminusername admin -adminpassword ${MP_PASSWORD:-pzbutter} -cachedir \$HOME/$RZ -port $P'"
rc=$?
for f in ticks.out hitches.out net-server.out; do
    rsync -a "$H:$RZ/pzbutter/$f" "$Z/pzbutter/" 2>/dev/null || true
done
exit "$rc"
