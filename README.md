# Butter Smooth Frames

Butter Smooth Frames is a Project Zomboid Build 42 mod that aims for smoother frames. It is Java code, loaded by [ZombieBuddy](https://github.com/zed-0xff/ZombieBuddy) and patching the game at runtime. 

Butter Smooth Frames covers the work of many performance mods in one: sound, lighting, wall cutaways, weather, zombie updates, vehicles, UI redraws, texture memory and loading. Its features are grouped into parts that share the same building blocks, and each part has one switch (listed [below](#what-it-covers)). Bug fixes have no switch and are always on. Patches for other mods turn on by themselves when that mod is enabled.

Two groups of mods are listed below: [mods that inspire Butter Smooth Frames](#mods-that-inspire-butter-smooth-frames) and [mods that get optimizations](#mods-that-get-optimizations).

## Vanilla vs PZ Optimization vs Butter Smooth Frames

| Scene | Metric | Vanilla | PZ Optimization | Butter Smooth Frames |
|---|---|---|---|---|
| S3 (town walk) | p50 frame ms | TBD | TBD | TBD |
| S3 (town walk) | p99 frame ms | TBD | TBD | TBD |
| S3 (town walk) | 1% low fps | TBD | TBD | TBD |
| S6 (horde) | p99 frame ms | TBD | TBD | TBD |
| Boot | seconds to main menu | TBD | TBD | TBD |
| Load | seconds to playable | TBD | TBD | TBD |

<sub>Test machine: Intel Core i7-8700K (6 cores, 12 threads) at 3.7 GHz, NVIDIA GeForce RTX 3080, 16 GB RAM, Fedora Linux, Project Zomboid Build 42.21, vanilla game with no other mods. Three runs per setting, median shown.</sub>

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

If Butter Smooth Frames patches your mod or - god forbid - contains your code - please let me know and I will remove it. I would gladly share any code that optimizes your mods so that you can integrate on your side, and remove it from my mod. 

## FAQ

**Do I need anything besides ZombieBuddy?** No. Butter Smooth Frames is a Java preload mod that ZombieBuddy loads. On the first start ZombieBuddy asks you to approve it; approve it and trust the author, since ZombieBuddy registers a preload only for a signed, trusted author.

**What does it change in the game?** It patches game methods in memory; no game files are modified. Most features return the same result with less work. The ones that change what you see or hear (for example `audioLimiter`, `lightingFps`, `cutawayRadius`) say so in [SETTINGS.md](SETTINGS.md).

**How do I turn one feature off?** Set its key to `false` in `~/Zomboid/PZButter.properties` (read once at start), or use Options > Mods. `enabled=false` turns everything off and the game runs stock.

**Can I run it with PZ Optimization, Tempo or another optimizer?** You can, but their patches can overlap. Set `modCompat=report` to list the overlaps in the console; `auto` switches off the overlapping Butter Smooth Frames patch. The report covers the ZombieBuddy patches only: the class-file rewrites of the PZO-inspired keys are not listed there and `auto` cannot switch them off. One exception: with Lugli - Optimizations or Lugli - Fast Loading installed, `modCompat` names the keys of ours that cover the same code (`windGate`, `roomSquareIndex`, `modInfoPrefetch`, `logoSkip`), and `auto` switches those keys off.

**How are the numbers measured?** Every frame is timed (`frames.out`) and each feature is judged by an A/B run of a scripted scene, comparing p50, p99 and 1% low frame times plus boot and load time, not by feel. A feature is on by default only if it is a clear win or the tradeoff holds up in testing.

**Is it a copy of those mods?** No. It is clean-room: written from behaviour descriptions and the game's own bytecode, with none of their code.

**I wrote a mod you patch. Can I opt out or get the code?** Yes to both. See [For mod authors](#for-mod-authors).

## How it works

- **Loading.** Butter Smooth Frames is a ZombieBuddy preload mod: a Java jar whose patches are applied to the game's classes in memory at start. No game code is copied, modified on disk or decompiled into the jar.
- **Patches.** Each feature is a small patch on one game method or a few. It either skips work whose result cannot have changed, does the same work with fewer calls, or spreads work over frames under a time budget. A feature that changes output is documented as such in [Settings](#settings).
- **Switches.** Each part has one key in `~/Zomboid/PZButter.properties`, read once at start, and a switch in Options > Mods. A part that is off leaves the game's own behaviour in place.
- **Lua.** Mod Lua is timed per function. A Lua time budget (`LuaBudget`) can throttle callers that overrun, a retained-UI layer redraws windows from a recorded draw list when nothing they read has changed, and mod file writes can be batched.
- **Frames.** Frame work is measured every frame (`frames.out`), so a change is judged on frame-time percentiles from a scripted run, not on how the game feels.
- **Checks.** Each feature must pass the self-tests (`./build.sh`) and an A/B run in the game before it is switched on by default.
- **Compatibility.** `modCompat` finds other Java mods that patch the same game method and can switch the overlapping Butter Smooth Frames patch off.

## Requirements

- Project Zomboid Build 42.21 or later.
- ZombieBuddy, installed and enabled as its own instructions describe.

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
> 1. **Before you remove PZ Butter or ZombieBuddy with `wovenJar` on, turn `wovenJar` off and start the game once. Otherwise the game will not start.** If that happens, delete `Zomboid/pzbutter/woven/woven.jar` or let Steam verify the game files.
> 2. **`aotUnsigned` starts the game from a copy of its jar without the signature files, and the game then reports the jar as unverified.** To join servers with the stock game jar, turn `aotUnsigned` off (in-game options, or `PZButter.properties`) and restart. This also keeps the launcher from using `woven.jar`.

Butter Smooth Frames is a ZombieBuddy preload mod. On the first start, ZombieBuddy asks you to approve it; approve it and also choose to trust its author, since ZombieBuddy registers a preload only for a signed jar whose author is trusted. The first start after installing or updating Butter Smooth Frames runs without the preload, so workers are off until one restart. A game update switches workers off (status `revision X != list Y`) until Butter Smooth Frames is updated. Unticking Butter Smooth Frames in the mod list makes it print `[PZButter] not in the active mod list; nothing is switched on` and turn nothing on; ZombieBuddy still keeps it as a preload, so its jar keeps loading at start with every feature off, and to remove it completely you delete or unsubscribe the mod, which lets ZombieBuddy drop a preload whose jar is gone. The console status lines are: `[PZButter] workers: active (...)` means the transform and pool are on; `... needs a restart` means the settings ask for workers but the preload did not run this start; `... off (<reason>)` means workers are off for that reason.

With any of `zeroFacingFix`, `numberZombiesBlended`, `zombieLodFixed3d`, `zombieModelAddBudgetUs`, `playerLosFast` or `zombieCullSortFast` on, the console gets one `[PZButter] zombies:` line a minute when any of them did something: culls and grants counted, zombies the 3D cap and the model budget turned into sprites (`capped`, `deferred`), sorts done and score misses, sight-list swaps and rebuilds, and zero-length facings kept. `zombieCullSortFast` and `playerLosFast` also log one line when they start working (`bound`, `player N swapped`).

The boot rows (`bootDirCache`, `zbScanCache`, `zbsFetchParallel`, `zbsKeyCacheHours`) cut waits in the game's file system and in ZombieBuddy. All four are off by default, and `zbScanCache` cannot be turned on at all (it crashes the boot). `zbsKeyCacheHours` keeps the signature keys an author's Steam page listed for at most that many hours (6 at most). Every jar's signature is still checked at every start, but a key an author removes stays trusted for up to that long. Leave it at 0 if that matters to you.

Each line of `frames.out` has five fields:

```
<epoch ms> <frame no> <ms since the previous frame started> <ms in the frame step> <main-thread CPU ms in the frame step>
```

Past 50 MB the file is renamed to `frames.out.1` and a new one starts.

Values can be `true`/`false`, `yes`/`no`, `on`/`off` or `1`/`0`. If the file can't be read, every feature stays off.

## Development

| Command | What it does |
|---|---|
| `./build.sh` | Compiles, runs the self-tests (`test/pzbutter/SelfTest.java`) and builds `build/PZButter.jar`. |
| `./bench.sh` | Microbenchmark of the frame clock's per-frame cost. |
| `tools/run.sh … --add-mod ID` | One measured run with mod `ID` added to the list and to the save's copy (repeatable). An A/B of a fix mod is `tools/ab.py … --arm-run-args on="--add-mod PZButter_<Target>"`. |
| `python3 tools/bench.py NAME` | Runs a benchmark definition (default `~/Zomboid/pzbutter/bench/NAME.properties`) for its repeats. `--dry-run` prints the `run.sh` commands instead. A definition names `save`, `label`, `path` (`stand`, `walk:<route>`, `drive:<route>`, `pan:<file>`), `settle` (`auto` or seconds), `warmupSec`, `measureSec`, `repeats`, and optional `spawn`, `hour`, `weather`, `scene`, `list`, `frozen`, `set.<key>=<value>`. Fewer than 5 repeats needs `frozen=true`; multiplayer saves are refused. There is no switch that stops zombies moving, so `frozen=true` is only for saves without zombies. `bench-example.properties` is a commented dense-city walk. |
| `python3 tools/benchjson.py RUN_DIR --label L` | One JSON per run folder: header from the `run:` console line, frame statistics between `measure.start` and `measure.end`, telemetry medians over the same window, `settled`, hashes of the settings and the mod list, and the definition's switches. |
| `python3 tools/compare.py A.json… --vs B.json…` | Baseline against candidate: median and range per metric, the delta, a `noise` flag when ranges overlap, and a verdict on p50 and p99. An improvement needs `max(3 %, 2 x the baseline spread)` and a p99 that is not worse; `--require-improvement` exits 1 otherwise. Warnings name differing settings or mod lists and runs that did not settle. |
| `python3 tools/fixmods.py mod/PZButter_*` | The fix-mod rules (`./build.sh` runs them): the id starts with `PZButter_`, the mod requires and loads after its target, and a mod that requires PZ Butter guards its Lua. |

**CI.** Every push builds the mod and runs the self-tests on GitHub Actions; it can also be started by hand (Actions → Build → Run workflow). **Releases.** Bump `modversion` in `mod/PZButter/42/mod.info`, then push a commit to `main` whose message contains `[build]`. GitHub Actions downloads the free Project Zomboid dedicated server (cached) to compile against, builds the mod, runs the self-tests, and publishes a release `v<modversion>` with `PZButter-<modversion>.zip`. Only the newest commit of a push is checked. If that version already has a release, the run fails.

## Butter Smooth Mods

`PZButter_Mods` ("Butter Smooth Mods") holds the fixes that wrap another mod's Lua at run time, one module per target. It requires ZombieBuddy and Butter Smooth Frames. A module loads when its target mod is enabled and stays inactive when it is absent; there is no switch for it (the master switch `enabled` still turns everything off). Changes apply at the next game start or mod-list change. The old `PZButter_<Target>` mods of the modules below stay as empty shims that require `PZButter_Mods`, so saved mod lists and servers keep working; enabling the shim also turns its module on.

| Module | Target | Side | What it does |
|---|---|---|---|
| DamnLib | damnlib | client and server | damnlib checks every loaded square against its spawn locations. This keeps an index of those locations and answers a square with none at once; the rest still go to damnlib. When damnlib's square handler is its known version, Java skips the handler for squares with no spawn location, so most loaded squares call no Lua at all. A new location marks the index stale. It stays off when another mod already wrapped the check. |
| KI5 vehicle mods | damnlib (the KI5 vehicles) | client | Runs the recognised `OnPlayerUpdate` handlers of KI5 vehicles and the other mods `tools/ki5scan.py` lists from one dispatcher at the end. It also takes over, by name, the 18 handlers that KI5 Vehicle Performance Patch lists. With KI5 Vehicle Performance Patch 1.0.0 enabled too, the module replaces that mod's dispatcher on the first tick (its caches never let go of a vehicle). With a version it does not know, the module leaves those 18 handlers to it. On foot, handlers whose work needs a vehicle are skipped; a sync-only handler runs at most every 100 ms while the vehicle, type and seat stay the same. While an every-frame handler runs, one `BaseVehicle.transmitPartModData` call per vehicle part passes per 100 ms, and the last state is sent afterwards. Needs `handlerCensus`. |
| TsarsLib | tsarslib | client | tsarslib counts every tick and, every 100th, asks the server for the other players' animation state, but only on a multiplayer client. Outside a multiplayer client it removes the poll from `OnTick` (in Java; no Lua reads that table on the client). On a multiplayer client it lets one `tsaranimations` request through per 5 minutes. Unresolved before it can ship: an earlier commit (c0fb5b2) found that other players' vehicle animations then go up to 5 minutes stale. Held for 1.0: no measured gain yet. |

Fixes for other mods that are still separate mods ship in the same Workshop item, one per target mod, named `PZButter_<Target>`. Enabling one switches its fix on; there is no setting for it. Each one requires its target mod, so it cannot be enabled without it.

| Fix mod | Target | Needs Butter Smooth Frames | What it does |
|---|---|---|---|

`mod/UNSHIPPED` lists fix mods that are kept in the repository but not packed or installed: `PZButter_DamnSpawns` (damnlib's licence forbids redistributing a modified copy), `PZButter_ProjectALifeNPCs` (shelved; the target is unverified), `PZButter_HybridCombatOverhaul` (shelved) and, for 1.0, every fix mod marked "paused: no measured gain" (see the status list under 'Mods that get optimizations').

## Recommended JVM flags (optional)

**Recommended:** `-XX:-UseZGC -XX:+UseG1GC -XX:MaxGCPauseMillis=5` (G1 with a 5 ms pause target instead of the bundled JRE's ZGC). In one session of 3 runs per arm (S6, 200 zombies, ZombieBuddy and Butter Smooth Frames only, 2026-11-05) it gave p99 17.0 ms against 20.4 ms, p50 9.6 against 10.8 ms and the 1 % low 51 against 40 fps, and the world loaded in 19 s against 34 s; boot was the same. The p99, p50 and load ranges did not overlap, and an earlier session pointed the same way.

Measured and not recommended:

| Flags | Against the stock ZGC collector |
|---|---|
| `-XX:+UseG1GC` (no pause target) | The world loads 17-23 s faster, but the game boots 11-19 s slower. |
| `-XX:+UseShenandoahGC` | Worse in p50, p99, 1 % low and boot. |
| `-Xmx4g` | Within noise. |

Boot times on a machine that is already swapping vary by a minute or more, whatever the flags.

**Let Butter write them (all off by default, need `jvmJson=true`, apply on the next launch):** `gcMode` (`stock`, `g1`, `auto`: G1 only at 4 logical cores or fewer) with `gcG1Tuned` and `gcPauseMs`; `jitSteady` (no speculative recompiles: `-XX:PerMethodTrapLimit=0 -XX:PerBytecodeTrapLimit=0 -XX:-UseTypeSpeculation`); `aotCache` (a Java AOT cache recorded on one launch and used on the next, with `aotNoIndy`, and `aotUnsigned` to start the game from a copy of its jar without the signature files, which lets the cache hold the game's own classes (the JVM never caches a signed jar's); it replaces the stock `.` classpath with the game jar and stays off when the game folder holds loose class files; the worker preload keeps running and checks every class it rewrites). `jitMode` (`tiered`, `c1play`, `c2idle`, `auto`) acts at world start and does not touch the file. A flag you already set yourself wins and Butter adds nothing for it. Before writing, Butter starts the game's own Java once with the new flags as a dry run and drops any edit the JVM refuses; the launcher JSON that last started the game is kept as `ProjectZomboid64.json.pzbutter.good` (the very first original as `.pzbutter.bak`), so if the game ever fails to start after you turned one of these on, copy the `.good` file back over `ProjectZomboid64.json`. Turn a key off and the next launch puts your file back. These cover what PZ Optimization's launcher-flag options inspire.

If you want to try flags yourself, put them in the Steam launch options before `--`, or in `vmArgs` in the launcher JSON. A game update can change the bundled JRE, so recheck any flag after an update.

## Mods that inspire Butter Smooth Frames

Butter Smooth Frames is inspired by the mods below and aims to cover what they do, in one mod. It is a clean-room project: it contains none of their code. It is written from behaviour descriptions of each mod and from the game's own bytecode.

| Mod | Author | Licence | Workshop |
|---|---|---|---|
| PZ_Optimization (pzopt) | xD3I | not stated | 3805285544 (removed from the Workshop, November 2026) |
| [B42] PZ Optimization Preloader | Antikristianos | not stated | [3818209799](https://steamcommunity.com/sharedfiles/filedetails/?id=3818209799) |
| Undying Optimizer | Mister K | not stated | [3777958977](https://steamcommunity.com/sharedfiles/filedetails/?id=3777958977) |
| Viewpoint - Smooth Frames | EhChad | MIT | [3816784011](https://steamcommunity.com/sharedfiles/filedetails/?id=3816784011) |
| Viewpoint Turbo | not stated | not stated | [3812559973](https://steamcommunity.com/sharedfiles/filedetails/?id=3812559973) |
| Viewpoint Fixes | zirmango | not stated | [3817842243](https://steamcommunity.com/sharedfiles/filedetails/?id=3817842243) |
| Viewpoint PZO Eclipse Shader Compatibility | not stated | not stated | [3815225881](https://steamcommunity.com/sharedfiles/filedetails/?id=3815225881) |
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
| Lua Budget | mito551 | not stated | not on the Workshop; merged into Butter Smooth Frames (its rules stay in `Zomboid/LuaBudget.properties`; remove the LuaBudget mod from the mod list) |

The table lists what the project aims to cover; not everything each mod does is covered yet. The Viewpoint add-ons above need the Viewpoint mod itself ([3809306528](https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528)). Butter Smooth Frames covers what the add-ons do, not Viewpoint.

**Keys inspired by Lugli - Optimizations:** `windGate`, `roomSquareIndex`; covered by existing keys: `chunkZExtentsFast`, `uiTickStagger`, `squareDefer`.

**Keys inspired by Lugli - Fast Loading:** `modInfoPrefetch`, `logoSkip`; covered by existing keys: `luaListWalk`, `modScanWalk`, `bootDirCache`, `modReadAhead`, `texCompress`, `fileInflight`, `textureBufferMb`, `skipIdChecks`, `mipmapArrays`, `findItemOnce`, `scriptParserFast`, `luaRequireIndex`, `luaStringFast`, `shaderCache`, `pngPaethFast`, `parallelDepthMaps`, `depthMapFast`, `earlyTilePacks`, `modWatchAsync`, `bootPump`, the vehicle-zone duplicate check, and the Lugli round: `demandPrio`, `vehicleWarm`, `queryCache`, `luaStringPool`, `tileJit`, `tileGeoPrefetch`, plus the Lugli buffer and pool sizing rules in `textureBufferMb` and `fileThreads`.

## Mods that get optimizations

These mods stay as they are. For each one there is a local fix mod, a separate mod that loads after the target and patches only the named hot spots in the target's Lua (and, where noted, in Java). The status column says where each stands:

- **ships**: measured gain, part of 1.0.
- **in development**: built or started, not yet measured.
- **paused: no measured gain**: the 2026-11 A/B runs (full mod list, 3 runs per arm) showed p99 within noise, so it is not in 1.0; it returns once a refinement round measures a gain.
- **paused: target unavailable**: the target mod is gone from the Workshop for now.

| Mod | Author | Workshop | Status | Fix mod |
|---|---|---|---|---|
| that DAMN Library | KI5, bikinihorst | [3171167894](https://steamcommunity.com/sharedfiles/filedetails/?id=3171167894) | ships | square index (Butter Smooth Mods, DamnLib module) |
| that DAMN Library (forced vehicle spawns) | KI5, bikinihorst | [3171167894](https://steamcommunity.com/sharedfiles/filedetails/?id=3171167894) | not shipped: its licence forbids redistributing modified copies | `PZButter_DamnSpawns` (from `DAMNSpawnsPerf`): one native call per streamed square instead of a Lua scan |
| KI5 vehicle mods | KI5 | several; see DAMN Library | ships | Butter Smooth Mods (KI5 module) runs their `OnPlayerUpdate` handlers together |
| KI5 Vehicle Performance Patch (Unofficial) | — | [3808100388](https://steamcommunity.com/sharedfiles/filedetails/?id=3808100388) | ships | covers: Butter Smooth Mods KI5 module (DamnLib for its square check); the TsarsLib module is paused |
| KI5 Performance Patch - Cache Fix | Cyrrp | [3841559119](https://steamcommunity.com/sharedfiles/filedetails/?id=3841559119) | ships | covers: the KI5 module replaces the dispatcher whose caches it bounds |
| Companion Dogs | Björn, Freylith | [3740052292](https://steamcommunity.com/sharedfiles/filedetails/?id=3740052292) | ships; no gain measured yet, being refined | `PZButter_CompanionDogs` |
| Cye's Push Doors! | Cye's | [3780683663](https://steamcommunity.com/sharedfiles/filedetails/?id=3780683663) | ships; no gain measured yet, being refined | `PZButter_CyesPushDoors` |
| Viewpoint | - | [3809306528](https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528) | ships | `PZButter_Viewpoint` (the one Viewpoint mod; starts with pack paths): a model pack's resolved path is remembered instead of looked up on disk on every call; needs Viewpoint, inactive without it |
| Evolving Traits World | MusicManiac | [2914075159](https://steamcommunity.com/sharedfiles/filedetails/?id=2914075159) | ships; no gain measured yet, being refined | `PZButter_EvolvingTraitsWorld` |
| Whose Key Is This? | [MLT]뉴비 까마귀 | [3784348098](https://steamcommunity.com/sharedfiles/filedetails/?id=3784348098) | ships; no gain measured yet, being refined | `PZButter_WhoseKeyIsThis` |
| Tsar's Common Library B42 | iBrRus, Tchernobill | [3402491515](https://steamcommunity.com/sharedfiles/filedetails/?id=3402491515) | ships; no gain measured yet, being refined | Butter Smooth Mods (TsarsLib module); `PZButter_TsarsLib` is its shim |
| Wind Sway | armaku | [3782670683](https://steamcommunity.com/sharedfiles/filedetails/?id=3782670683) | ships; no gain measured yet, being refined | `PZButter_WindSway` |
| Xen's Enhanced GUI | Xen | [3819012597](https://steamcommunity.com/sharedfiles/filedetails/?id=3819012597) | in development | `PZButter_XensEnhancedGUI` |
| Xen's Enhanced GUI with Viewpoint | Xen | [3819012597](https://steamcommunity.com/sharedfiles/filedetails/?id=3819012597) | in development | PZ Butter (`modXensEnhancedGUIViewpoint`, held off until an in-game check) covers its look-at prompt, which current Viewpoint versions leave switched off. Not run in game, not shipped yet. |
| QoL Compendium | Aspct | [3781012462](https://steamcommunity.com/sharedfiles/filedetails/?id=3781012462) | in development | `PZButter_QoLCompendium` |
| Long Term Preservation Extended | [NKD] SyCO PRiNCESS | [3597673472](https://steamcommunity.com/sharedfiles/filedetails/?id=3597673472) | ships; no gain measured yet, being refined | `PZButter_LongTermPreservationExtended` and `_Index` |
| Project A-Life NPCs | Vice, Link | [3803984183](https://steamcommunity.com/sharedfiles/filedetails/?id=3803984183) | shelved, not shipped | `PZButter_ProjectALifeNPCs`: skips per-zombie engine calls for zombies without mod data and thins out timer-gated per-frame handlers; one tick box per patch |
| Authentic Z | Authentic Peach | [2335368829](https://steamcommunity.com/sharedfiles/filedetails/?id=2335368829) | in development | `PZButter_AuthenticZ` (from `AZ_Perf`): glowstick ground-light scanning moved to Java |
| Better Generator Info | Eurymachus | [3576056135](https://steamcommunity.com/sharedfiles/filedetails/?id=3576056135) | paused: its target updated, being rebased | `PZButter_BetterGeneratorInfo` (from `BGI_Perf`) |
| Expanded Storage | Bing | [3777973578](https://steamcommunity.com/sharedfiles/filedetails/?id=3777973578) | in development | `PZButter_ExpandedStorage` (from `ExpandedStorageZB`): container capacity overrides in Java |
| Super Gore (by Mr.DOCS) | Mr.DOCS | [3833349401](https://steamcommunity.com/sharedfiles/filedetails/?id=3833349401) | in development | `PZButter_SuperGore`: intact zombies skip the dismemberment check; with PZ Butter, its server zombie handler and two `LoadGridsquare` handlers skip zombies and squares with nothing to do. Single player only |
| REVIVAL | Jaxe | [3338664412](https://steamcommunity.com/sharedfiles/filedetails/?id=3338664412) | in development | PZ Butter covers it (`modRevival`, on while the mod is enabled): its per-zombie handler runs as one Java call (needs PZ Butter and the ZombieBuddy jar) |
| Gradual Stress | Evanlet | [3777481047](https://steamcommunity.com/sharedfiles/filedetails/?id=3777481047) | in development | PZ Butter covers it (`modGradualStress`, on while the mod is enabled): the per-update stress arithmetic runs as one Java call; the original Lua runs without the jar |
| NeatUI Game Options | Soy | [3818300413](https://steamcommunity.com/sharedfiles/filedetails/?id=3818300413) | in development | PZ Butter covers it (`modNeatUIGameOptions`, on while the mod is enabled): the option search keeps its page index, moves results with one list rewrite per panel, and skips unchanged section layouts. Not run in game. |
| Vanilla Firearms Expansion | see Workshop page | [3761077099](https://steamcommunity.com/sharedfiles/filedetails/?id=3761077099) | in development | PZ Butter covers it (`modVFE`, on while the mod is enabled): vanilla-gun removal walks each loot table once; weapon-light item checks are remembered. Not run in game. |
| Enhanced Weapons | BlizzardWolf | [3794558167](https://steamcommunity.com/sharedfiles/filedetails/?id=3794558167) | in development | `PZButter_EnhancedWeapons` covers it: the retired-item purge is one pass; item names are looked up once; floor-gun checks only on squares with items. Not run in game. |
| Repairable Windows | albion | [3378304610](https://steamcommunity.com/sharedfiles/filedetails/?id=3378304610) | in development | PZ Butter covers it (`modRepairableWindows`, on while the mod is enabled): the broken-window sprite map is built at first use, not at every world load. Not run in game. |
| Whose Key Is This? [Light Keys] | see Workshop page | [3784348098](https://steamcommunity.com/sharedfiles/filedetails/?id=3784348098) | in development | `PZButter_WhoseKeyIsThisLightKeys` covers it: remembers which items get the new weights. Not run in game. |
| Convenience Door Locks | vicentegaspar | [3823290708](https://steamcommunity.com/sharedfiles/filedetails/?id=3823290708) | in development | PZ Butter covers it (`modConvenienceDoorLocks`, on while the mod is enabled): square check only on squares with a door. Not run in game. |
| Convenience Large Gates | vicentegaspar | [3823290708](https://steamcommunity.com/sharedfiles/filedetails/?id=3823290708) | in development | PZ Butter covers it (`modConvenienceLargeGates`, on while the mod is enabled): square check only on squares with special objects. Not run in game. |
| Convenience Structure Health Bars | vicentegaspar | [3823290708](https://steamcommunity.com/sharedfiles/filedetails/?id=3823290708) | in development | PZ Butter covers it (`modConvenienceStructureHealth`, on while the mod is enabled): one damaged-structure scan a second while you stand still. Not run in game. |
| Live Water | see Workshop page | [3842634322](https://steamcommunity.com/sharedfiles/filedetails/?id=3842634322) | in development | PZ Butter covers it (`modLiveWater`, on while the mod is enabled): sprinkler check only on squares with one of its parts. Not run in game. |
| Fitted Barricades | ragone | [3795414660](https://steamcommunity.com/sharedfiles/filedetails/?id=3795414660) | in development | PZ Butter covers it (`modFittedBarricades`, on while the mod is enabled): square check only on squares with a barricade. Not run in game. |
| Viewpoint Visible Loot | MrCakeguy123 | [3818189653](https://steamcommunity.com/sharedfiles/filedetails/?id=3818189653) | in development | PZ Butter covers it (`modViewpointVisibleLoot`, on while the mod is enabled): shelf check only on squares with furniture it covers. Not run in game. |
| Moodle Quarters | DahakaMVl | [2854030563](https://steamcommunity.com/sharedfiles/filedetails/?id=2854030563) | in development | PZ Butter covers it (`modMoodleQuarters`, on while the mod is enabled): still moodle icons are updated every sixth frame. Not run in game. |
| The Horse Mod | Horse team | [3661336777](https://steamcommunity.com/sharedfiles/filedetails/?id=3661336777) | in development | PZ Butter covers it (`modHorseMod`, on while the mod is enabled): horse search when the animal count changes; rider attack check only while mounted. Not run in game. |
| Project Viewpoint QOL | see Workshop page | [3811256204](https://steamcommunity.com/sharedfiles/filedetails/?id=3811256204) | in development | PZ Butter covers it (`modProjectViewpointQOL`, on while the mod is enabled): the DayZ-screen check is asked at most 20 times a second. Not run in game. |
| Size Matters | sweed | [3821185516](https://steamcommunity.com/sharedfiles/filedetails/?id=3821185516) | in development | built into PZ Butter (`modSizeMatter`, on while Size Matters is enabled): skips the body-assignment handlers for zombies whose assignment is settled (single player; built for 0.4.4) |
| Fletcher: Archery Overhaul | Fletcher team | [3813857786](https://steamcommunity.com/sharedfiles/filedetails/?id=3813857786) | in development | PZ Butter covers it (`modFletcher`, on while the mod is enabled): its square handler runs only on squares with world items, through PZ Butter's shared square mask |
| Paw Low Loot Guns | 3AZYE | [3784947858](https://steamcommunity.com/sharedfiles/filedetails/?id=3784947858) | in development | `PZButter_PLLootG`: its square handler runs only on squares with a container or an item on the ground, through PZ Butter's shared square mask (`squareFlagsHelper`; single player) |
| Legendary Utility Loot | AkyroHunter | [3839817944](https://steamcommunity.com/sharedfiles/filedetails/?id=3839817944) | in development | PZ Butter covers it (`modLegendaryUtilityLoot`, on while the mod is enabled): its square handler runs only on squares with a container, through PZ Butter's shared square mask (`squareFlagsHelper`; single player) |
| SMB Steps | SIMBAproduz | [3813489363](https://steamcommunity.com/sharedfiles/filedetails/?id=3813489363) | in development | PZ Butter covers it (`modSMBSteps`, on while the mod is enabled): its two network handlers come off their events in single player |
| Hybrid Combat Overhaul | - | [3686046560](https://steamcommunity.com/sharedfiles/filedetails/?id=3686046560) | shelved, not shipped | `PZButter_HybridCombatOverhaul`: three projectile handlers look at their list before asking Java |
| Plysken Frost Revolution | Plysken | [3732755978](https://steamcommunity.com/sharedfiles/filedetails/?id=3732755978) | paused: target shelved | `PZButter_FrostRevolution`: pins the engine's own container temperature, runs its per-frame freeze pass and thaw sweep every Nth frame or minute; its freeze and thaw rules are unchanged |
| Tien's Coolers | Tien | [3794455791](https://steamcommunity.com/sharedfiles/filedetails/?id=3794455791) | in development | `PZButter_TienCoolers`: item classification is remembered and ModData is read only when an item already has some |
| True Ragdolls & Tripping Zombies | turnip | [3746603021](https://steamcommunity.com/sharedfiles/filedetails/?id=3746603021) | in development | `PZButter_TrippingZombies`: cadence counters are kept in memory instead of ModData on every zombie, every tick |
| Zombie Visibility Fix | wget | [3814073243](https://steamcommunity.com/sharedfiles/filedetails/?id=3814073243) | in development | `PZButter_ZombieVisibilityFix`: its per-zombie update runs as one Java call; falls back to the original on any target update |
| True 3D Items | under | [3803108123](https://steamcommunity.com/sharedfiles/filedetails/?id=3803108123) | in development | PZ Butter covers it (`modProjectFullHD`, on while the mod is enabled): its per-square handler runs only on squares that hold world items, through PZ Butter's shared square mask |
| Bicycle! | RedChili | [3461415167](https://steamcommunity.com/sharedfiles/filedetails/?id=3461415167) | not shipped: its page forbids altering the mod without the author's permission | `PZButter_Bicycle`: spawn decisions once per loaded chunk instead of once per square |
| Living World | - | [3837614147](https://steamcommunity.com/sharedfiles/filedetails/?id=3837614147) | shelved, not shipped | `PZButter_LivingWorld` |
| Sunflower's Ultimate Character Overhaul | - | not on the Workshop now | paused: target unavailable | `PZButter_SunflowersUltimateCharacterOverhaul` |
| Viewpoint Extended Support | Maeiro | [3812978679](https://steamcommunity.com/sharedfiles/filedetails/?id=3812978679) | paused: target shelved | `PZButter_ViewpointExtendedSupport`: its per-tick window search looks only at the windows it needs and its reflection lookups are remembered; switches itself off on any version but 0.4.57 |
| Shelf Contents 3D | see Workshop page | [3828905319](https://steamcommunity.com/sharedfiles/filedetails/?id=3828905319) | ships, in testing | PZ Butter (`modShelfContents3D`) covers its four-times-a-second hashing of shelf contents: it runs when a container changed or every 2 s. Not run in game, not shipped yet. |
| Project Reflections V2 | see Workshop page | [3835034413](https://steamcommunity.com/sharedfiles/filedetails/?id=3835034413) | ships, in testing | PZ Butter covers (`modProjectReflectionsRefresh`, `modProjectReflectionsBack`) how often it redraws: distant reflections every second frame and one surround-capture face per frame, both off until checked by eye. Not run in game, not shipped yet. |
| Viewpoint Living Props | - | [3816442251](https://steamcommunity.com/sharedfiles/filedetails/?id=3816442251) | in development | `PZButter_ViewpointLivingProps`: caches the per-clock on-screen check; squares without a campfire or fireplace are skipped with one native check (built from 1.0.3) |
| Viewpoint Physics & Collision | see Workshop page | [3817135911](https://steamcommunity.com/sharedfiles/filedetails/?id=3817135911) | ships, in testing | PZ Butter covers it (`modViewpointPhysicsProps`, on while the mod is enabled): makes the mod work on game 42.22 again (a list type it calls was removed from the game); its debug trail stays off outside debug mode, and repeated lookups are remembered |
| Vehicle Handling & Crash Physics | see Workshop page | [3822754688](https://steamcommunity.com/sharedfiles/filedetails/?id=3822754688) | ships, in testing | PZ Butter covers it (`modViewpointVehicleHandling`, on while the mod is enabled): a parked car's state is sent in multiplayer only when it changed (with a 2 s keep-alive), car-shader work is skipped for other models, and an occupied car with the engine off may sleep like a parked one |
| Viewpoint Wind Sway | see Workshop page | [3823558761](https://steamcommunity.com/sharedfiles/filedetails/?id=3823558761) | ships, in testing | `PZButter_ViewpointWindSway`: the wind sound's per-mix FMOD calls are skipped while name and volume have not changed |

## License

Butter Smooth Frames is free software under the GNU General Public License, version 3 (see `LICENSE`). You may use, change and share it. If you distribute it, or a work based on it, the whole work must be released under the same license, with its source.

The GPL's copyleft covers Butter Smooth Frames and works based on it. It does not reach:
- **Project Zomboid itself.** The game and its code are not covered.
- **ZombieBuddy.** It stays under its own license.
- **Optimized Mods / Perf modules.** If there's optimized code from a different mod that re-implements some logic, it's up to the original mod author to decide what they allow or not allow to do with their code.
- **Other mods installed alongside Butter Smooth Frames**, for example in a modpack. They stay under their own licenses, unless they copy or adapt Butter Smooth Frames's code.

As a copyright holder, I grant permission to combine Butter Smooth Frames with, and run it inside, all three of the above.

Credit is appreciated but not required beyond what the GPL asks.
