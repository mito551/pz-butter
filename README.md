# Butter Smooth Frames

**Does bare minimum to give you the bare maximum!**

Butter Smooth Frames is a minimalistic optimizer for Project Zomboid Build 42. It changes what costs you frames and loading time, and leaves the rest of the game alone. It is Java code, loaded by [ZombieBuddy](https://github.com/zed-0xff/ZombieBuddy) and patching the game at runtime.

One mod covers sound, lighting, wall cutaways, weather, zombie updates, vehicles, UI redraws, texture memory and loading. Features that share building blocks form a part, and each part has one switch (listed [below](#what-it-covers)). Bug fixes have no switch and are always on. It installs with the profile my testing found best, and also targets some popular mods (including Project Viewpoint).

Three groups of mods are listed below: [mods that inspire Butter Smooth Frames](#mods-that-inspire-butter-smooth-frames), [mods that get optimizations](#mods-that-get-optimizations) and [mods it is made compatible with](#mods-it-is-made-compatible-with).

## Vanilla vs PZ Optimization vs Butter Smooth Frames

| Scene | Metric | Vanilla | PZ Optimization | Butter Smooth Frames |
|---|---|---|---|---|
| S3 (town walk) | p50 frame ms | TBD | TBD | TBD |
| S3 (town walk) | p99 frame ms | TBD | TBD | TBD |
| S3 (town walk) | 1% low fps | TBD | TBD | TBD |
| S6 (horde) | p99 frame ms | TBD | TBD | TBD |
| Boot | seconds to main menu | TBD | TBD | TBD |
| Load | seconds to playable | TBD | TBD | TBD |

<sub>Test machine: Intel Core i7-8700K (6 cores, 12 threads) at 3.7 GHz, NVIDIA GeForce RTX 3080, 16 GB RAM, Fedora Linux 45, Project Zomboid Build 42.22 on Proton Experimental, vanilla game with no other mods. Three runs per setting, median shown.</sub>

### Component microbenchmarks

Offline JDK 25 / LuaJIT microbenchmarks of individual optimized paths on Build 42.23 (median across repeated runs on an idle CPU). These measure each isolated function or patch, not whole-frame FPS.

| Area | Metric | Before | After | Faster |
|---|---|---:|---:|---:|
| `UIElement.DrawText` | 5-deep UI coordinate resolve + dispatch | 136.65 ns | 18.41 ns | −86.5 % |
| `IsoMetaGrid.getBuildingsIntersecting` | Multi-cell query (25 buildings) | 5799.6 ns | 2200.9 ns | −62.1 % |
| `hotsaveIntervalSec` | 2 MB bulk write / 200-job sweep | 6.62 ms / 610.8 ns | 0.54 ms / 4.01 ns | −91.8 % / −99.3 % |
| `corpseFliesCap` | 25×25 `CorpseCount` chunk scan | 2995.5 ns | 1553.4 ns | −48.1 % |
| `gridStackInterval` / `roofHideDebounceFrames` | `shouldRun` skip / `debounce` | 2.871 / 1.879 ns | 1.458 / 1.003 ns | −49.2 % / −46.6 % |
| `luaFrameKeep` | Coroutine / `LuaCallFrame` call loop | 33.77 ms | 23.13 ms | −31.5 % |
| `soundTickHz` | `SoundTick.shouldSkip` (2000/frame) | 4.705 ns | 3.253 ns | −30.9 % |
| `modClassReadAhead` | 4k class list / 4-thread read-ahead | 2.06 / 1.39 ms | 0.80 / 0.90 ms | −61.2 % / −35.3 % |
| `bootCanonCache` | Load 4k / hit 12k / `PZFolder` fill 4k | 3.85 / 2.18 / 3.57 ms | 2.39 / 1.30 / 1.38 ms | −37.9 % / −40.4 % / −61.3 % |
| `aotCache` | Unsigned jar (1500 cls) / manifest / flags / shapes | 21.61 / 8.00 / 4.72 / 320.14 ms | 4.42 / 0.060 / 0.066 / 6.84 ms | −79.5 % to −99.3 % |
| `luaJavaFast` / `luaJavaConvertCache` | Lua `ArrayList:get` / `size` (vs stock) & `LuaConvert` identity | 65.11 / 48.00 / 6.47 ns | 18.55 / 19.15 / 4.20 ns | −71.5 % / −60.1 % / −35.1 % |
| `EdgeTest` / `GridObjects` | 8-object square edge check (single-pass `ArrayList`) | 19.33 ns | 14.00 ns | −27.6 % |
| `ItemContainer` (`findItemOnce`) | `getCount` / `getCountRecurse` / `getFirstRecurse` / `getBestRecurse` / `getItemFromType` | 262 / 444 / 362 / 446 / 601 ns | 95 / 257 / 224 / 270 / 414 ns | −31.1 % to −63.6 % |
| `IsoCell` (`cutawayFast`) | `CanBuildingSquareOccludePlayer` (12 buildings) | 32.05 ns | 16.36 ns | −49.0 % |
| `IsoGridSquare` (`cutawayFast`) | `hasGrassLike` / `getWall` (6 objects) | 7.10 / 11.55 ns | 5.30 / 7.12 ns | −25.4 % / −38.3 % |
| Last Ones Standing (`PZButter_LastOnesStanding`) | Zone filter (10% / 30% match) & LuaJIT `selfPairs` (empty / 500-key) | 6.02 / 4.40 ms & 49.23 / 67.67 ms | 3.04 / 3.15 ms & 22.45 / 37.13 ms | −49.5 % / −28.3 % & −54.4 % / −45.1 % |
| Repairable Windows (`modRepairableWindows`) | Sprite map build (20k sprites, Java direct vs table scan) | 3.37 ms | 1.46 ms | −56.6 % |

## What it covers

Every part below is on by default and has one switch. Switching a part off puts that whole area back to the game's own behaviour. A part may also offer a few choices where you can see or hear a difference (at most three per part). If one feature inside a part fails, it switches itself off and the rest of the part keeps running.

**Rendering**

- **Frame pacing:** an even frame clock, VRR and vsync handling, input read as late as possible, smooth driving look, camera and zoom easing.
- **Lighting:** light lookups done once per frame, light switches, lighting thread rate, lighting reads spread over cores.
- **Chunk textures:** chunk texture baking and its scheduler, glass and translucent tiles, a bake budget that follows the GPU's load.
- **Cutaways, roofs and trees:** the cutaway walk, roof hiding, the buildings-in-front scan, tree cutaway and tree redraws, wind sway detail.
- **Weather:** rain splashes and rain tiles, the weather mask, puddles, fog.
- **GPU work:** fewer GPU state changes, batched texture atlases, persistent vertex buffers, steady texture uploads and mipmaps, shader warm-up.
- **Characters on screen:** animation and skinning work spread over cores, distant and idle zombie animations skipped, model and body caches, the zombie model add budget.
- **Line of sight:** player and zombie sight checks, occlusion counts, the visibility polygon.

**Simulation**

- **Zombies, animals and vehicles:** level of detail for distant entities, entity updates spread over cores, spawns spread over time, idle vehicle animations skipped.
- **Faster lookups:** the game's repeated questions (items, body parts, enums, properties, action conditions) answered from a cache.
- **World streaming:** chunk loading and saving, the chunk handoff while driving, other mods' square and chunk handlers run a little later, nearest first (`squareDefer`, which covers Let Me Drive!'s smoothing; its GC shield is covered by the Lua engine part, and its speed limit, zoom cap and handler shedding are not covered).
- **Sound:** ambience and zombie sound updates, world-sound cleanup, hearing, the audio limiter, the FMOD slot-exhaustion crash.

**Lua**

- **Lua budget:** a per-frame time budget for mods' Lua, with its own rules file and its own switches (see [SETTINGS.md](SETTINGS.md)).
- **Lua engine:** a faster Lua interpreter: patterns, event dispatch, Java calls and conversions, table and string handling.
- **Logs and file writes:** throttled mod file writes, log de-duplication, repeated errors shown once.

**Interface**

- **UI and map:** windows that did not change are drawn from a recorded draw list (tooltips always run live), text width and tooltip caches, faster map streets and visited areas, mod options.

**Loading**

- **Start-up settings:** JIT and class-cache tuning, garbage collector settings applied at launch.
- **Load from cache:** boot and load work kept on disk between starts (file lists, model and texture paths, compressed textures, shaders).
- **Load in parallel:** mods, scripts, tile packs, animations and models read and prepared on several cores.
- **Faster file reading:** faster decoders for scripts, maps, depth maps, PNGs and textures, with texture compression.
- **Start screens:** shorter logo and loading screens, no click-to-start.

**System**

- **CPU and GPU power:** game threads kept on the right cores, the GPU kept at a steady clock.
- **Memory:** memory pools and the heap adjusted to the game's use.

**Server**

- **Server and network:** a faster dedicated server and smoother remote vehicles.

**Shared building blocks**

Parts do not repeat each other's work: they share one per-frame time budget, one idle-time queue, one worker pool, one "nearest player" answer per object per frame, one copy of the GPU state, one cache folder and one picture-quality governor. The governor has one choice of its own: whether it may lower picture quality to hold the frame rate.

**Always on (no switch)**

- **Bug fixes:** crash guards (missing models, door toggles, container sends, chat icons, Lua pools, dropped items), the glove box, zombies facing nowhere, blood fade, flies, electricity levels.
- **Zombie visibility:** the player's vision cone is no longer misleading. Butter Smooth Frames does this itself; the Zombie Visibility Fix mod is not needed, and when it is enabled too, its work is done once, not twice.
- **Patches for other mods:** they turn on by themselves when their mod is enabled and stay off when it is not. See [mods that get optimizations](#mods-that-get-optimizations).

Every setting is listed in [SETTINGS.md](SETTINGS.md).

## For mod authors

If Butter Smooth Frames patches your mod and you don't want it to, or - god forbid - contains your code - please let me know and I will remove it. I would gladly share any code that optimizes your mods so that you can integrate on your side, and remove it from my mod. 

## FAQ

**Do I need anything besides ZombieBuddy?** No. Butter Smooth Frames is a Java preload mod that ZombieBuddy loads. On the first start ZombieBuddy asks you to approve it; approve it and trust the author, since ZombieBuddy registers a preload only for a signed, trusted author.

**What does it change in the game?** It patches game methods in memory; no game files are modified. Most features return the same result with less work. The ones that change what you see or hear (for example `audioLimiter`, `cutawayRadius`) say so in [SETTINGS.md](SETTINGS.md).

**How do I turn one feature off?** Set its key to `false` in `~/Zomboid/PZButter.properties` (read once at start). The optional extras are also in Options > Mods, each with its key in the tooltip. `enabled=false` turns everything off and the game runs stock.

**Can I run it with PZ Optimization, PzPerformanceFixes, Tempo or another optimizer?** You can, but you shouldn't: their patches can overlap and conflict. Set `modCompat=report` to list the overlaps in the console; `auto` switches off the overlapping Butter Smooth Frames patch. The report covers the ZombieBuddy patches only: the class-file rewrites of the PZO-inspired keys are not listed there and `auto` cannot switch them off. One exception: Lugli - Optimizations and Lugli - Fast Loading. With either installed, each part both mods have runs on the faster side only (`lugliCoord`, on by default).

**How are the numbers measured?** Every frame is timed (`frames.out`) and each feature is judged by an A/B run of a scripted scene, comparing p50, p99 and 1% low frame times plus boot and load time, not by feel. A feature is on by default only if it is a clear win or the tradeoff holds up in testing.

**Is it a copy of those mods?** No. It is clean-room: written from behaviour descriptions and the game's own bytecode, with none of their code. If any code overlaps, that's not intentional.

**How do I remove it?** Unsubscribing does not remove everything. Cache files (woven game classes, the AOT cache) stay under `~/Zomboid/pzbutter/`; delete that folder by hand after uninstalling. If you use `wovenJar`, read the [warning under Settings](#settings) first.

**I wrote a mod you patch. Can I opt out or get the code?** Yes to both. See [For mod authors](#for-mod-authors).

## How it works

- **Loading.** Butter Smooth Frames is a ZombieBuddy preload mod: a Java jar whose patches are applied to the game's classes in memory at start. No game code is copied, modified on disk or decompiled into the jar.
- **Patches.** Each feature is a small patch on one game method or a few. It either skips work whose result cannot have changed, does the same work with fewer calls, or spreads work over frames under a time budget. A feature that changes output is documented as such in [Settings](#settings).
- **Switches.** Each part has one key in `~/Zomboid/PZButter.properties`, read once at start. A part that is off leaves the game's own behaviour in place. Options > Mods lists only the trade-offs, each with its key in the tooltip; most of them are off by default, so unticked boxes there do not mean that the mod is off.
- **Lua.** Mod Lua is timed per function. A Lua time budget (`LuaBudget`) can throttle callers that overrun, a retained-UI layer redraws windows from a recorded draw list when nothing they read has changed, and mod file writes can be batched.
- **Frames.** Frame work is measured every frame (`frames.out`), so a change is judged on frame-time percentiles from a scripted run, not on how the game feels.
- **Checks.** Each feature must pass the self-tests (`./build.sh`) and an A/B run in the game before it is switched on by default.
- **Compatibility.** `modCompat` finds other Java mods that patch the same game method and can switch the overlapping Butter Smooth Frames patch off.

## Requirements

- Project Zomboid Build 42.21 or later.
- ZombieBuddy, installed and enabled as its own instructions describe.
- Optional: ZombieBuddy Extensions, for hosting a multiplayer game from the menu.

## Install from source

Building needs JDK 25 and a local Project Zomboid install.

```sh
./build.sh --install
```

This builds the mod, runs the self-tests, and copies the mod to `~/Zomboid/mods/PZButter`. It refuses to overwrite a `PZButter` folder that it did not install itself. Then enable **ZombieBuddy** and **PZ Butter** in the game's mod list.

`build.sh` finds the JDK and the game through two environment variables, with these defaults:

| Variable | Default |
|---|---|
| `JDK` | `/usr/lib/jvm/java-25-openjdk` |
| `PZ_GAME` | the Project Zomboid install dir, `<Steam library>/steamapps/common/ProjectZomboid/projectzomboid` on a typical Linux install. The default built into `build.sh` is a fixed path on this repo's development machine; set your own when it differs |

## Settings

The settings file has the master switch `enabled`, one switch per part (see [What it covers](#what-it-covers); `false` puts that part back to the game's own behaviour), the few choices each part offers, and one `overrides` line for everything else (`+id`, `-id`, `id=value`), including the switch for each patch of another mod. Every setting, its default and what it changes is listed in [SETTINGS.md](SETTINGS.md). The notes below apply to all of them.

> [!CAUTION]
> **Read before using `wovenJar` or `aotUnsigned` (both off by default).**
> 1. **Before you remove ZombieBuddy with `wovenJar` on, turn `wovenJar` off and start the game once. Otherwise the game will not start.** If that happens, run Steam's "Verify integrity of game files". Deleting `woven.jar` is not always enough: the launcher file can name it in place of the game's own jar. Unsubscribing PZ Butter itself is handled: the next start closes with a message and puts the launcher file back (`pzbutter-guard.jar` in the game folder does that), and the start after it is normal.
> 2. **With `wovenJar` or `aotUnsigned` on, the game starts from a copy of its jar without the signature files and reports the jar as unverified.** To run the game's own jar again, for example to join a server that wants it, turn both off (in-game options, or `PZButter.properties`) and restart.

Butter Smooth Frames is a ZombieBuddy preload mod. On the first start, ZombieBuddy asks you to approve it; approve it and also choose to trust its author, since ZombieBuddy registers a preload only for a signed jar whose author is trusted. The first start after installing or updating Butter Smooth Frames runs without the preload, so workers are off until one restart. A game update switches workers off (status `revision X != list Y`) until Butter Smooth Frames is updated. Unticking Butter Smooth Frames in the mod list makes it print `[PZButter] not in the active mod list; nothing is switched on` and turn nothing on; ZombieBuddy still keeps it as a preload, so its jar keeps loading at start with every feature off, and to remove it completely you delete or unsubscribe the mod, which lets ZombieBuddy drop a preload whose jar is gone. The console status lines are: `[PZButter] workers: active (...)` means the transform and pool are on; `... needs a restart` means the settings ask for workers but the preload did not run this start; `... off (<reason>)` means workers are off for that reason.

With any of `zeroFacingFix`, `numberZombiesBlended`, `zombieLodFixed3d`, `zombieModelAddBudgetUs`, `playerLosFast` or `zombieCullSortFast` on, the console gets one `[PZButter] zombies:` line a minute when any of them did something: culls and grants counted, zombies the 3D cap and the model budget turned into sprites (`capped`, `deferred`), sorts done and score misses, sight-list swaps and rebuilds, and zero-length facings kept. `zombieCullSortFast` and `playerLosFast` also log one line when they start working (`bound`, `player N swapped`).

The boot rows (`bootDirCache`, `zbScanCache`, `zbsFetchParallel`, `zbsKeyCacheHours`) cut waits in the game's file system and in ZombieBuddy. All four are off by default, and `zbScanCache` cannot be turned on at all (it crashes the boot). `zbsKeyCacheHours` (in-game options, or `PZButter.properties`) keeps the signature keys an author's Steam page listed for at most that many hours (6 at most). Every jar's signature is still checked at every start, but a key an author removes stays trusted for up to that long. Leave it at 0 if that matters to you.

Each line of `frames.out` has five fields:

```
<epoch ms> <frame no> <ms since the previous frame started> <ms in the frame step> <main-thread CPU ms in the frame step>
```

Past 50 MB the file is renamed to `frames.out.1` and a new one starts.

Values can be `true`/`false`, `yes`/`no`, `on`/`off` or `1`/`0`. If the file can't be read, every feature stays off.

## Development

| Command | What it does |
|---|---|
| `./build.sh` | Compiles, runs the self-tests (`test/pzbutter/SelfTest.java`) on the version it builds, and builds `build/PZButter.jar`. `--dev` builds and tests the developer version, `--both` tests both. |
| `./bench.sh` | Microbenchmark of the frame clock's per-frame cost. |
| `tools/run.sh … --add-mod ID` | One measured run with mod `ID` added to the list and to the save's copy (repeatable). An A/B of a mod patch is `tools/ab.py … --arm-run-args on="--add-mod PZButter_<Target>"`. |
| `python3 tools/bench.py NAME` | Runs a benchmark definition (default `~/Zomboid/pzbutter/bench/NAME.properties`) for its repeats. `--dry-run` prints the `run.sh` commands instead. A definition names `save`, `label`, `path` (`stand`, `walk:<route>`, `drive:<route>`, `pan:<file>`), `settle` (`auto` or seconds), `warmupSec`, `measureSec`, `repeats`, and optional `spawn`, `hour`, `weather`, `scene`, `list`, `frozen`, `set.<key>=<value>`. Fewer than 5 repeats needs `frozen=true`; multiplayer saves are refused. There is no switch that stops zombies moving, so `frozen=true` is only for saves without zombies. `bench-example.properties` is a commented dense-city walk. |
| `python3 tools/benchjson.py RUN_DIR --label L` | One JSON per run folder: header from the `run:` console line, frame statistics between `measure.start` and `measure.end`, telemetry medians over the same window, `settled`, hashes of the settings and the mod list, and the definition's switches. |
| `python3 tools/compare.py A.json… --vs B.json…` | Baseline against candidate: median and range per metric, the delta, a `noise` flag when ranges overlap, and a verdict on p50 and p99. An improvement needs `max(3 %, 2 x the baseline spread)` and a p99 that is not worse; `--require-improvement` exits 1 otherwise. Warnings name differing settings or mod lists and runs that did not settle. |
| `python3 tools/fixmods.py mod/PZButter_*` | The mod patch rules (`./build.sh` runs them): the id starts with `PZButter_`, the mod requires and loads after its target, and a mod that requires PZ Butter guards its Lua. |

**CI.** Every push builds the mod and runs the self-tests on GitHub Actions; it can also be started by hand (Actions → Build → Run workflow). **Releases.** Bump `modversion` in `mod/PZButter/42/mod.info`, then push a commit to `main` whose message contains `[build]`. GitHub Actions downloads the free Project Zomboid dedicated server (cached) to compile against, builds the mod, runs the self-tests, and publishes a release `v<modversion>` with `PZButter-<modversion>.zip`. Only the newest commit of a push is checked. If that version already has a release, the run fails.

Hopefully it won't need any code changes between versions. It targets B42.22 initially and is backported to 42.21. That would be the real test of whether I can just make a build script for vanilla PZ and leave it up to the community to make new builds.

## Modules for DamnLib, KI5 and TsarsLib

These patches wrap another mod's Lua at run time, one module per target. They are part of PZ Butter: a module runs while its target mod is enabled (hidden keys `modDamnlib`, `modKi5`, `modTsarslib`; `modTsarslib` is off by default). Changes apply at the next game start or mod-list change.

| Module | Target | Side | What it does |
|---|---|---|---|
| DamnLib | damnlib | client and server | damnlib checks every loaded square against its spawn locations. This keeps an index of those locations and answers a square with none at once; the rest still go to damnlib. When damnlib's square handler is its known version, Java skips the handler for squares with no spawn location, so most loaded squares call no Lua at all. A new location marks the index stale. It stays off when another mod already wrapped the check. |
| KI5 vehicle mods | damnlib (the KI5 vehicles) | client | Runs the recognised `OnPlayerUpdate` handlers of KI5 vehicles and the other mods `tools/ki5scan.py` lists from one dispatcher at the end. It also takes over, by name, the 18 handlers that KI5 Vehicle Performance Patch lists. With KI5 Vehicle Performance Patch 1.0.0 enabled too, the module replaces that mod's dispatcher on the first tick (its caches never let go of a vehicle). With a version it does not know, the module leaves those 18 handlers to it. On foot, handlers whose work needs a vehicle are skipped; a sync-only handler runs at most every 100 ms while the vehicle, type and seat stay the same. While an every-frame handler runs, one `BaseVehicle.transmitPartModData` call per vehicle part passes per 100 ms, and the last state is sent afterwards. Needs `handlerCensus`. |
| TsarsLib | tsarslib | client | tsarslib counts every tick and, every 100th, asks the server for the other players' animation state, but only on a multiplayer client. Outside a multiplayer client it removes the poll from `OnTick` (in Java; no Lua reads that table on the client). On a multiplayer client it lets one `tsaranimations` request through per 5 minutes. Off by default, because there is next to nothing to gain: tsarslib took 56 ms in a session of 1112 s, and in single player its poll sends nothing. In multiplayer the throttle can leave other players' vehicle animations up to 5 minutes out of date. |

Mod patches that are still separate mods ship in the same Workshop item, one per target mod, named `PZButter_<Target>`. Enabling one switches its patch on; there is no setting for it. Each one requires its target mod, so it cannot be enabled without it.

`mod/UNSHIPPED` lists mod patches that are kept in the repository but not packed or installed: patches held back for now (see the status list under 'Mods that get optimizations').

## JVM flags (optional)

**No flag is recommended yet.** An earlier collector comparison (G1 against the bundled ZGC, Shenandoah, a smaller heap) was measured natively on Build 42.21, before testing moved to Proton, so it is not quoted here. A Proton A/B on Build 42.22 will decide what, if anything, is recommended.

**What Butter writes.** `jvmJson` is on by default: from the second launch on, `ProjectZomboid64.json` gives the game a heap that fits the machine in place of the stock `-Xmx3072m`, which a large mod list can use up (half of the RAM; with 16 GB or less a third, at least 3 GB and at most 5 GB). Your own `-Xmx` is left alone. It adds `-XX:+UseCompactObjectHeaders` (the same objects take less memory) and `-XX:+ExplicitGCInvokesConcurrent` (a mod that asks for a clean-up does not stop the game for it). With Viewpoint installed it also swaps the ZGC entry for G1, which Viewpoint asks for. `jvmJson=false` puts the file back at the next launch; do that before you unsubscribe, or let Steam verify the game files.

**More flags (all off by default, need `jvmJson=true`, apply on the next launch):** `gcMode` (`stock`, `g1`, `auto`: G1 only at 4 logical cores or fewer) with `gcG1Tuned` and `gcPauseMs`; `jitSteady` (no speculative recompiles: `-XX:PerMethodTrapLimit=0 -XX:PerBytecodeTrapLimit=0 -XX:-UseTypeSpeculation`); `aotCache` (a Java AOT cache recorded on one launch and used on the next, with `aotNoIndy`, and `aotUnsigned` to start the game from a copy of its jar without the signature files, which lets the cache hold the game's own classes (the JVM never caches a signed jar's); it replaces the stock `.` classpath with the game jar and stays off when the game folder holds loose class files; the worker preload keeps running and checks every class it rewrites). `jitMode` (`tiered`, `c1play`, `c2idle`, `auto`) acts at world start and does not touch the file. A flag you already set yourself wins and Butter adds nothing for it. Before writing, Butter starts the game's own Java once with the new flags as a dry run and drops any edit the JVM refuses; the launcher JSON that last started the game is kept as `ProjectZomboid64.json.pzbutter.good` (the very first original as `.pzbutter.bak`), so if the game ever fails to start after you turned one of these on, copy the `.good` file back over `ProjectZomboid64.json`. Turn a key off and the next launch puts your file back. These cover what PZ Optimization's launcher-flag options inspire.

If you want to try flags yourself, put them in the Steam launch options before `--`, or in `vmArgs` in the launcher JSON. A game update can change the bundled JRE, so recheck any flag after an update.

## Mods that inspire Butter Smooth Frames

Butter Smooth Frames is inspired by the mods below and aims to cover what they do, in one mod. It is a clean-room project: it contains none of their code — with one exception. pz-horde is MIT-licensed, and its crowd engine is adapted directly into this mod with its licence notice preserved ([see the notice](src/pzbutter/horde/README.md)). The rest is written from behaviour descriptions of each mod and from the game's own bytecode.

| Mod | Author | Licence | Workshop |
|---|---|---|---|
| PZ_Optimization (pzopt) | xD3I | not stated | 3805285544 (removed from the Workshop, November 2026) |
| [B42] PZ Optimization Preloader | Antikristianos | not stated | [3818209799](https://steamcommunity.com/sharedfiles/filedetails/?id=3818209799) |
| Undying Optimizer | Mister K | not stated | [3777958977](https://steamcommunity.com/sharedfiles/filedetails/?id=3777958977) |
| Viewpoint - Smooth Frames | EhChad | MIT | [3816784011](https://steamcommunity.com/sharedfiles/filedetails/?id=3816784011) |
| Viewpoint Turbo | Fatalitiko | not stated | [3812559973](https://steamcommunity.com/sharedfiles/filedetails/?id=3812559973) |
| Viewpoint Fixes | zirmango | not stated | [3817842243](https://steamcommunity.com/sharedfiles/filedetails/?id=3817842243) |
| Viewpoint PZO Eclipse Shader Compatibility | Hesin | not stated | [3815225881](https://steamcommunity.com/sharedfiles/filedetails/?id=3815225881) |
| VRAM Steady | "VRAM Steady authors" | MIT | [3819844505](https://steamcommunity.com/sharedfiles/filedetails/?id=3819844505) |
| Character Texture VRAM Leak Fix [ZombieBuddy] | syeon | MIT ([source](https://github.com/OX-nd/SmartTextureLeakFix)) | [3821525282](https://steamcommunity.com/sharedfiles/filedetails/?id=3821525282) |
| Project Zomboid Optimizer (PZO) - B42 FPS Boost | prop11 | not stated | [3787481250](https://steamcommunity.com/sharedfiles/filedetails/?id=3787481250) |
| Tempo - A Performance & FPS Optimizer | Vyper | not stated | [3736629791](https://steamcommunity.com/sharedfiles/filedetails/?id=3736629791) |
| Lugli - Optimizations | ViniciosLugli | MIT ([source](https://github.com/ViniciosLugli/PZWorkspace)) | [3790863696](https://steamcommunity.com/sharedfiles/filedetails/?id=3790863696) |
| Lugli - Fast Loading | ViniciosLugli | MIT ([source](https://github.com/ViniciosLugli/PZWorkspace)) | [3787104045](https://steamcommunity.com/sharedfiles/filedetails/?id=3787104045) |
| ZombieBuddy | see page | not stated | [3619862853](https://steamcommunity.com/sharedfiles/filedetails/?id=3619862853) |
| Oz's Fast Boot & Loading Screens (OzFastBoot) | Oz (Oz Server Modpack) | not stated | [3819476262](https://steamcommunity.com/sharedfiles/filedetails/?id=3819476262) |
| Zed's Better FPS | Zed (Andrey Zaikin) | MIT | not found on this machine |
| Zed's Better FPS KA | zed_0xff, Kaoeutsu | not stated | [3793137588](https://steamcommunity.com/sharedfiles/filedetails/?id=3793137588) |
| PzPerformanceFixes (formerly Alex Perf Fixes) | Alex | not stated | [3826630779](https://steamcommunity.com/sharedfiles/filedetails/?id=3826630779) |
| Smooth Performance Optimizer | Erunest | not stated | [3826681202](https://steamcommunity.com/sharedfiles/filedetails/?id=3826681202) |
| ZPH Hotfix Pack [B42.20 MP] (ZPHFixes) | ZomboiderPH | not stated | [3806264950](https://steamcommunity.com/sharedfiles/filedetails/?id=3806264950) |
| SmoothRide MP [B42] | druid (druidqwerty) | MIT ([source](https://github.com/druidqwerty/SmoothRide)) | [3827367565](https://steamcommunity.com/sharedfiles/filedetails/?id=3827367565) |
| Viewpoint GPU Fix | not stated | not stated | [3828842183](https://steamcommunity.com/sharedfiles/filedetails/?id=3828842183) |
| Viewpoint Perf | Liroooi jankins | MIT | [3822818373](https://steamcommunity.com/sharedfiles/filedetails/?id=3822818373) |
| Viewpoint Perf + Turbo | Bleezy | not stated | [3839849168](https://steamcommunity.com/sharedfiles/filedetails/?id=3839849168) |
| Viewpoint Multi-Core Optimizer | KushieBoi | not stated | [3834648035](https://steamcommunity.com/sharedfiles/filedetails/?id=3834648035) |
| Vehicle Smooth Guard | DarylMasterGG | all rights reserved (no reupload or redistribution of modified versions) | [3793962698](https://steamcommunity.com/sharedfiles/filedetails/?id=3793962698) |
| Let Me Drive! | under | not stated | [3805307651](https://steamcommunity.com/sharedfiles/filedetails/?id=3805307651) |
| DriveFlow | rifgho | not stated | [3865269179](https://steamcommunity.com/sharedfiles/filedetails/?id=3865269179) (inspires and is covered by `squareDefer`, `chunkHandoffOrder`, `chunkHandoffUrgentTiles`, `chunkHandoffRest`, `luaHeavyTicks`, `zombieSimLodDrive`, `driveSkipMods` and `driveStrength`) |
| Lua Budget | mito551 | not stated | not on the Workshop; merged into Butter Smooth Frames (its rules stay in `Zomboid/LuaBudget.properties`; remove the LuaBudget mod from the mod list) |
| [pz-horde](https://github.com/holydrug/pz-horde) | holydrug | MIT ([source](https://github.com/holydrug/pz-horde)) | not on the Workshop; its crowd engine is covered by Butter Smooth Frames' horde parts, adapted from its source with the MIT notice preserved (see the note above) |

The table lists what the project aims to cover; not everything each mod does is covered yet. The Viewpoint add-ons above need the Viewpoint mod itself ([3809306528](https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528)). Butter Smooth Frames covers what the add-ons do, not Viewpoint.

**Keys inspired by Lugli - Optimizations:** `windGate`, `roomSquareIndex`; covered by existing keys: `chunkZExtentsFast`, `uiTickStagger`, `squareDefer`.

**Keys inspired by Lugli - Fast Loading:** `modInfoPrefetch`, `logoSkip`; covered by existing keys: `luaListWalk`, `modScanWalk`, `bootDirCache`, `modReadAhead`, `texCompress`, `fileInflight`, `textureBufferMb`, `skipIdChecks`, `mipmapArrays`, `findItemOnce`, `scriptParserFast`, `luaRequireIndex`, `luaStringFast`, `shaderCache`, `pngPaethFast`, `parallelDepthMaps`, `depthMapFast`, `earlyTilePacks`, `modWatchAsync`, `bootPump`, the vehicle-zone duplicate check, and the Lugli round: `demandPrio`, `vehicleWarm`, `queryCache`, `luaStringPool`, `tileJit`, `tileGeoPrefetch`, plus the Lugli buffer and pool sizing rules in `textureBufferMb` and `fileThreads`.

## Mods that get optimizations

These mods stay as they are. For each one there is a mod patch, either built in or a separate mod that loads after the target and patches only the named hot spots in the target's Lua (and, where noted, in Java). The status column says where each stands. A built-in patch is on by itself; a `PZButter_...` one is a separate mod in the same Workshop item and is on when you enable it.

- **saves work**: measured in the game. The number is how much less time the target mod's own scripts take, not a frame rate gain; most of these mods take well under 1 % of a frame. Where it says "horde", it is the time of a whole update or frame with 200 zombies around.
- **no clear gain yet**: compared in the game, and the difference is within the noise. Being refined.
- **not measured**: passes its tests, no before and after comparison in the game yet.
- **covered**: PZ Butter does what that mod does.
- **repair**: makes the mod work again, no speedup.
- **frozen**: ships as it is, no further work.
- **off by default** and **not shipped**: the reason is in the row.

| Mod | Author | Workshop | Status | Mod patch |
|---|---|---|---|---|
| that DAMN Library | KI5, bikinihorst | [3171167894](https://steamcommunity.com/sharedfiles/filedetails/?id=3171167894) | saves work: −81 to −88 % script time | PZ Butter (DamnLib module): loaded squares that are no spawn location are skipped in Java, and the armor script runs only when a vehicle's armor changed. `PZButter_DamnSpawns` (optional) also caches the checks on squares that are spawn locations |
| KI5 vehicle mods | KI5 | several; see DAMN Library | no clear gain yet | PZ Butter (KI5 module) runs their `OnPlayerUpdate` handlers together |
| KI5 Vehicle Performance Patch (Unofficial) | — | [3808100388](https://steamcommunity.com/sharedfiles/filedetails/?id=3808100388) | covered | covers: PZ Butter KI5 module (DamnLib for its square check); the TsarsLib module is off by default |
| KI5 Performance Patch - Cache Fix | Cyrrp | [3841559119](https://steamcommunity.com/sharedfiles/filedetails/?id=3841559119) | covered | covers: the KI5 module replaces the dispatcher whose caches it bounds |
| Companion Dogs | Björn, Freylith | [3740052292](https://steamcommunity.com/sharedfiles/filedetails/?id=3740052292) | saves work: about −45 % | `PZButter_CompanionDogs` |
| Cye's Push Doors! | Cye's | [3780683663](https://steamcommunity.com/sharedfiles/filedetails/?id=3780683663) | no clear gain yet | `PZButter_CyesPushDoors` |
| Viewpoint | - | [3809306528](https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528) | no clear gain yet | PZ Butter (`modViewpoint`) covers it, starting with pack paths: a model pack's resolved path is remembered instead of looked up on disk on every call; needs Viewpoint, inactive without it |
| Evolving Traits World | MusicManiac | [2914075159](https://steamcommunity.com/sharedfiles/filedetails/?id=2914075159) | no clear gain yet | `PZButter_EvolvingTraitsWorld` |
| Tsar's Common Library B42 | iBrRus, Tchernobill | [3402491515](https://steamcommunity.com/sharedfiles/filedetails/?id=3402491515) | off by default | PZ Butter (`modTsarslib`): nothing to gain in single player, a side effect in multiplayer ([why](#modules-for-damnlib-ki5-and-tsarslib)) |
| Wind Sway | armaku | [3782670683](https://steamcommunity.com/sharedfiles/filedetails/?id=3782670683) | no clear gain yet | `PZButter_WindSway` |
| Xen's Enhanced GUI | Xen | [3819012597](https://steamcommunity.com/sharedfiles/filedetails/?id=3819012597) | no clear gain yet | `PZButter_XensEnhancedGUI` |
| Xen's Enhanced GUI with Viewpoint | Xen | [3819012597](https://steamcommunity.com/sharedfiles/filedetails/?id=3819012597) | off by default | PZ Butter (`modXensEnhancedGUIViewpoint`, off until checked in game) covers its look-at prompt, which current Viewpoint versions leave switched off. |
| QoL Compendium | Aspct | [3781012462](https://steamcommunity.com/sharedfiles/filedetails/?id=3781012462) | saves work: −74 % (overlays) | `PZButter_QoLCompendium` |
| Long Term Preservation Extended | [NKD] SyCO PRiNCESS | [3597673472](https://steamcommunity.com/sharedfiles/filedetails/?id=3597673472) | no clear gain yet | `PZButter_LongTermPreservationExtended` and `_Index` |
| Authentic Z | Authentic Peach | [2335368829](https://steamcommunity.com/sharedfiles/filedetails/?id=2335368829) | saves work: about −78 % | `PZButter_AuthenticZ` (from `AZ_Perf`): glowstick ground-light scanning moved to Java |
| Better Generator Info | Eurymachus | [3576056135](https://steamcommunity.com/sharedfiles/filedetails/?id=3576056135) | not measured | PZ Butter covers it (`modBetterGeneratorInfo`, on while the mod is enabled): its square check runs only on squares with special objects, and the hours of fuel left follow the generator fuel consumption setting. |
| Expanded Storage | Bing | [3777973578](https://steamcommunity.com/sharedfiles/filedetails/?id=3777973578) | no clear gain yet | PZ Butter covers it (`modExpandedStorage`, on while the mod is enabled, on servers too): its check of every loaded square runs only on squares that hold one of its containers. |
| REVIVAL | Jaxe | [3338664412](https://steamcommunity.com/sharedfiles/filedetails/?id=3338664412) | saves work: horde update −7 % | PZ Butter covers it (`modRevival`, on while the mod is enabled): its per-zombie handler runs as one Java call (needs PZ Butter and the ZombieBuddy jar) |
| Gradual Stress | Evanlet | [3777481047](https://steamcommunity.com/sharedfiles/filedetails/?id=3777481047) | no clear gain yet | PZ Butter covers it (`modGradualStress`, on while the mod is enabled): the per-update stress arithmetic runs as one Java call; the original Lua runs without the jar |
| NeatUI Game Options | Soy | [3818300413](https://steamcommunity.com/sharedfiles/filedetails/?id=3818300413) | no clear gain yet | PZ Butter covers it (`modNeatUIGameOptions`, on while the mod is enabled): the option search keeps its page index, moves results with one list rewrite per panel, and skips unchanged section layouts. |
| Vanilla Firearms Expansion | see Workshop page | [3761077099](https://steamcommunity.com/sharedfiles/filedetails/?id=3761077099) | no clear gain yet | PZ Butter covers it (`modVFE`, on while the mod is enabled): vanilla-gun removal walks each loot table once; weapon-light item checks are remembered. |
| Repairable Windows | albion | [3378304610](https://steamcommunity.com/sharedfiles/filedetails/?id=3378304610) | no clear gain yet | PZ Butter covers it (`modRepairableWindows`, on while the mod is enabled): the broken-window sprite map is built at first use directly in Java from `IsoSpriteManager` (−56.6 % in offline microbenchmark; falls back to Lua), not at every world load. |
| Convenience Door Locks | vicentegaspar | [3823290708](https://steamcommunity.com/sharedfiles/filedetails/?id=3823290708) | not measured | PZ Butter covers it (`modConvenienceDoorLocks`, on while the mod is enabled): square check only on squares with a door. |
| SMB QOL | SIMBAproduz | [3771987192](https://steamcommunity.com/sharedfiles/filedetails/?id=3771987192) | saves work: its generator check, nearly all of it | PZ Butter covers it (`modSMBQOL`, on while the mod is enabled): its generator-range square check runs only on squares with special objects. |
| Hotsco's New Body | Hotsco | [3834786169](https://steamcommunity.com/sharedfiles/filedetails/?id=3834786169) | saves work: horde frame −3 to −5 % | PZ Butter covers it (`modHNB`, on while the mod is enabled): its two per-zombie appearance handlers run once in 6 updates, since the mod's own 1 s / 2 s timers decide when work happens. |
| Convenience Large Gates | vicentegaspar | [3823290708](https://steamcommunity.com/sharedfiles/filedetails/?id=3823290708) | not measured | PZ Butter covers it (`modConvenienceLargeGates`, on while the mod is enabled): square check only on squares with special objects. |
| Convenience Structure Health Bars | vicentegaspar | [3823290708](https://steamcommunity.com/sharedfiles/filedetails/?id=3823290708) | not measured | PZ Butter covers it (`modConvenienceStructureHealth`, on while the mod is enabled): one damaged-structure scan a second while you stand still. |
| Live Water | see Workshop page | [3842634322](https://steamcommunity.com/sharedfiles/filedetails/?id=3842634322) | saves work: −91 % | PZ Butter covers it (`modLiveWater`, on while the mod is enabled): sprinkler check only on squares with one of its parts. |
| Fitted Barricades | ragone | [3795414660](https://steamcommunity.com/sharedfiles/filedetails/?id=3795414660) | no clear gain yet | PZ Butter covers it (`modFittedBarricades`, on while the mod is enabled): square check only on squares with a barricade. |
| Viewpoint Visible Loot | MrCakeguy123 | [3818189653](https://steamcommunity.com/sharedfiles/filedetails/?id=3818189653) | no clear gain yet | PZ Butter covers it (`modViewpointVisibleLoot`, on while the mod is enabled): shelf check only on squares with furniture it covers. |
| Moodle Quarters | DahakaMVl | [2854030563](https://steamcommunity.com/sharedfiles/filedetails/?id=2854030563) | no clear gain yet | PZ Butter covers it (`modMoodleQuarters`, on while the mod is enabled): still moodle icons are updated every sixth frame. |
| The Horse Mod | Horse team | [3661336777](https://steamcommunity.com/sharedfiles/filedetails/?id=3661336777) | no clear gain yet | PZ Butter covers it (`modHorseMod`, on while the mod is enabled): horse search when the animal count changes; rider attack check only while mounted. |
| Project Viewpoint QOL | KodeMan | [3811256204](https://steamcommunity.com/sharedfiles/filedetails/?id=3811256204) | no clear gain yet | PZ Butter covers it (`modProjectViewpointQOL`, on while the mod is enabled): the DayZ-screen check is asked at most 20 times a second. |
| Size Matters | sweed | [3821185516](https://steamcommunity.com/sharedfiles/filedetails/?id=3821185516) | frozen | built into PZ Butter (`modSizeMatter`, on while Size Matters is enabled): skips the body-assignment handlers for zombies whose assignment is settled (single player; built for 0.4.4); no longer developed |
| Fletcher: Archery Overhaul | Fletcher team | [3813857786](https://steamcommunity.com/sharedfiles/filedetails/?id=3813857786) | saves work: −43 % | PZ Butter covers it (`modFletcher`, on while the mod is enabled): its square handler runs only on squares with world items, through PZ Butter's shared square mask |
| Legendary Utility Loot | AkyroHunter | [3839817944](https://steamcommunity.com/sharedfiles/filedetails/?id=3839817944) | no clear gain yet | PZ Butter covers it (`modLegendaryUtilityLoot`, on while the mod is enabled): its square handler runs only on squares with a container, through PZ Butter's shared square mask (`squareFlagsHelper`; single player) |
| SMB Steps | SIMBAproduz | [3813489363](https://steamcommunity.com/sharedfiles/filedetails/?id=3813489363) | no clear gain yet | PZ Butter covers it (`modSMBSteps`, on while the mod is enabled): its two network handlers come off their events in single player |
| True Ragdolls & Tripping Zombies | turnip | [3746603021](https://steamcommunity.com/sharedfiles/filedetails/?id=3746603021) | saves work: about −10 % | `PZButter_TrippingZombies`: cadence counters are kept in memory instead of ModData on every zombie, every tick. Trade-off: a zombie that could not trip is checked again only after half a second, so zombies trip somewhat less often. |
| Zombie Visibility Fix | wget | [3814073243](https://steamcommunity.com/sharedfiles/filedetails/?id=3814073243) | covered | covered by PZ Butter's own `zombieSight`: zombies standing in the open on tiles the game marks unseen, and at the top of stairs, are drawn; the mod is not needed |
| True 3D Items | under | [3803108123](https://steamcommunity.com/sharedfiles/filedetails/?id=3803108123) | no clear gain yet | PZ Butter covers it (`modProjectFullHD`, on while the mod is enabled): its per-square handler runs only on squares that hold world items, through PZ Butter's shared square mask |
| Bicycle! | RedChili | [3461415167](https://steamcommunity.com/sharedfiles/filedetails/?id=3461415167) | saves work: about a third less script time | `PZButter_Bicycle`: spawn decisions once per loaded chunk instead of once per square |
| Shelf Contents 3D | see Workshop page | [3828905319](https://steamcommunity.com/sharedfiles/filedetails/?id=3828905319) | no clear gain yet | PZ Butter (`modShelfContents3D`) covers its four-times-a-second hashing of shelf contents: it runs when a container changed or every 2 s. |
| KJ Every Wall 3D | Thiago | [3847503398](https://steamcommunity.com/sharedfiles/filedetails/?id=3847503398) | not measured | PZ Butter (`modKJEveryWall3D`) covers its wall-art layout step: the same result about 50 times faster, checked against the mod's own result while the game runs. |
| Living Props Revived (continues Viewpoint: Living Props) | mitori | original: [3816442251](https://steamcommunity.com/sharedfiles/filedetails/?id=3816442251) | saves work: about two thirds of its script time as an add-on; not measured again since it is built in | PZ Butter covers it (`modLivingPropsRevived`, on while the mod is enabled): its searches for clocks, switches, stoves, door curtains and shelves around you look only at squares that are new or changed; its campfire and fireplace checks run only on squares that hold one. |
| Viewpoint Physics & Collision | see Workshop page | [3817135911](https://steamcommunity.com/sharedfiles/filedetails/?id=3817135911) | no clear gain yet; also a repair | PZ Butter covers it (`modViewpointPhysicsProps`, on while the mod is enabled): makes the mod work on game 42.22 again (a list type it calls was removed from the game); its debug trail stays off outside debug mode, and repeated lookups are remembered; in multiplayer another player walking close to furniture or under stairs moves smoothly on your screen (the mod opened those squares only for the player at this PC, so the other one's copy ran into them, took a detour and jumped); loading a second world without a restart no longer logs a drawing error for each prop |
| Vehicle Handling & Crash Physics | see Workshop page | [3822754688](https://steamcommunity.com/sharedfiles/filedetails/?id=3822754688) | not measured | PZ Butter covers it (`modViewpointVehicleHandling`, on while the mod is enabled): a parked car's state is sent in multiplayer only when it changed (with a 2 s keep-alive), car-shader work is skipped for other models, and an occupied car with the engine off may sleep like a parked one |
| Viewpoint Wind Sway | see Workshop page | [3823558761](https://steamcommunity.com/sharedfiles/filedetails/?id=3823558761) | no clear gain yet | `PZButter_ViewpointWindSway`: the wind sound's per-mix FMOD calls are skipped while name and volume have not changed |
| Last Ones Standing | JGUAR | [3830310103](https://steamcommunity.com/sharedfiles/filedetails/?id=3830310103) | repair | `PZButter_LastOnesStanding`: its record sweep failed under LuaJIT and never ran; it runs again, with a faster zone filter (−28 to −50 %) and pooled LuaJIT `pairs` iterator (−45 to −54 % in offline microbenchmarks). |
| Ping Items! Friends! | see Workshop page | [3776262249](https://steamcommunity.com/sharedfiles/filedetails/?id=3776262249) | not measured | `PZButter_PingItemsFriends`: its settings are read once a second instead of every frame |
| Project Cook | Rocco, Afyrmo | [3490188370](https://steamcommunity.com/sharedfiles/filedetails/?id=3490188370) | not measured | `PZButter_ProjectCook`: the sidebar flyout's texture lookups are remembered |
| This Is Your Life | see Workshop page | [3773911887](https://steamcommunity.com/sharedfiles/filedetails/?id=3773911887) | not measured | PZ Butter covers it (`modThisIsYourLife`, on while the mod is enabled): its three journal handlers run every tick for a character's first two seconds, then once a second. Trade-off: a journal can appear up to a second later. |
| TVRadio ReInvented | draxo & tealera | [3420581050](https://steamcommunity.com/sharedfiles/filedetails/?id=3420581050) | not measured | `PZButter_TVRadio`: each video texture is made when it is first played, not all 16 at game start (about 0.9 s of boot) |
| Viewpoint Advanced Movement | see Workshop page | [3812702301](https://steamcommunity.com/sharedfiles/filedetails/?id=3812702301) | repair | in Butter Smooth Frames itself (`bikeLampHold`): a bike with a lamp from Bicycle! stays under its rider instead of being held like a flashlight |
| Viewpoint Advanced Flashlight | see Workshop page | [3818857682](https://steamcommunity.com/sharedfiles/filedetails/?id=3818857682) | repair | `PZButter_ViewpointAdvancedFlashlight`: its light modes and battery dimming work on Viewpoint 0.1.7 again |
| Viewpoint Visual Fixes | see Workshop page | [3821308495](https://steamcommunity.com/sharedfiles/filedetails/?id=3821308495) | not measured in game | PZ Butter (part of `modViewpoint`): which Viewpoint version runs is worked out once instead of at every map chunk and wall it checks |
| KJ Hair Physics | Thiago | [3842088739](https://steamcommunity.com/sharedfiles/filedetails/?id=3842088739) | not measured in game | PZ Butter (`tileJit`): Java's slower, more thorough compiler leaves the hair set-up alone, which costs it 13 to 20 s of work at the start for code that runs less than 0.1 s |
| Visual Sounds KA | Mori, Kaoeutsu | [3778861193](https://steamcommunity.com/sharedfiles/filedetails/?id=3778861193) | not measured | `PZButter_VisualSoundsKA`: its options are read once a second instead of several times per sound and frame |
| Atmospherics | see Workshop page | [3843942344](https://steamcommunity.com/sharedfiles/filedetails/?id=3843942344) | off by default | PZ Butter (`modViewpointAtmospherics`): not measured yet |

## Mods it is made compatible with

These mods change the same parts of the game as Butter Smooth Frames. Their behaviour comes first: where both cannot run, only the clashing part of Butter Smooth Frames stands down, and only while that mod is enabled. There is nothing to set up. The fixes marked * are from 2026-12-23 and still wait for their check in the game.

| Mod | Author | Workshop | What went wrong | What happens now |
|---|---|---|---|---|
| Viewpoint * | - | [3809306528](https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528) | the crowd engine (`hordeSched`, `hordeAnim`) could leave a zombie behind an obstacle without a model, or frozen in the 2D view | the crowd engine asks Viewpoint which zombies are seen, and drops its stored pose when Viewpoint animates the zombie |
| Project Real Limbs * | deewindler | [3827957976](https://steamcommunity.com/sharedfiles/filedetails/?id=3827957976) | zombies updated on worker threads were pushed by its falling bodies; its zombies could get our crowd engine's simplified bones | its answer is read once per update for all threads; its zombies keep the game's own bones, model and update rate |
| Physical Bullets | Alkanshel | [3839695306](https://steamcommunity.com/sharedfiles/filedetails/?id=3839695306) | its start-up check read classes back before `zbRetransformBatch` had woven them (0 of 65 hooks verified) | a class that is read back is woven at once |
| Atmospheric Light & Smoke | Rene | [3847720099](https://steamcommunity.com/sharedfiles/filedetails/?id=3847720099) | classes that loaded during the weaving missed its hooks, so its shader pack was not installed or updated | such classes are woven afterwards |
| Lugli - Dead Man's Stash, and other mods with their own tiles | ViniciosLugli | [3842379885](https://steamcommunity.com/sharedfiles/filedetails/?id=3842379885) | `tileDefPreload` left out two steps, so the stash's lockbox became a stove | all steps run, in the game's order |
| Console Fixes * | Antikristianos | [3778165486](https://steamcommunity.com/sharedfiles/filedetails/?id=3778165486) | a co-op server hosted from the menu could fail to start when both add launch arguments | the arguments are passed in a form that works inside its file |
| MCO Modern combat overhaul * | Thiago | [3844450966](https://steamcommunity.com/sharedfiles/filedetails/?id=3844450966) | zombies attacking on worker threads could start two grabs at once | attacking zombies are updated on the game thread while another mod hooks their attack |
| Hotsco's New Body EX * | see Workshop page | [3834823670](https://steamcommunity.com/sharedfiles/filedetails/?id=3834823670) | `bodyModelCache` kept the first body model | the cache is off while another mod chooses body models |
| Dynamic Body Shape Redux * | Fed-cap | [3834708923](https://steamcommunity.com/sharedfiles/filedetails/?id=3834708923) | the same | the same |
| Real Water | Kaoeutsu | [3832474484](https://steamcommunity.com/sharedfiles/filedetails/?id=3832474484) | zombies on worker threads filled its maps at the same time | its three methods take turns |
| Lugli - Fast Loading | ViniciosLugli | [3787104045](https://steamcommunity.com/sharedfiles/filedetails/?id=3787104045) | both speed up the same loading steps | `lugliCoord`: each step goes to the faster side |
| Lugli - Optimizations | ViniciosLugli | [3790863696](https://steamcommunity.com/sharedfiles/filedetails/?id=3790863696) | both speed up the same code | `lugliCoord`: each part goes to the faster side |

A few mods call parts of the game or of Viewpoint that an update removed. `ModPorts` translates those calls while the mod loads; the mod's files are not changed.

| Mod | Author | Workshop | What works again |
|---|---|---|---|
| Xen's Enhanced GUI | Xen | [3819012597](https://steamcommunity.com/sharedfiles/filedetails/?id=3819012597) | its loading screen on Build 42.23 |
| True Ragdolls: Real Limbs Bridge | turnip | [3746603021](https://steamcommunity.com/sharedfiles/filedetails/?id=3746603021) | its Skully's part on Build 42.23 |
| Companion Dogs 3D Fix * | see Workshop page | [3825990309](https://steamcommunity.com/sharedfiles/filedetails/?id=3825990309) | the 3D dog in the car you drive, with current Viewpoint |
| Viewpoint Physics & Collision | see Workshop page | [3817135911](https://steamcommunity.com/sharedfiles/filedetails/?id=3817135911) | seats that face the chair |
| Viewpoint Living Props | - | [3840916373](https://steamcommunity.com/sharedfiles/filedetails/?id=3840916373) | mannequins on Build 42.23 |

## License

Butter Smooth Frames is free software under the GNU General Public License, version 3 (see `LICENSE`). You may use, change and share it. If you distribute it, or a work based on it, the whole work must be released under the same license, with its source.

The GPL's copyleft covers Butter Smooth Frames and works based on it. It does not reach:
- **Project Zomboid itself.** The game and its code are not covered.
- **ZombieBuddy.** It stays under its own license.
- **Optimized Mods / Perf modules.** If there's optimized code from a different mod that re-implements some logic, it's up to the original mod author to decide what they allow or not allow to do with their code.
- **Other mods installed alongside Butter Smooth Frames**, for example in a modpack. They stay under their own licenses, unless they copy or adapt Butter Smooth Frames's code.

As a copyright holder, I grant permission to combine Butter Smooth Frames with, and run it inside, all three of the above.

Credit is appreciated but not required beyond what the GPL asks.
