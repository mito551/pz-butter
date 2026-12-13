#!/bin/sh
# V-040 evaluator: run the REAL pzbutter.Zombies (compiled against the game jar) with fake
# zombie.* classes shadowing the real ones (fakes FIRST on the runtime classpath).
# Equivalent + bench in one process: java pzbutter.FakeZombieBench
set -e
cd "$(dirname "$0")/../.."   # repo root
PZ=${PZ:-$(python3 "$(dirname "${BASH_SOURCE[0]}")/../pzdir.py")}
OUT=$(mktemp -d)
ZOM=$(mktemp -d)
trap 'rm -rf "$OUT" "$ZOM"' EXIT

# 1) FakeTable first (jar-only dep), then fakes (compiled against the real jar for KahluaTable /
#    descriptors; never with Zombies on cp)
javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar" -d "$OUT" \
    tools/revival-bench/java/test/pzbutter/fakes/FakeTable.java
javac --release 25 -proc:none -cp "$OUT:$PZ/projectzomboid.jar" -d "$OUT" \
    tools/revival-bench/java/test/fakes/zombie/iso/IsoMovingObject.java \
    tools/revival-bench/java/test/fakes/zombie/characters/IsoZombie.java \
    tools/revival-bench/java/test/fakes/zombie/characters/IsoPlayer.java \
    tools/revival-bench/java/test/fakes/zombie/network/GameServer.java

# 2) the real unit, compiled against the REAL jar only 
javac --release 25 -proc:none -cp "$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$ZOM" \
    src/pzbutter/RevivalZombies.java

# 3) bench + equivalence runner (compiled with fakes + the compiled unit visible)
javac --release 25 -proc:none -cp "$OUT:$ZOM:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" -d "$OUT" \
    tools/revival-bench/java/test/pzbutter/FakeZombieBench.java

# 4) run: fakes shadow the real jar (cp order)
java -ea -cp "$OUT:$ZOM:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar" pzbutter.FakeZombieBench
