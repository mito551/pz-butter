# Plan 21 progress ledger — PZButter_ZombieVisibilityFix

Environment note (2026-11-19): the Steam library moved from
/home/mitori/Sonic/SteamLibrary to ~/.local/share/Steam. Working paths on this
machine: game `~/.local/share/Steam/steamapps/common/ProjectZomboid` (Windows
layout, jar revision 3d39148846 = 42.22), workshop
`~/.local/share/Steam/steamapps/workshop/content/108600`. The Sonic defaults in
the repo's shared tools are dead paths on this machine; build.sh needs
`PZ_GAME` set. Repo-root `./build.sh` and `tools/test_lua.sh` are run with
`PZ_GAME`/`PZ_WORKSHOP` pointing there.

## Decision inventory (low-probability-variants round, written before implementing)

Hot-path units named by the plan: `Vis.zvfZombie`, `Rays.subtile`, `Tiles.flags`.

Settled (the plan fixes them; variants get them as requirements):
- number rules (doubles, luaMod formula, key formula, casts at game boundaries)
- statement order, constants, cache rules, early returns (statement-by-statement port)
- zvfZombie return contract (0 / -1 / -2 / -3 / stag unchanged)
- tile cache counters: 16,384 whole-cache wipe, door tiles capped at 256, -1 = Lua nil
- tile lookup through the `Rays.TileSource` interface
- `Vis`/`Tiles` class split and every @LuaMethod signature

Open points (my choice, percentile p = how often I would write it that way):

| Unit | Point | My choice | p |
|---|---|---|---|
| Tiles.flags | cache map type | boxed `HashMap<Long,Integer>` (the plan's declared first version) | 80% |
| Tiles.flags | cached-value probe | single `get`, null = absent (Integer 0 is a real cached value) | 90% |
| Tiles.flags | 16,384 wipe | `cache.clear()` in place | 70% |
| Vis.zvfZombie | per-frame "unset" values | boxed `Double` fields, null = Lua nil | 70% |
| Vis.zvfZombie | look vector | one shared `Vector2` field, like the Lua upvalue `outLookVec` | 90% |
| Vis.zvfZombie | iSeeYou | separate private method mirroring the Lua local | 75% |
| Rays.subtile | walk state | all locals, no allocation in the loop | 85% |

Rays.subtile has no genuinely open point left once the interface and the
statement port are fixed; the variants round for it is skipped for that reason.

Benchmarkable without the game: the Tiles cache-map choice (pure data structure,
synthetic keys). zvfZombie needs IsoZombie/IsoPlayer game objects and recorded
inputs, which only a game run provides (controller step 4); the inventory above
is what its variants round will vary.

## Tasks

- [x] Task 1 — golden vectors + Num/Cone/Rays (9f5812f)
- [x] Task 2 — Tiles + Vis (c3afd54)
- [x] Task 3 — Lua side (b490b09)

## Variants round (the one offline-benchmarkable open point: the Tiles cache map)

Scope note: `Vis.zvfZombie` needs game objects and recorded inputs (controller step 4);
its open points are inventoried above for that round. `Rays.subtile` has no open point
left (the interface and the statement port fix the walk), so its round is skipped.
Subagent spawning was available but disproportionate for a single data-structure point;
the caller's fallback (self-implemented variants, sequentially) was used.

Bench: `tools/java/test/ZvfCacheBench.java` (committed first, 4598354), scenarios fixed
before the variants: build = 16,000 puts; walk = 2,000,000 gets (hot path);
trim = one pass removing ~30%. Warm-up plus 7 recorded rounds, median; identical seeded
operation sequences; a HashMap oracle asserts every get, the trim count and the survivors.

Verbatim medians (this machine, serial runs):

| Candidate (target p) | round | build | walk | trim |
|---|---|---|---|---|
| BoxedMap (mine, p80) | 1 | 1812us | 104774us | 1183us |
| BoxedMap | 2 | 1030us | 100780us | 747us |
| LongIntMap (A, ~p27) | 1 | 709us | 50417us | 133us |
| LongIntMap (A) | 2 | 739us | 47443us | 133us |
| SortedLongIntMap (B, ~p8) | 1 | 12530us | 157142us | 59us |
| SortedLongIntMap (B) | 2 | 12355us | 165118us | 61us |

Decision: variant A (LongIntMap) replaces the boxed HashMap — faster in every scenario
in both rounds (walk 51.9%/52.9%, build 60.9%/28.3%, trim 88.8%/82.2%), oracle-clean,
so the ≥5%-on-two-consecutive-rounds rule is met with no slower scenario. Wired into
Tiles (9575073 + follow-up). Variant B wins only the trim; slower everywhere else, so
it is discarded with its branch. Both variant branches (zvf-varA merged, zvf-varB
deleted) followed VARIANT.md-first commits.
