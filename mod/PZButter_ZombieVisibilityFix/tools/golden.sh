#!/bin/sh
# Regenerates tools/java/test/golden/*.txt from the target mod's own Lua lines.
# The mod's lines are not committed; the .txt files hold numbers only.
# The extracted lines must be pure (no game state beyond the prelude), which
# holds for 279-343, 415-510, 800-880, 885-917 of this exact file version.
set -e
cd "$(dirname "$0")/.."

ZVF_SRC=${ZVF_SRC:-$HOME/.local/share/Steam/steamapps/workshop/content/108600/3814073243/mods/ZombieVisibilityFix/42/media/lua/client/ZombieVisibilityFix_init.lua}
size=$(wc -c < "$ZVF_SRC")
if [ "$size" != 45703 ]; then
    echo "golden.sh: target changed ($size bytes, expected 45703); refusing to run" >&2
    exit 1
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

{
    cat tools/golden_prelude.lua
    sed -n '279,343p;415,510p;800,880p;885,917p' "$ZVF_SRC"
    cat tools/golden_driver.lua
} > "$OUT/golden.lua"

mkdir -p tools/java/test/golden
luajit "$OUT/golden.lua" \
    tools/java/test/golden/subtile.txt \
    tools/java/test/golden/hard.txt \
    tools/java/test/golden/stairs.txt \
    tools/java/test/golden/cone.txt

wc -l tools/java/test/golden/*.txt
