# Variant A — the Tiles cache map

Round: Plan 21 low-probability variants (open point: cache map type; my p for the
shipped boxed HashMap was 80%, this variant aims at about p/3 = 27%).

## Choices

| Open point | Options I would normally rank (percentile) | Picked here |
|---|---|---|
| cache map type | boxed HashMap (80%) > open-addressing long[]+int[] linear probe (15%) > sorted arrays (1%) > nested bucket arrays (1%) | open addressing: one long[] keys + one int[] vals, linear probing, power-of-two capacity, grows at 0.66 load |
| absent value | Optional (rare), Integer null (with boxed map, 60%), sentinel int (35%) | Integer.MIN_VALUE (the settled bench contract) |
| probing | linear (60%) > double hash (25%) > quadratic (10%) | linear (cache-friendly) |
| resize | rehash-all on put when load exceeded (70%) > incremental (2%) | rehash-all on the next put after crossing the threshold |
| removal | tombstones (40%) > Robin Hood backshift (5%) > rebuild (30%) | tombstones (0x7FFF... marker), backshift-free |
| trim iteration | iterator object (50%) > index scan of the arrays (40%) | direct array scan (keys[] holds live/tombstone/empty states) |

Target percentile overall: ~27% (the uncommon-but-sane primitive map).

## Contract (settled by the bench, not varied)

put/get/remove/size/clear/removeNotMatching with -1-free stored values (0..4),
Integer.MIN_VALUE = absent; identical operation sequences as every other candidate.

## Correctness

The bench's oracle HashMap asserts every get, the trim count and the post-trim
size and contents, 7 recorded rounds plus warm-up.
