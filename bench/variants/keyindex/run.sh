#!/usr/bin/env bash
# Usage: run.sh <dir with Impl.java Test.java Bench.java> test|bench
set -euo pipefail
D="$(cd "$1" && pwd)"; O="$(mktemp -d)"; trap 'rm -rf "$O"' EXIT
cp "$(dirname "$0")/Test.java" "$(dirname "$0")/Bench.java" "$O/" 2>/dev/null || true
cp "$D/Impl.java" "$O/"
[ -f "$D/Test.java" ] && cp "$D/Test.java" "$O/"; [ -f "$D/Bench.java" ] && cp "$D/Bench.java" "$O/"
/usr/lib/jvm/java-25-openjdk/bin/javac --release 25 -nowarn -d "$O" "$O"/*.java
/usr/lib/jvm/java-25-openjdk/bin/java -ea -cp "$O" $([ "$2" = test ] && echo Test || echo Bench)
