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

- [ ] Task 1 — golden vectors + Num/Cone/Rays
- [ ] Task 2 — Tiles + Vis
- [ ] Task 3 — Lua side
