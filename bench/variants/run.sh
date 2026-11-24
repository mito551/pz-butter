#!/usr/bin/env bash
# Plan 31 R5 harness for the pure units (bone, memo, chunks, circle). Usage: run.sh <dir with Impl.java, Test.java, Bench.java> [bench]. Impl.java in this tree is the interface stub.
set -euo pipefail
JDK="${JDK:-/usr/lib/jvm/java-25-openjdk}"
D="$(cd "$1" && pwd)"; O="$(mktemp -d)"; trap 'rm -rf "$O"' EXIT
"$JDK/bin/javac" --release 25 -nowarn -d "$O" "$D"/Impl.java "$D"/Test.java "$D"/Bench.java
"$JDK/bin/java" -ea -cp "$O" Test
[ "${2:-}" = bench ] && "$JDK/bin/java" -Xms256m -Xmx256m -XX:+UseSerialGC -cp "$O" Bench
exit 0
