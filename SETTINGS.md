# Butter Smooth Frames settings

Back to the [README](README.md).

The mod creates `~/Zomboid/PZButter.properties` on first start and reads it once at game start. The master switch `enabled` is on by default. Each feature has its own default, chosen from measured gain and risk; each key in the file is described there, and every setting is listed below. At every start the file is brought up to date: new keys appear with their comments, your values are kept (a value for a setting without its own line moves into `overrides`), and lines for settings the mod no longer has are dropped. The first such update saves the old file as `PZButter.properties.bak`.

> [!CAUTION]
> **Read before using `wovenJar` or `aotUnsigned` (both off by default).**
> 1. **Before you remove PZ Butter or ZombieBuddy with `wovenJar` on, turn `wovenJar` off and start the game once. Otherwise the game will not start.** If that happens, delete `Zomboid/pzbutter/woven/woven.jar` or let Steam verify the game files.
> 2. **`aotUnsigned` starts the game from a copy of its jar without the signature files, and the game then reports the jar as unverified.** To join servers with the stock game jar, turn `aotUnsigned` off (in-game options, or `PZButter.properties`) and restart. This also keeps the launcher from using `woven.jar`.

A held unit of an add-on mod (VehicleHandling `vh`, PhysicsProps `vpp`, WindSway `ws`, Atmospherics `atm`) is switched on with `+<prefix>.<name>` in the `overrides` line (for example `overrides=+ws.coverCache`) or, as before, with the JVM property `-Dpzbutter.<prefix>.<name>=true`.

<!-- keys:begin -->
## The file

`PZButter.properties` holds the master switch, one switch per group, the trade-offs you may want to choose one by one, and one `overrides` line for every other setting: `+id` (on), `-id` (off) or `id=value`, separated by spaces. A group switch set to `false` puts every setting of its group back to the game's own behaviour, whatever `overrides` says. A line for an id that no longer exists is dropped when the game starts.

| Key | Default | What it does |
|---|---|---|
| `enabled` | `true` | master switch. When false every feature below stays off and the game runs stock. |
| `defaultsRev` | `5` | written by PZ Butter; do not edit. |
| `frameFeatures` | `true` | Frame delivery and pacing. false: every setting of this group acts as in the unmodded game. |
| `systemFeatures` | `true` | CPU, GPU and memory. false: every setting of this group acts as in the unmodded game. |
| `bootFeatures` | `true` | Game start and world load. false: every setting of this group acts as in the unmodded game. |
| `luaFeatures` | `true` | Lua and mod handlers. false: every setting of this group acts as in the unmodded game. |
| `uiFeatures` | `true` | Windows and menus. false: every setting of this group acts as in the unmodded game. |
| `renderFeatures` | `true` | Rendering. false: every setting of this group acts as in the unmodded game. |
| `entitiesFeatures` | `true` | Zombies, characters and animals. false: every setting of this group acts as in the unmodded game. |
| `soundFeatures` | `true` | Sound. false: every setting of this group acts as in the unmodded game. |
| `worldFeatures` | `true` | World streaming and saves. false: every setting of this group acts as in the unmodded game. |
| `engineFeatures` | `true` | Engine internals. false: every setting of this group acts as in the unmodded game. |
| `serverFeatures` | `true` | Server and hosting. false: every setting of this group acts as in the unmodded game. |
| `modsFeatures` | `true` | Other mods. false: every setting of this group acts as in the unmodded game. |
| `overrides` | `` | every other setting, as +id (on), -id (off) or id=value, separated by spaces. Example: overrides=+cutawayFast -limiterSleep bakeFrameBudget=4 The ids and what they do are listed in SETTINGS.md. A group switch set to false beats this line. |
| `present` | `true` | unit switch for Present & pacing. false: every part of this unit acts as in the unmodded game. |
| `lowerCpuMode` | `1` | sleeps after each main, lighting and render pass while the window is behind or the game is paused: 1 = paused or window behind, 2 = only when paused and window behind, 3 = always (frame cap by sleeping 1000/fps - spent - 2 ms), 4 = never. 0 = stock, no sleeping. |
| `presentPacing` | `auto` | each frame's swap is held to a steady time after the game moment it shows (auto: with VRR). Low-lag: the hold is the 95th percentile of how late frames are ready, so only unusually early frames wait. clock: no frame waits; the simulation steps the predicted time between presents instead (changes simulation timing). |
| `vsyncAdaptive` | `false` | swap interval -1, a late frame tears instead of waiting a refresh. |
| `reflexSleep` | `false` | each frame starts later by the time finished frames would only have waited, never more than the game's own idle time. |
| `reflexBoost` | `false` | NVIDIA's prefer-maximum-performance while in a world. |
| `reflexCapFps` | `0` | with vsync, the cap (0: auto, refresh - refresh^2/3600). |
| `vblankLock` | `false` | with vsync, frames start a measured time before vblank (X11 + NVIDIA). |
| `zoomEaseMs` | `150` | a mouse-wheel zoom takes this long on a smooth curve at any frame rate (0 = the game's fixed step per frame). |
| `inputLatch` | `false` | a fresh input poll when the frame starts. |
| `driveLookSmooth` | `false` | the camera follows its offset at the same speed at every frame rate, and keeps the fraction of the look-ahead (driving, aiming, panning); models, trees, shadows and overlays follow it in fractional pixels, the ground keeps whole pixels. |
| `cameraScreenPixels` | `false` | zoomed in, the look-ahead that models, trees, shadows and overlays follow moves in whole screen pixels; the ground keeps whole offscreen pixels. |
| `slackWork` | `false` | at a frame cap, deferred jobs (chunk hand-offs, Lua load steps) run in the parked time before the next step, one at a time while they fit. |
| `logs` | `true` | unit switch for Logs & file writes. false: every part of this unit acts as in the unmodded game. |
| `power` | `true` | unit switch for CPU & GPU power. false: every part of this unit acts as in the unmodded game. |
| `memory` | `true` | unit switch for Memory & GC. false: every part of this unit acts as in the unmodded game. |
| `gcForced` | `false` | asks Java for a full memory cleanup at the main menu, after a world loads, and when memory is tight. Each one can freeze the game briefly. |
| `launch` | `true` | unit switch for Launch flags. false: every part of this unit acts as in the unmodded game. |
| `loadCache` | `true` | unit switch for Load from cache. false: every part of this unit acts as in the unmodded game. |
| `loadParallel` | `true` | unit switch for Load in parallel. false: every part of this unit acts as in the unmodded game. |
| `parsers` | `true` | unit switch for Faster parsers & decoders. false: every part of this unit acts as in the unmodded game. |
| `bootScreens` | `true` | unit switch for Boot screens. false: every part of this unit acts as in the unmodded game. |
| `wovenJar` | `false` | !!! WARNING: before removing PZ Butter or ZombieBuddy, turn this off and start the game once, or delete Zomboid/pzbutter/woven/woven.jar. Otherwise the game does not start !!! One launch saves the game classes as ZombieBuddy and PZ Butter change them into Zomboid/pzbutter/woven/woven.jar; with jvmJson, aotCache and aotUnsigned the launcher then loads them from it, so the AOT cache can hold them. A changed game, mod or setting gives a normal start and a new jar. |
| `shaderBinaryCache` | `false` | the game's and the mods' linked shader programs are kept as the graphics driver's own binaries in Zomboid/cache/pzbutter-programs and loaded in place of the compile and link on the next start (Viewpoint keeps its own the same way). A new driver, a changed shader or any refusal compiles as normal. Ships off until the first in-game check. |
| `fileThreads` | `-1` | width of the file thread pool (0 = stock 2-4; -1 = Lugli's rule: 0 when cores < 6, else cores minus 2, 5-12; raised only, not reverted after the load). |
| `animFolderMissing` | `true` | the per-mod animation folder walk only runs when the folder exists; a missing AnimSets or actiongroups folder no longer logs a NoSuchFileException with a stack. |
| `animFolderScope` | `false` | the walk for each animation state folder runs only on roots that listed that state in the same load; roots without it are skipped for that load only (the listing itself verifies each checked folder). |
| `workshopAutoInstall` | `false` | workshopAutoInstall (steam, multiplayer join): the server's workshop confirm screen presses its install button 1.2 s after every required item shows its details, no error showed and the items needing download stay under 3 GB; holding Esc keeps the screen open. |
| `bootDirCache` | `false` | during boot, worker threads list every active mod folder once and the game's folder, path and attribute questions are answered from that list. Paths with links, junctions, %, non-ASCII, trailing dot or space take the game's code. Same lists, order and strings. Ends when the world loads. |
| `jvmJson` | `false` | PZ Butter edits the launcher's vmArgs in ProjectZomboid64.json for the next launch (a heap of half the RAM when you set none, plus the flag keys below). Off: it only undoes its own entries. |
| `jitMode` | `tiered` | tiered = stock; c1play = no C2 compilation after the world starts (fewer compile bursts on 4 cores, about 7 % less fps); c2idle = C2 compiler threads at idle priority (Linux JVM only); auto = c1play at 4 logical cores or fewer. |
| `noIntroWait` | `true` | the click-to-start prompt of a new game appears as soon as the world is loaded instead of after the 33 s intro (single player). |
| `noClickToStart` | `false` | the loading screen goes into the world by itself once loading is done, instead of waiting for a click (single player; a new game still waits for the intro unless noIntroWait is on). |
| `noLoadingScreen` | `false` | while a single-player world loads the screen stays plain black, and the fade-in from black on entry is skipped; the lighting thread runs at 240 fps until the world is lit, three seconds at most. Errors and dialogs still show. |
| `logoSkip` | `true` | the studio logo and attribution screens at game start are skipped. |
| `luaEngine` | `true` | unit switch for Lua engine. false: every part of this unit acts as in the unmodded game. |
| `luaBudget` | `true` | the merged LuaBudget mod. Its rules stay in Zomboid/LuaBudget.properties; no rules, no effect. |
| `errorBoxOff` | `false` | the red on-screen ERROR counter box is not drawn; errors still go to the log. |
| `luaJit` | `false` | Lua functions the interpreter has entered 1,000 times are compiled to Java bytecode on a background thread; results, errors, error lines and coroutines stay the game's. Debug mode and luaLoadPrefilter tracing take the interpreter. Off while devLuaOpCensus counts. Off by default. |
| `fastDebugLua` | `false` | with -debug only. The Lua interpreter stops running the debugger's per-instruction work (line and local-variable tracking) until a breakpoint is set; mod Lua is much faster in debug. The cost: pause and step buttons do nothing until a breakpoint exists. Without -debug nothing changes. |
| `luaTickHz` | `0` | handlers of OnTick, OnPlayerUpdate and OnTickEvenPaused run at this rate when the frame rate is higher (0 = stock; 60 = about 60 Hz). |
| `luaZombieLod` | `false` | handlers of OnZombieUpdate run every update only for zombies near a player; zombies on screen get them about 10 times a second and the rest about 4 times, stretched when they cost more than 2 ms a frame. |
| `ui` | `true` | unit switch for UI, map included. false: every part of this unit acts as in the unmodded game. |
| `lighting` | `true` | unit switch for Lighting. false: every part of this unit acts as in the unmodded game. |
| `bakes` | `true` | unit switch for Chunk textures & bakes. false: every part of this unit acts as in the unmodded game. |
| `cutaway` | `true` | unit switch for Cutaway, roofs & trees. false: every part of this unit acts as in the unmodded game. |
| `weather` | `true` | unit switch for Weather effects. false: every part of this unit acts as in the unmodded game. |
| `gpu` | `true` | unit switch for GPU submission. false: every part of this unit acts as in the unmodded game. |
| `visibility` | `true` | unit switch for Visibility & occlusion. false: every part of this unit acts as in the unmodded game. |
| `lightSwitchCheckMs` | `0` | a light switch reuses its power answer for this many milliseconds of real time (0 = stock; 250 = a quarter second at any frame rate), so a power change shows that late. |
| `lightingFps` | `0` | the lighting thread's rate, 1 to 120 (0 = leave the game's value); it changes lighting smoothness, not main-frame time. |
| `gridStackInterval` | `0` | the buildings-in-front scans run every this many frames while you stay put and are not aiming or climbing (0 = stock; 8), so a hide may show a few frames late. |
| `roofHideDebounceFrames` | `0` | a carport roof's hide or show must hold this many frames before it changes (0 = stock; 8), so it doesn't flicker. |
| `cutawayRadius` | `0` | cutaway wall checks only reach chunks this close to you (0 = stock; 6); only far zoomed-out views change. |
| `weatherFxAuto` | `false` | while frames are limited by the graphics card, rain, snow and fog effects are drawn at half the screen size and stretched back (softer edges); full size again after 3 calm seconds. Off by default: it changes the picture. |
| `treesInChunkTexture` | `false` | trees that are not fading or cut away are drawn into the chunk textures instead of every frame (the game's own tree bake, switched on). |
| `driveTreeCutaway` | `true` | true is the game's rule (while driving every tree near the car turns see-through); false uses Build 42.20's rule while driving. |
| `translucentTilesInChunkTexture` | `false` | fences, railings, signs and wall decorations are drawn into the chunk textures instead of every frame. |
| `bakeMipLevels` | `0` | chunk textures keep only this many detail levels after a redraw (0 = all of them, the game's way; 3 keeps the full one and two smaller, enough for the widest zoom). |
| `bakeScheduler` | `false` | chunk texture redraws are spread over frames under the budgets below; a waiting texture keeps its last picture. New chunks and object changes never wait. |
| `persistentVbo` | `false` | the sprite and puddle ring buffers keep persistently mapped storage (OpenGL 4.4) instead of new storage and a map per 64 KB batch. |
| `qualityMayLower` | `true` | the quality governor may lower blood decals, puddles, skybox and reflections while the frame rate is under target; off keeps every step at your settings (the other governors are unaffected). |
| `mipmapArrays` | `false` | texture mip levels and the alpha premultiply are computed on plain arrays instead of byte by byte on the native buffers. |
| `lightingBudget` | `0` | a lighting change refreshes the square light info of at most this many chunks a frame (oldest change first) and the rest follow on the next frames instead of all in one frame; 0 = stock, all at once. 8 is the value to try. |
| `lightingNewChunkBudget` | `0` | a lighting pass lights at most this many never-lit chunks (nearest the centre first); the others keep waiting for the next pass. A big backlog (a load or a teleport) turns it off until all are lit. 0 = stock, all at once. |
| `characters` | `true` | unit switch for Characters on screen. false: every part of this unit acts as in the unmodded game. |
| `entity` | `true` | unit switch for Entity update. false: every part of this unit acts as in the unmodded game. |
| `numberZombiesBlended` | `0` | how many of the most relevant zombies get blended animations (0 = the game's 20; 1 to 64). Fewer looks stiffer and costs less. |
| `zombieLodFixed3d` | `0` | changes the simulation. At most this many zombies are drawn as 3D models, the rest as flat sprites that update less often, as the game does past 510 (0 = the game's 510; 50 to 510). |
| `zombieModelAddBudgetUs` | `0` | changes the simulation for a few frames. Microseconds a frame for zombies getting their 3D model; past it they stay sprites a frame longer (0 = no limit, as the game). |
| `zombieSimLodTiles` | `0` | changes the simulation. Zombies and animals farther than this many tiles from every player update less often, one step more than the game's 30/60/80 (0 = off). |
| `zombieFovAwareness` | `false` | a zombie's sight test rejects targets outside a 90 degree cone around its facing. Changes which zombies notice the player, so it is off by default. |
| `zombieAnimDistantSkip` | `false` | zombies farther than zombieAnimDistantTiles from every player refill their bone matrices on one of every zombieAnimDistantEvery of their own updates (staggered); movement, events and the animation clock stay stock. A busy zombie (fighting, aimed at, holding or carrying items, its model new) always refills. Changes what you see. Off until the in-game check. |
| `entityUpdateParallel` | `true` | the calm zombies of each update bucket run their update (simulation level, pre-update, frame step, update) on PZ Butter's frame workers, one zombie per task, and the game thread waits for them. Players, animals, vehicles, physics objects and dead bodies stay on the game thread. Lua events fired on a worker are replayed on the game thread in queue order. A worker that throws switches the key off for the session. Needs frameThreads of 2 or more, luaWorkerGate and a restart; the census gate passed (R-213: no unguarded worker write in S6 or the S4 walk). |
| `zombieSpawnSpread` | `false` | single player; zombies the native population makes real in one step are created oldest first under a per-frame budget instead of all at once, so a horde arriving does not cost one long frame. Zombies near a player are created at once, none waits past 3 s, and the first 3 s after the load are created at once. The same zombies a few frames later; random draws shift in their sequence. Off by default. |
| `zombieLodDynamic` | `false` | the model cap (up to 510) and the blended-animation count (up to 20) follow one detail level: a median game step over 90 percent of the frame cap's budget lowers it (more the further over) and blocks climbing for 3 seconds, a p90 under 70 percent raises it a small step. Uncapped, the target is zombieLodUncappedFps (0 = stock detail). Off by default. |
| `zombieFirstSightSprite` | `false` | when a horde comes into view, the clothing composites of its zombies are built a few at a time (0.6 ms of render-thread time a frame, at least one) instead of all in the frame they are first drawn; a zombie that has to wait is not drawn that frame (the game's own not-ready state, no body sprite) and waits at most 250 ms; when the budget cannot clothe all waiting ones in that time, a frame builds the even share that can. A zombie already clothed once does not wait. Off by default. |
| `sound` | `true` | unit switch for Sound. false: every part of this unit acts as in the unmodded game. |
| `soundTickHz` | `0` | ambience and zombie sound parameters refresh at this rate (0 = stock; 60 refreshes them at 60 Hz). |
| `corpseFliesCap` | `false` | flies around corpse piles are counted up to 12, which also lowers corpse sickness next to piles above 12. |
| `audioLimiter` | `false` | changes what you hear. Loud peaks are held under the ceiling below, using FMOD's own limiter on the master output. |
| `streaming` | `true` | unit switch for World streaming. false: every part of this unit acts as in the unmodded game. |
| `squareDefer` | `false` | other mods' chunk and square handlers run a little later, nearest chunk first, under a small per-frame budget, so a fast drive does not turn a run of fresh chunks into one long tick. |
| `chunkHandoffDivisor` | `0` | joins per frame capped by 1 + queued/divisor (0 = off). |
| `hotsaveIntervalSec` | `0` | seconds between hot saves of the world's other state (map meta, zones, animals, game time, visited map, entities, and an extra character save), which stock writes on the game thread each time the chunk save queue empties (0 = stock, the default). DANGER after a crash or power loss: changed map areas are still saved as before, so the saved map can be newer than your character. The game still saves the character and vehicles on its own 10-second timer, but stock also saves the character right after the map. An item moved in those seconds between your character and the ground or a container in the world can end up in both places or in neither. The other state can be up to this many seconds older. Saving and quitting normally always write everything. |
| `vehicleSmooth` | `false` | while frames come evenly (a cap or vsync that holds), the vehicle physics step rate is the smallest multiple of the frame rate that is at least 100 Hz, so every frame has the same number of steps and driving does not judder. Uneven frames and multiplayer keep the game\'s 100 Hz. Bumps from bodies under a moving car are applied once per step, so they grow with the step rate. |
| `chunkGridWidth` | `0` | how many chunks wide the loaded grid is. 0 keeps the game's own width (at most 19); a number from 5 to 41 is rounded up to odd and may be below stock (less to simulate, light and draw, but the world ends nearer the screen edge when zoomed out); auto is the narrowest grid, never below stock, that covers the screen at the widest zoom. A wider grid loads more chunks. |
| `centerFirstLoad` | `false` | at a world load the chunks nearest the spawn load first, the loader stops waiting once the 7 x 7 chunks around it are in, and the rest of the grid keeps streaming while you play. Single player only. |
| `lookups` | `true` | unit switch for Fast lookups. false: every part of this unit acts as in the unmodded game. |
| `server` | `true` | unit switch for Server & network. false: every part of this unit acts as in the unmodded game. |
| `modHookSafety` | `false` | a hook of another installed Java mod that throws an error no longer reaches the game code it runs in: the error is logged once per hook class and that call of the hook does nothing, as if the mod had caught it. Changes what happens when another mod fails, so it is off by default. PZ Butter's own hooks are not touched. |
| `modProfile` | `custom` | custom uses modCompat and uiRetainedMods as written; performance = modCompat report and uiRetainedMods true; compatibility = modCompat auto and uiRetainedMods false. |
| `modCompat` | `off` | other Java mods that patch a game method PZ Butter replaces, or replace one PZ Butter patches. off; report (list them at start); auto (also switch those PZ Butter features off). |

## Every setting, by group

Kind: speedup (only cost changes), trade-off (you could notice something besides speed), diagnostic (logs and files only), dev (developer tools). Default `always on`: a fix, applied whatever the file says. Where: `line` = its own line in the file, `overrides` = set it in the overrides line, `its unit` = follows the unit's switch, `fixed` = not settable (a line for it is dropped).

### Frame delivery and pacing (switch: `frameFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `present` | tradeoff | `true` | line | unit switch for Present & pacing. false: every part of this unit acts as in the unmodded game. |
| `limiterSleep` | speedup | `true` | its unit | the frame limiter sleeps until 0.2 ms before the frame instead of spinning. |
| `lowerCpuMode` | tradeoff | `1` | line | sleeps after each main, lighting and render pass while the window is behind or the game is paused: 1 = paused or window behind, 2 = only when paused and window behind, 3 = always (frame cap by sleeping 1000/fps - spent - 2 ms), 4 = never. 0 = stock, no sleeping. |
| `renderIdleWait` | speedup | `false` | its unit | the render thread waits for the next frame instead of spinning. |
| `presentPacing` | tradeoff | `auto` | line | each frame's swap is held to a steady time after the game moment it shows (auto: with VRR). Low-lag: the hold is the 95th percentile of how late frames are ready, so only unusually early frames wait. clock: no frame waits; the simulation steps the predicted time between presents instead (changes simulation timing). |
| `vrr` | tradeoff | `off` | overrides | variable refresh (auto: detected from the display driver). |
| `vrrCap` | tradeoff | `false` | overrides | with VRR, uncapped or above the panel's max caps at refresh - refresh^2/3600. |
| `borderlessFullscreen` | tradeoff | `off` | overrides | the borderless window becomes a fullscreen window at the desktop mode (auto: with VRR). |
| `vsyncAdaptive` | tradeoff | `false` | line | swap interval -1, a late frame tears instead of waiting a refresh. |
| `gpuWaitAfterSwap` | speedup | `false` | its unit | with gpuMaxFrames, the render thread waits for the GPU right after a swap instead of before the next one, in short slices, serving the game's input requests meanwhile. |
| `gpuMaxFrames` | speedup | `2` | fixed | at most this many frames queued for the GPU (0: off). Acts only when the GPU falls behind. |
| `reflexSleep` | tradeoff | `false` | line | each frame starts later by the time finished frames would only have waited, never more than the game's own idle time. |
| `reflexBoost` | tradeoff | `false` | line | NVIDIA's prefer-maximum-performance while in a world. |
| `reflexCapFps` | tradeoff | `0` | line | with vsync, the cap (0: auto, refresh - refresh^2/3600). |
| `vblankLock` | tradeoff | `false` | line | with vsync, frames start a measured time before vblank (X11 + NVIDIA). |
| `zoomEaseMs` | tradeoff | `150` | line | a mouse-wheel zoom takes this long on a smooth curve at any frame rate (0 = the game's fixed step per frame). |
| `zoomEase` | speedup | `0.25,0.1,0.25,1.0` | fixed | the zoom curve as a cubic Bezier x1,y1,x2,y2 (CSS "ease"); only with zoomEaseMs. |
| `windowPump` | speedup | `false` | its unit | Windows only. While the game thread holds a frame for 300 ms during the join, a background thread pumps the window's message queue so the window does not turn 'Not Responding'; it ignores close requests during the hold and stops after 6 minutes. Windows untested. Linux and macOS do nothing. |
| `frameThreads` | speedup | `0` | overrides | width of PZ Butter's frame worker pool for the zombie update on workers. Needs luaWorkerGate and one restart after it changes (0 or 1 = no pool, no class changes). Max 32. |
| `inputLatch` | tradeoff | `false` | line | a fresh input poll when the frame starts. |
| `keyboardFresh` | speedup | `true` | its unit | the keyboard is read from the poll this frame swapped in. |
| `frameStartGate` | speedup | `true` | its unit | wait for the render thread before reading input. |
| `cursorLatch` | speedup | `false` | its unit | the cursor is moved to the newest pointer position just before the frame is drawn. |
| `aimHoldMs` | speedup | `150` | fixed | right-button hold before aiming starts. |
| `pressureLadder` | tradeoff | `true` | its unit | with qualityGovernor, the governors step in one order, cheapest visible loss first: the GPU clock level (gpuPstate) steps up only once the quality tiers are at their last; back up in reverse. Each keeps its own measurements. |
| `driveLookSmooth` | tradeoff | `false` | line | the camera follows its offset at the same speed at every frame rate, and keeps the fraction of the look-ahead (driving, aiming, panning); models, trees, shadows and overlays follow it in fractional pixels, the ground keeps whole pixels. |
| `cameraScreenPixels` | tradeoff | `false` | line | zoomed in, the look-ahead that models, trees, shadows and overlays follow moves in whole screen pixels; the ground keeps whole offscreen pixels. |
| `frameClockSmooth` | tradeoff | `false` | its unit | each frame's simulated time is a whole number of frame periods, with the period learned from the frames; the remainder carries and is fed back at most 1 % of a period per frame. Changes simulation timing. |
| `rightDoubleTap` | speedup | `true` | its unit | a quick right-click double tap opens the context menu instead of being swallowed; a held right press still aims. |
| `slackWork` | tradeoff | `false` | line | at a frame cap, deferred jobs (chunk hand-offs, Lua load steps) run in the parked time before the next step, one at a time while they fit. |
| `frameBudgetShared` | tradeoff | `false` | its unit | with slackWork (a frame cap), chunk hand-offs, new zombie models, zombie spawns and deferred mod square handlers also stop for the frame when the next one no longer fits the time left before the cap, instead of each assuming the whole frame is theirs (each keeps its own budget too; the first of a frame always runs). Off until a frame-log A/B sets a default. |
| `workers` | speedup | `0` | overrides | with parallel, how many worker threads recalculate chunks while playing. 0 picks half the cores minus one (1 to 15). 1 keeps the stock single thread. |
| `zoomRetain` | speedup | `false` | its unit | a chunk texture that leaves the screen when the camera zooms in is kept while the chunk is within the widest zoom's view, so zooming back out does not redraw them all in one frame; the returning ones are redrawn a few a frame, nearest first, and the old texture shows meanwhile. |
| `reflexBoostAdaptive` | tradeoff | `false` | overrides | with reflexBoost, hold prefer-maximum-performance only while the GPU frame time is above 70 % of the frame interval and release it after 2 s under 50 %, so a menu, a pause or a light scene does not pin the clock. Needs a frame cap. Off by default. |
| `vblankLockFrame` | tradeoff | `false` | overrides | with vblankLock, the delay moves earlier: the render thread waits before it takes the next game frame (which opens the game thread's slot) until the next vblank minus the time a frame needs from release to swap (p95 of the last 120, plus 1 ms), so the frame starts on fresher input and still makes the flip. On X11 the vblank time comes from GLX_OML_sync_control when the driver has it (Mesa and NVIDIA), else from the last swap. Off by default. |
| `borderlessBypass` | speedup | `false` | its unit | with borderlessFullscreen on or auto (X11), the window is not switched to a monitor window; it gets the compositor-bypass hint (_NET_WM_BYPASS_COMPOSITOR) instead, so a compositor that honours it unredirects the window and grants VRR without that window's focus and alt-tab quirks. Off by default. |
| `burstGovernor` | tradeoff | `false` | its unit | with zombieSpawnSpread, zombieModelAddBudgetUs and slackWork (a frame cap), a step that began more than 1 ms after the previous step's cap slot is heavy: queued zombies are then created under 150 microseconds (aged ones still come) and new zombie models are promoted only in every 4th heavy step, so the work moves to the lighter steps after. Off by default. |

### CPU, GPU and memory (switch: `systemFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `logs` | tradeoff | `true` | line | unit switch for Logs & file writes. false: every part of this unit acts as in the unmodded game. |
| `power` | tradeoff | `true` | line | unit switch for CPU & GPU power. false: every part of this unit acts as in the unmodded game. |
| `memory` | tradeoff | `true` | line | unit switch for Memory & GC. false: every part of this unit acts as in the unmodded game. |
| `luaGcNoop` | speedup | `false` | its unit | a mod's collectgarbage no longer forces a full collection. Off by default. |
| `lightingSyncPark` | speedup | `false` | its unit | the lighting thread parks to its next update instead of yield-spinning. Off by default. |
| `corePlacement` | speedup | `false` | its unit | latency threads on performance cores on hybrid CPUs. Off by default. |
| `coreIsolate` | speedup | `false` | its unit | with an SMT CPU on Linux, the game and render threads keep coreIsolateCores physical cores (one logical CPU each) and every other thread is kept off both logical CPUs of those cores. Off by default. |
| `coreIsolateCores` | speedup | `2` | fixed | with coreIsolate, how many of the best physical cores are kept for the game and render threads. |
| `coreIsolateClamp` | speedup | `false` | its unit | with coreIsolate, utilization clamps instead of core masks (Linux sched_setattr): game and render threads at least 80 %, other threads at most 30 %. Works with or without SMT. Off by default. |
| `coreIsolateL3` | speedup | `false` | its unit | with coreIsolate, the reserved cores are taken from the best core's L3 cache domain only (a CPU with several core complexes). Off by default. |
| `gpuPstate` | speedup | `false` | its unit | AMD on Linux: a steady GPU clock level from each frame's GPU time. Off by default. |
| `gpuPstateCtx` | tradeoff | `false` | its unit | AMD on Linux, no root: a stable GPU clock level for this process's own context (the amdgpu context ioctl on the render node), chosen from the p90 of the last second's GPU frame times: up at once above 85 % of the frame interval, down after three calm seconds when the slowdown measured there still fits, a failed step down waits 6, 12 ... 64 seconds. Auto while uncapped, loading or with VRR. The card returns to the driver when the game exits. Off by default. |
| `workerQosMac` | speedup | `off` | fixed | macOS QoS class for the frame workers. Off by default. |
| `gpuPstateFeed` | tradeoff | `false` | its unit | with gpuPstateCtx, a feed-forward rung choice: GPU ms is fitted online from the frame's draw and bake counts (recursive least squares on the GPU timer's samples) and the rung goes up as soon as the predicted load of the frame just issued passes 85 % of the frame interval, without waiting for the second's p90. Needs a frame cap. Off by default. |
| `softHeapAdaptive` | tradeoff | `false` | its unit | moves Java's soft heap limit (SoftMaxHeapSize, used by ZGC and Shenandoah) with loading and with the memory the game keeps in use, never above the maximum heap. A lower limit makes the collector work earlier; it can cost frame time. |
| `gcForced` | tradeoff | `false` | line | asks Java for a full memory cleanup at the main menu, after a world loads, and when memory is tight. Each one can freeze the game briefly. |

### Game start and world load (switch: `bootFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `launch` | tradeoff | `true` | line | unit switch for Launch flags. false: every part of this unit acts as in the unmodded game. |
| `loadCache` | tradeoff | `true` | line | unit switch for Load from cache. false: every part of this unit acts as in the unmodded game. |
| `loadParallel` | tradeoff | `true` | line | unit switch for Load in parallel. false: every part of this unit acts as in the unmodded game. |
| `parsers` | tradeoff | `true` | line | unit switch for Faster parsers & decoders. false: every part of this unit acts as in the unmodded game. |
| `bootScreens` | tradeoff | `true` | line | unit switch for Boot screens. false: every part of this unit acts as in the unmodded game. |
| `mapObjectsFast` | speedup | `false` | its unit | a joining square with no object whose sprite name has an OnNewWithSprite or OnLoadWithSprite callback skips the game's walk over its objects. |
| `scriptParserParallel` | speedup | `false` | its unit | with scriptParserFast, a few threads read the script files and strip and tokenize them ahead of the game's loading loop; a result is used only for text equal to what the game read. |
| `demandPrio` | speedup | `true` | its unit | the engine queues every texture at priority 7 and inserts on a strict greater-than, so a menu request lands behind the whole boot backlog; at the menu band 7 becomes 9 (demand) and bulk slices mark it 3; other bands untouched. |
| `vehicleWarm` | speedup | `true` | its unit | warms car textures at the menu a few cars at a time (32 scripts per 100 ms), so loading the world does not decode them behind the loading bar. It steps aside when the texture budget fills, when a menu click is waiting, and in the first seconds of the menu; cars it did not reach load the old way during the world load. |
| `wovenJar` | tradeoff | `false` | line | !!! WARNING: before removing PZ Butter or ZombieBuddy, turn this off and start the game once, or delete Zomboid/pzbutter/woven/woven.jar. Otherwise the game does not start !!! One launch saves the game classes as ZombieBuddy and PZ Butter change them into Zomboid/pzbutter/woven/woven.jar; with jvmJson, aotCache and aotUnsigned the launcher then loads them from it, so the AOT cache can hold them. A changed game, mod or setting gives a normal start and a new jar. |
| `wovenJarMods` | tradeoff | `false` | its unit | with wovenJar, the jars of installed Java mods that ZombieBuddy accepted last session also go on the launcher class path (after the game), so the startup cache can hold their classes too. At every start each jar is checked again (the same file, the mod still active, ZombieBuddy's approval still given); one that fails is left out and is gone from the class path at the next launch. Off by default. |
| `aotTraining` | tradeoff | `false` | its unit | once, with jvmJson and aotCache. The next launch that records the AOT cache creates a new world (PZButterTraining-...), walks, drops an item so the game saves, crafts, drives a spawned car and meets a horde in it for about 4 minutes, then quits; the cache then holds profiles of play. It opens none of your saves, acts in no other world and puts Continue back; the new world stays in your load list. Do not press anything during the run. The key turns itself off when the run starts. |
| `modOptionsFast` | speedup | `false` | its unit | during a Lua (re)load, PZAPI.ModOptions.load reads ModOptions.ini once instead of once per mod (about 2 s at boot); stock load() returns at the main menu. |
| `luaLoadPrefilter` | tradeoff | `false` | its unit | an event handler that takes a map square is not called on a square like one it was seen to do nothing on, while everything it read is unchanged. 1 skip in 64 runs anyway. Needs a restart. |
| `modReadAhead` | speedup | `false` | its unit | while the join scans the mods, spare daemon threads read (and discard) the four media subtrees the animation checksum and script load will read, so the OS file cache is warm when the game reads them for real. Stops at 1.5 GB read. |
| `modFloorPackCompress` | speedup | `false` | its unit | with the texture-compression option on, mod floor packs (.floor) keep their compression bit (they upload BC3, not raw RGBA; texCompress does the encoding). Boot time rises while the pages compress. |
| `zbScanCache` | speedup | `false` | its unit | IGNORED, the row cannot be turned on (a hit crashes the boot on the full list, see SETTINGS.md). ZombieBuddy's per-mod class scans are kept on disk, keyed by the SHA-256 of the scanned jars, the package and ZombieBuddy's own jar. A hit loads the same classes by name in the same order and repeats the same Lua exposures. Signature checks are untouched. |
| `zbsFetchParallel` | speedup | `false` | overrides | ZombieBuddy reads every Java-mod author's signature keys from Steam at once, up front, instead of one author at a time. Same keys, same checks. Off by default: parallel requests draw Steam HTTP 429 and the retries sleep, so a full mod list boots slower and a jar can fail verification (Plan 30, 2026-11-21); on only by overrides=+zbsFetchParallel. |
| `zbsKeyCacheHours` | speedup | `0` | fixed | keeps the signature keys an author's Steam page listed for this many hours (at most 6; 0 = off). Every jar's signature is still checked at every start; only the page download is skipped. A key an author removes stays trusted for at most this long. |
| `skipIdChecks` | speedup | `false` | its unit | the building and room ID consistency walks on every continued save run only in debug (they only report mismatches to the debug log). |
| `noLoadFade` | speedup | `false` | its unit | no 350 ms fade to black between the finished load and the first game frame (not on the first new game of a session). |
| `shaderCache` | speedup | `false` | its unit | a model whose shader is already built takes it without a render-thread round trip. |
| `shaderBinaryCache` | tradeoff | `false` | line | the game's and the mods' linked shader programs are kept as the graphics driver's own binaries in Zomboid/cache/pzbutter-programs and loaded in place of the compile and link on the next start (Viewpoint keeps its own the same way). A new driver, a changed shader or any refusal compiles as normal. Ships off until the first in-game check. |
| `lotReadFast` | speedup | `false` | its unit | lot files' integers are read from the file buffer already in memory; same values, fewer calls. |
| `loaderCpuFixes` | speedup | always on | fixed | vehicle zones are de-duplicated in one pass (debug string built only when vehicle debug is on), and the load waits for the world streamer in 2 ms steps instead of 100 ms. |
| `scriptParserFast` | speedup | `true` | its unit | large script texts have their comments stripped in one pass, with the same result. |
| `textureBufferMb` | speedup | `-1` | fixed | during the world load, decoded texture data that may wait for upload before decoders pause, in MB (0 = stock 50; -1 = Lugli's measured rule: heap below 4 GB / 4, else / 2, 64-2048 MB). |
| `fileThreads` | tradeoff | `-1` | line | width of the file thread pool (0 = stock 2-4; -1 = Lugli's rule: 0 when cores < 6, else cores minus 2, 5-12; raised only, not reverted after the load). |
| `fileInflight` | speedup | `-1` | overrides | during the world load, file tasks in flight at once (0 = stock 16; -1 = 64 where fileThreads auto widens the pool, else stock; needs the preload start). |
| `modWatchAsync` | speedup | `true` | its unit | mod media folders are watched from a background thread; the game thread no longer walks them at boot. |
| `texCompress` | tradeoff | `true` | its unit | textures are BC3-encoded on the file pool instead of compressed on the render thread. Acts only with the game's texture compression on, where the driver compresses to S3TC itself. Needs one restart after a change. |
| `characterTexturePaths` | speedup | `false` | its unit | the smart-texture overlay entry points build their mask path strings once per body part, not once per call. |
| `modelPathCache` | speedup | `false` | its unit | AnimatedModel/PopTemplateManager processModelFileName answers each normalised model path from a cache keyed by the input string. |
| `animTransformPool` | speedup | `false` | its unit | Matrix4f objects used for model and skin transform sizing come from a pool with an explicit owner, so a released transform is not allocated again. |
| `enumParseCache` | speedup | `false` | its unit | StringUtils.tryParseEnum and the NetworkVariables fromString methods (ThumpType, WalkType, ZombieState) answer from a hash map of the enum names instead of a throw-caught valueOf or a linear scan; same answer for a name that exists and for one that does not. |
| `animFolderMissing` | tradeoff | `true` | line | the per-mod animation folder walk only runs when the folder exists; a missing AnimSets or actiongroups folder no longer logs a NoSuchFileException with a stack. |
| `animFolderScope` | tradeoff | `false` | line | the walk for each animation state folder runs only on roots that listed that state in the same load; roots without it are skipped for that load only (the listing itself verifies each checked folder). |
| `workshopAutoInstall` | tradeoff | `false` | line | workshopAutoInstall (steam, multiplayer join): the server's workshop confirm screen presses its install button 1.2 s after every required item shows its details, no error showed and the items needing download stay under 3 GB; holding Esc keeps the screen open. |
| `modScanWalk` | speedup | `false` | its unit | inside loadMod the file list and the relative paths come from one directory walk per root; a root with a link, junction, %, non-ASCII, trailing-dot/space or dot-segment name keeps the game's code. Same list, order and strings. |
| `bootDirCache` | tradeoff | `false` | line | during boot, worker threads list every active mod folder once and the game's folder, path and attribute questions are answered from that list. Paths with links, junctions, %, non-ASCII, trailing dot or space take the game's code. Same lists, order and strings. Ends when the world loads. |
| `jvmJson` | tradeoff | `false` | line | PZ Butter edits the launcher's vmArgs in ProjectZomboid64.json for the next launch (a heap of half the RAM when you set none, plus the flag keys below). Off: it only undoes its own entries. |
| `gcMode` | tradeoff | `stock` | fixed | the garbage collector of the next launch, written to the launcher JSON (needs jvmJson): stock = the launcher's own (undo), g1 = G1 in every vmArgs array that selects ZGC (an array that already selects G1 is left alone; the tuned set and pause target still go in), auto = G1 only at 4 logical cores or fewer. Applies on the next launch. |
| `gcG1Tuned` | tradeoff | `false` | its unit | with gcMode=g1 on Java 25, also write a tuned G1 flag set (short pauses, 5 ms target) when the running JVM knows every flag and your launcher JSON does not already set one of them. |
| `gcPauseMs` | tradeoff | `0` | fixed | G1 pause target in ms with gcMode=g1; 0 = G1's own default (5 ms with gcG1Tuned). |
| `jitSteady` | tradeoff | `false` | its unit | write -XX:PerMethodTrapLimit=0 -XX:PerBytecodeTrapLimit=0 -XX:-UseTypeSpeculation to the launcher JSON (needs jvmJson): the optimising compiler stops throwing code away after an uncommon trap. Skipped when you set one of them yourself. Applies on the next launch. |
| `aotCache` | tradeoff | `false` | overrides | a Java AOT cache of one whole session, recorded on one launch and used on the following ones (needs jvmJson). Stays off with foreign AOT flags in the launcher JSON, in harness runs and after a game or mod file changed (it re-records). PZO measured no fps gain; the gain is load time. Replaces the launcher classpath with its jars (-Djava.class.path; the stock '.' would stop the JVM from creating a cache), so it stays off when the game folder holds loose class files or the classpath another directory. The worker preload keeps working: it checks every class it rewrites and turns itself off if the cache kept one from being rewritten. |
| `aotUnsigned` | tradeoff | `false` | its unit | with aotCache, the launcher starts the game from a copy of projectzomboid.jar without its signature files (made in Zomboid/pzbutter/aot, about 70 MB). The JVM never caches classes of a signed jar, so without this the cache holds only Java's own classes; with it about 80 % of the game's classes come from the cache. The game's own integrity check (zombie.core.IntegrityReport) then reports the jar as unverified in its version string; servers may see that. After a game update the first launch still runs the old copy (it is rebuilt for the next one). Off puts the stock jar back. |
| `aotNoIndy` | tradeoff | `true` | its unit | with aotCache, record without AOT class linking (-XX:-AOTClassLinking), which keeps the recording JVM from crashing on exit on some Java 25 builds. |
| `jitMode` | tradeoff | `tiered` | line | tiered = stock; c1play = no C2 compilation after the world starts (fewer compile bursts on 4 cores, about 7 % less fps); c2idle = C2 compiler threads at idle priority (Linux JVM only); auto = c1play at 4 logical cores or fewer. |
| `tileJit` | speedup | `true` | its unit | a compiler directive keeps the small compiler on IsoWorld.LoadTileDefinitions, which the big one bails out of (about 12s of OSR compilation); with inlining into it disabled the small compiler finishes in about 4s. |
| `tileGeoPrefetch` | speedup | `true` | its unit | tileGeometry.txt is parsed on a background thread from the start of boot and awaited where the engine would parse it inline (several megabytes); needs the one-pass script parser. |
| `worldgenPatternCache` | speedup | `false` | its unit | the world generator's floor placement rules compile each pattern once instead of on every check. |
| `zoneEdgePrefilter` | speedup | `false` | its unit | when map zones are tested against a chunk's sides, polygon edges far from the tested side skip the intersection arithmetic. |
| `kidsRoomMemo` | speedup | `false` | its unit | while a house is being trashed during chunk generation, each room's 'is it a kids room' answer is scanned once instead of once per wall square. |
| `voronoiFast` | speedup | `false` | its unit | the zombie-density noise of a map cell is computed once per sector instead of re-drawn nine times per sample (same numbers). |
| `depthMapFast` | speedup | `false` | its unit | a tile's depth values are read from the decoded page one row at a time instead of one pixel at a time. |
| `pngPaethFast` | speedup | `false` | its unit | PNG decoding unfilters Paeth rows of four-byte pixels with the neighbours in locals, and copies palette images through a 256-entry table, one line at a time. |
| `packIndex` | speedup | `false` | its unit | the end of each page of an old-format texture pack is remembered in a small file in the cache, so later boots seek to it instead of reading the page byte by byte. |
| `noIntroWait` | tradeoff | `true` | line | the click-to-start prompt of a new game appears as soon as the world is loaded instead of after the 33 s intro (single player). |
| `noClickToStart` | tradeoff | `false` | line | the loading screen goes into the world by itself once loading is done, instead of waiting for a click (single player; a new game still waits for the intro unless noIntroWait is on). |
| `bootFileThreads` | speedup | `-1` | overrides | with bootPump, how many file loading threads the game has while the pump runs; -1 is cores - 6 (at least 2), 0 leaves the pool alone. Never fewer than it already has. |
| `bootPump` | speedup | `false` | its unit | while the game boots, a background thread hands finished file loads (texture pages, animations) to the game as each finishes (checking at least every 3 ms) instead of waiting for the first frame, with more loading threads and up to 128 files in progress. |
| `earlyModels` | speedup | `false` | its unit | the 3D model manager starts right after the scripts load, so the animation imports run during the Lua load instead of after it. |
| `preloadAnimSets` | speedup | `false` | its unit | the player and zombie animation-set files are parsed on a background thread during boot, and the animals' during world loading. |
| `parallelDepthMaps` | speedup | `false` | its unit | the tile depth-map PNGs are decoded on the file pool in parallel instead of one at a time under a lock. |
| `earlyTilePacks` | speedup | `false` | its unit | the tile texture packs are registered and the tile depth maps start decoding during the boot instead of at its end. |
| `bodyAtlasPrewarm` | speedup | `false` | its unit | the 128 generic zombie body pictures used for far zombies are made a couple per frame after the world is up, so the first horde does not make them all at once. |
| `noLoadingScreen` | tradeoff | `false` | line | while a single-player world loads the screen stays plain black, and the fade-in from black on entry is skipped; the lighting thread runs at 240 fps until the world is lit, three seconds at most. Errors and dialogs still show. |
| `itemParamSwitch` | speedup | `false` | its unit | an item script line finds its branch by table instead of walking about 360 name comparisons (script load only). |
| `luaPrecompile` | speedup | `false` | its unit | the game's and every mod's Lua files are compiled on background threads while the game boots, and a file the game loads later takes the finished result. |
| `animClipCache` | speedup | `false` | its unit | the clips of an imported animation file are kept in the cache folder, so later boots read them instead of importing the file again. |
| `loadWorkers` | speedup | `0` | overrides | with parallel, how many worker threads recalculate chunks while the world loads. 0 picks half the cores (never fewer than workers). |
| `texCompressDiskCache` | speedup | `false` | its unit | compressed textures (texCompress's own, and the graphics driver's) are kept on disk and reused at later launches instead of being compressed again. The files are in Zomboid/pzbutter/cache/texc-*; delete them to clear the cache. |
| `texCompressDiskCacheMb` | speedup | `2048` | fixed | with texCompressDiskCache, the most disk space the cached textures may take, in MB (64 to 65536). The ones unused longest are deleted first. |
| `texCompressSkipDecode` | speedup | `false` | its unit | with texCompressDiskCache and the game's own texture compression, the second and later boots do not decode a texture-pack page whose compressed blocks are on disk: the page's bytes are hashed, its blocks are found, and the game gets a placeholder image that only the cached upload reads. A page whose blocks are missing, or any change to the page, is decoded as before. Off by default until measured. |
| `mipsOnLoader` | speedup | `false` | its unit | a loaded image's smaller copies (mipmaps) are built on the loading thread instead of while the picture is drawn. Same pixels. Textures the game would shrink are left to the game. |
| `meshBufferFree` | speedup | `false` | its unit | frees the memory the model loader used as soon as a model is loaded, instead of waiting for Java to clean it up. Experimental: if another Java mod still reads that memory, the game can crash. |
| `xmlPathCase` | tradeoff | `false` | its unit | native Linux only. When an animation or other XML file names another file in the wrong letter case, PZ Butter looks for the one file that differs only in case. Does nothing under Proton or Windows. |
| `chunkSaveBulkWrite` | speedup | `false` | its unit | each autosave data file (animals, visited map, game time and the like) is written with one call instead of one byte at a time. The file is the same. |
| `tileDefPreload` | speedup | `false` | its unit | while the main menu is up, the game's and the mods' tile definitions are parsed on a background thread; the world load then skips that step (about 0.6 s). Used once per boot, only when the mod list and language are unchanged. Not in debug mode or multiplayer. |
| `luaLoadStream` | tradeoff | `false` | its unit | a streamed chunk's join (its squares, mod events and loot pass) is cut into square-sized steps that run over the next frames within a time budget; the chunk is not drawn until its last step. Single player; stands down when chunkHandoffSlackWork is on. |
| `luaLoadBudgetUs` | speedup | `0` | fixed | with luaLoadStream, the least microseconds of join work per frame (0 = 1500); more when chunks queue up. |
| `luaLoadEdgeFirst` | tradeoff | `false` | its unit | with luaLoadStream, the waiting chunk to resume next is the one ahead of the player, in the direction of travel, nearest the screen edge (a distance of 24 tiles), those behind last; standing still keeps the arrival order. Off by default. |
| `windGate` | speedup | `false` | its unit | while the wind is calm, plants and bushes whose sway is at rest are drawn into the chunk textures instead of every frame; the first sway puts them back per frame. Trees are not affected (see treesInChunkTexture). |
| `modInfoPrefetch` | speedup | `false` | its unit | at boot, every mod folder's mod.info and folder paths are read on background threads before the game asks for them one by one; the first few are checked against the game's own result. |
| `roomSquareIndex` | speedup | `false` | its unit | a room answers "is this square already mine" from a hash instead of a scan of all its squares, so loading chunks of large buildings stays linear; checked against the scan. |
| `logoSkip` | tradeoff | `true` | line | the studio logo and attribution screens at game start are skipped. |
| `textureCap` | speedup | `0` | fixed | textures the game limits by its texture size option (items, clothing, vehicles) are scaled down to at most this many pixels on a side, also below the option's lowest value of 256 (0 = off; try 128). Tile packs are not affected. Less video memory and load time for less texture detail. |
| `texCompressGpu` | speedup | `false` | its unit | with texCompress, BC3 blocks are made by a compute shader on the graphics card at upload (OpenGL 4.3) instead of on the file pool threads, and uploaded straight from the buffer it writes to: no read-back, and the pool threads only decode. Levels under 8x8 and drivers without compute use the stock upload. Off by default. |
| `texCompressLarge` | tradeoff | `false` | overrides | with texCompress, textures of at least 512x512 are also compressed when the game would upload them uncompressed (fonts, cursors, UI, icons, masks, noise and lookup tables are left alone). Saves video memory; compression is lossy. |
| `texCompressBc7` | tradeoff | `false` | overrides | with texCompress, blocks are BC7 instead of BC3: the same memory, finer colour, slower to encode. Needs a graphics card with BPTC. Its blocks are not kept in texCompressDiskCache, and texCompressGpu stays off with it. |

### Lua and mod handlers (switch: `luaFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `luaEngine` | tradeoff | `true` | line | unit switch for Lua engine. false: every part of this unit acts as in the unmodded game. |
| `luaBudget` | tradeoff | `true` | line | the merged LuaBudget mod. Its rules stay in Zomboid/LuaBudget.properties; no rules, no effect. |
| `luaSkipEmpty` | speedup | `true` | its unit | Lua functions with an empty body (function() end) are not called. |
| `luaBudgetAuto` | tradeoff | `false` | its unit | each mod handler luaAdvise names becomes a rule in LuaBudget.properties (N from its cost), kept current; edited or deleted rules are left alone. |
| `luaInternConstants` | speedup | `true` | its unit | string constants of loaded Lua are interned, so table lookups match by identity first. |
| `luaWorkerGate` | speedup | `false` | its unit | Lua reached from PZ Butter's frame workers waits its turn and runs as the game thread. Needed by the zombie and entity updates on workers (a later version); until then it changes nothing. |
| `luaFileWriteThrottle` | tradeoff | `false` | its unit | changes when mod files reach the disk. A heartbeat, pulse, ping or temp-log file opened again within 2 s, or any file rewritten within 0.5 s, is kept in memory and written once the time is up. The last content always reaches the disk, and a mod that reads the file back gets it first. |
| `errorBoxOff` | tradeoff | `false` | line | the red on-screen ERROR counter box is not drawn; errors still go to the log. |
| `luaErrorThrottle` | tradeoff | `false` | its unit | changes the log. An error from the same Lua instruction is formatted and printed the first 3 times, then counted with one line every 100; the in-game error counter, popup and error list still get every one. Off in debug mode. |
| `luaJit` | tradeoff | `false` | line | Lua functions the interpreter has entered 1,000 times are compiled to Java bytecode on a background thread; results, errors, error lines and coroutines stay the game's. Debug mode and luaLoadPrefilter tracing take the interpreter. Off while devLuaOpCensus counts. Off by default. |
| `luaStringPool` | speedup | `true` | its unit | Lua pattern matching (string.find/match/gmatch/gsub) clones its string pointers as plain objects instead of passing them through the engine's synchronized pool, until the game reaches play; loading only. |
| `logDedupe` | tradeoff | `false` | its unit | changes the log. A line printed again within 3 s is dropped and counted; one summary line per repeated line every 3 s. |
| `luaFastGlobals` | speedup | `false` | its unit | getGameTime(), getPlayer(), getCore() and the other singleton getters (and GameTime.getInstance()) called from Lua skip the reflective invoker. Same objects as stock. |
| `luaListenerGate` | speedup | `false` | its unit | a Lua event with no listener returns before its arguments are packed, and during parallel entity updates before it is recorded. Needs a restart. |
| `kahluaPoolDoublePut` | tradeoff | always on | fixed | a failed Lua-to-Java call no longer returns its arguments to the game's method-argument pool twice, which made two nested calls share one object and fail far from the real error. |
| `luaBreakpointSkip` | speedup | `false` | its unit | the Lua debug-breakpoint checks answer at once while no breakpoint is set anywhere; the debugger keeps working once one is. |
| `fastDebugLua` | tradeoff | `false` | line | with -debug only. The Lua interpreter stops running the debugger's per-instruction work (line and local-variable tracking) until a breakpoint is set; mod Lua is much faster in debug. The cost: pause and step buttons do nothing until a breakpoint exists. Without -debug nothing changes. |
| `kahluaTableAlloc` | speedup | `false` | its unit | Lua table constructors build tables whose backing store is pre-sized, so the usual first growth step is gone; iteration order is unchanged. |
| `luaRequireIndex` | speedup | `true` | its unit | the Lua require list answers contains from a name hash rebuilt when a change of the list shows up in its size. |
| `luaCallInvoker` | speedup | `false` | its unit | Java methods Lua has called 64 times run through a MethodHandle instead of reflection; the arguments, return values and the logged-throw behaviour stay the same. |
| `luaJavaFast` | speedup | `false` | its unit | a Lua call of a Java method that has run 64 times skips the pooled argument and return objects (plain methods only: fixed arity, as many Lua arguments as parameters); arguments are checked and converted as stock does, and anything stock would report runs stock. |
| `luaJavaFastNumbers` | speedup | `false` | its unit | with luaJavaFast, a Lua number given to a numeric Java parameter is converted inline when the game's converter manager is seen to give the same answer on a probe set of values (rounding, truncation, NaN, infinities, out-of-range), instead of through the manager's lookups. Off by default. |
| `luaListWalk` | speedup | `false` | its unit | media/lua folder lists are built with one walk instead of one OS canonical-path query per folder entry; junction-tainted trees keep the game's code. Same list and order. |
| `luaTickHz` | tradeoff | `0` | line | handlers of OnTick, OnPlayerUpdate and OnTickEvenPaused run at this rate when the frame rate is higher (0 = stock; 60 = about 60 Hz). |
| `luaTickMaxStaleMs` | tradeoff | `250` | fixed | no spaced handler waits longer than this many milliseconds, whatever the frame rate. |
| `luaTickModsCapped` | tradeoff | `` | fixed | comma list of mod folders whose handlers are always spaced by luaTickHz, even when cheap or when luaTickScan would keep them. |
| `luaTickModsEveryFrame` | tradeoff | `` | fixed | comma list of mod folders whose handlers always run every frame. |
| `luaStringFast` | speedup | `false` | its unit | Lua string.find, match, gmatch and gsub take their position objects from the heap instead of a shared locked pool. |
| `luaPatternFast` | speedup | `false` | its unit | Lua string.find, match, gmatch and gsub with a pattern run on plain integer positions instead of one object per matching step (back-reference patterns stay stock). |
| `luaPatternNoPool` | speedup | `false` | its unit | with luaPatternFast, a call does not take the shared locked matcher pool at all. |
| `luaPatternSingle` | speedup | `false` | its unit | with luaPatternFast, a pattern that is one class item (for example %s+ or [%w_]) remembers its answer for each character below 256. |
| `luaEventDispatchFast` | speedup | `false` | its unit | the loop that calls an event's Lua handlers builds its profiler label only while the profiler runs and finds a handler's own list slot before searching the list. |
| `luaJavaConvertCache` | speedup | `false` | its unit | a Java result handed to Lua finds its converter from a per-class cache instead of a map lookup on every call; adding a converter drops the cache. |
| `luaTickStagger` | speedup | `false` | its unit | handlers that luaTickHz spaces out are placed on the least loaded frame near their ideal one, so the work spreads over the frames instead of landing together; every 240 frames the handlers are placed again, heaviest first. |
| `luaTickCostAware` | speedup | `false` | its unit | with luaTickStagger, a handler weighs what it measured (not 1) when frames are balanced, and the re-placing goes heaviest first. |
| `luaTickScan` | speedup | `false` | its unit | with luaTickHz, a handler whose code reads input, camera or screen positions, draws or moves things, or takes a modulo of its tick count keeps running every frame instead of being spaced out. |
| `luaTickInputWake` | speedup | `false` | its unit | with luaTickScan, a handler kept every frame only for its key or mouse button queries is spaced like the others, but runs on every frame with a key or button down or just released, wheel movement, or a controller assigned. |
| `luaZombieLod` | tradeoff | `false` | line | handlers of OnZombieUpdate run every update only for zombies near a player; zombies on screen get them about 10 times a second and the rest about 4 times, stretched when they cost more than 2 ms a frame. |
| `luaZombieCostShare` | speedup | `false` | its unit | with luaZombieLod, each throttled handler gets its own stretch, growing with the square root of its cost, in place of one stretch for all; the shortest intervals on average that fit 2 ms a frame. |
| `luaZombieExempt` | speedup | `` | fixed | with luaZombieLod, comma list of parts of Lua file paths whose OnZombieUpdate handlers always run every update. |
| `luaZombieWriters` | speedup | `learn` | fixed | with luaZombieLod, learn (a handler seen changing a zombie keeps full rate for a while) or off. |
| `luaZombieReadSkip` | speedup | `false` | its unit | with luaZombieLod, an OnZombieUpdate handler that only reads its own zombie (position, health, target, state, square, mod data) is not called again until one of those changed, once it was seen to read only those in 32 runs and its last run changed nothing. Every 64th skipped call runs anyway; if that run had an effect the handler is never skipped again. A handler that calls anything else is always run. Off by default. |
| `luaJavaFastStubs` | speedup | `false` | its unit | with luaJavaFastNumbers, a hidden class per exposed Java method reads the Lua arguments straight off the stack, unboxes numbers into primitive parameters and calls the method directly so the JIT can inline it. Only public methods of public classes; anything stock would convert or reject runs stock. Off by default. |
| `luaIndexCache` | speedup | `false` | its unit | a method call on an instance that is not in the instance's own table walks the __index chain through the class tables; the answer is kept on the instance's metatable and reused until a table in the chain changes. A write to a class table flushes only the entries of that key (1,024 buckets), setmetatable in a constructor flushes nothing, and a function __index, debug mode or any foreign object keeps the stock walk. Needs the table rewrite. Off by default. |
| `luaTickSlack` | tradeoff | `false` | its unit | with luaTickHz and a frame cap (needs slackWork), the due handlers of an event are admitted cheapest first while their measured costs fit the time left before the cap; the rest wait a frame (never past luaTickMaxStaleMs or the stale frame bound). Light frames run every due handler, heavy frames only those that fit. Off by default. |

### Windows and menus (switch: `uiFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `ui` | tradeoff | `true` | line | unit switch for UI, map included. false: every part of this unit acts as in the unmodded game. |
| `uiRetained` | tradeoff | `false` | its unit | a window that read nothing new since its last frame is drawn from its recorded draw list. |
| `uiWriteCounter` | speedup | `false` | its unit | Lua tables count their value-changing writes (a field added to KahluaTableImpl, needs a restart); with uiRetained, a retained window's replay check skips re-reading the tables whose count has not changed. Off by default. |
| `uiRetainHandles` | speedup | `false` | its unit | with uiRetained, a retained window's recorded Java getters are called again through a MethodHandle built once per method instead of Method.invoke (same answers, same failure handling). Off by default. |
| `uiQuietEpoch` | speedup | `false` | its unit | with uiWriteCounter and uiRetained, every value-changing write to a table a retained window read moves one global counter, and a window whose reads were all verified at the current count is not verified again until it moves. Off by default. |
| `uiOpaqueBackoff` | speedup | `false` | its unit | with uiRetained, a window whose render has side effects (it writes tables, reads the clock or draws from Java) is not recorded again for 1, 2, 4 ... 60 frames after each such render, instead of every frame. Off by default. |
| `uiRetainedChildren` | speedup | `false` | its unit | panels inside a redrawn window are reused when nothing they read changed (works with uiRetained or uiRetainCheck). |
| `uiRetainedChildCheapUs` | speedup | `2` | fixed | with uiRetainedChildren, a nested element whose drawing averages under this many microseconds is drawn every time instead of recorded and checked (0 = record every one; up to 1000). |
| `uiRetainedChildLearned` | speedup | `false` | its unit | with uiRetainedChildren, once checking a nested element's record has been timed, the element is recorded only if drawing it takes longer than checking it, in place of the fixed uiRetainedChildCheapUs limit. |
| `uiVerify` | speedup | `true` | its unit | uiRetained checks everything a window read before reusing it; uiRetained needs it. |
| `uiRetainedMods` | speedup | `true` | its unit | windows from mods are reused too (false: only the game's own windows). With modProfile=custom. |
| `uiRetainExclude` | speedup | `ObjectTooltip,ISToolTip,ISToolTipInv` | fixed | windows that are always drawn live (Java class name or Lua Type), comma separated. |
| `queryCache` | speedup | `true` | its unit | the texture-compression capability question is answered once instead of one blocking render-thread trip per ask (the options screen asks several times per open), and an unchanged display-mode request is skipped the same way. |
| `uiTickStagger` | speedup | `true` | its unit | each window runs its 10-per-second Lua update in its own slot instead of all in one frame. |
| `uiLuaFast` | speedup | `true` | its unit | the inventory item list skips its second drawing pass when nothing is dragged. |
| `textWidthCache` | speedup | `true` | its unit | measured text widths are kept (context menus re-measure every option on every opening). |
| `mapStreetMemo` | speedup | `true` | its unit | street lengths and names kept per view and language; one index map per label sort. |
| `mapStreetCache` | speedup | `true` | its unit | the street-label layout is reused while the map view is unchanged. |
| `mapVisitedFast` | speedup | `true` | its unit | the explored-area texture is built a row at a time. |
| `chatIconsRace` | speedup | always on | fixed | chatIconsRace (multiplayer): collecting the allowed chat icons reads an ordered snapshot of the game's shared texture table under a lock it shares with the table's writers, instead of scanning the live table. |
| `translatorPlainText` | speedup | `false` | its unit | translations with no percent sign and no arguments are returned as is; the formatter (and its allocation) only runs for texts that use it. |
| `uiElementUpdateSkip` | speedup | `false` | its unit | an invisible UI element with no children runs no update tick of its own or of Lua (its children still update). |
| `invTooltipCache` | speedup | `false` | its unit | the inventory tooltip's measure pass is answered from a 250 ms cache; the draw pass stays live. Off until the tooltip re-layout is needed. |
| `uiDepsKeyIndex` | speedup | `false` | its unit | with uiRetained, a window's read record keeps each table key once and finds repeats through a per-table index (from 4 keys); the same picture decisions, a shorter list to re-read. |
| `uiAnimate` | speedup | `false` | its unit | with uiRetained, a window whose last redraw differed from the one before (under 100 ms ago) is redrawn every frame without checking its record, until one redraw comes out the same. |
| `uiSlack` | tradeoff | `false` | overrides | with a frame cap (slackWork), hover- and motion-driven window redraws are done only while their cost fits the time left before the cap; a held back window redraws once 1/60 s has passed. |
| `uiSlackBudget` | tradeoff | `room` | fixed | room \| ema. With uiSlack: room (default) gives hover redraws the plain time left before the frame cap; ema gives them the cap budget less the smoothed game step and UI overhead (uncapped: a fifth of the smoothed game step less the overhead), and none until a step was timed. |
| `uiMoveReplay` | speedup | `false` | its unit | with uiRetained, a dragged window (and, with uiRetainedChildren, each panel inside it) that learned its picture is the same wherever it sits is drawn from its record shifted by the move instead of redrawn. |

### Rendering (switch: `renderFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `lighting` | tradeoff | `true` | line | unit switch for Lighting. false: every part of this unit acts as in the unmodded game. |
| `bakes` | tradeoff | `true` | line | unit switch for Chunk textures & bakes. false: every part of this unit acts as in the unmodded game. |
| `cutaway` | tradeoff | `true` | line | unit switch for Cutaway, roofs & trees. false: every part of this unit acts as in the unmodded game. |
| `weather` | tradeoff | `true` | line | unit switch for Weather effects. false: every part of this unit acts as in the unmodded game. |
| `gpu` | tradeoff | `true` | line | unit switch for GPU submission. false: every part of this unit acts as in the unmodded game. |
| `visibility` | tradeoff | `true` | line | unit switch for Visibility & occlusion. false: every part of this unit acts as in the unmodded game. |
| `occlusionSkipLightingOnly` | speedup | `false` | its unit | the wall occlusion grid is rebuilt only when something other than light changed, so light updates cost less. |
| `lightInfoOncePerFrame` | speedup | `false` | its unit | a clean square's light is read once per lighting update instead of on every query, so the light lookups cost less. |
| `lightSwitchCheckMs` | tradeoff | `0` | line | a light switch reuses its power answer for this many milliseconds of real time (0 = stock; 250 = a quarter second at any frame rate), so a power change shows that late. |
| `lightingFps` | tradeoff | `0` | line | the lighting thread's rate, 1 to 120 (0 = leave the game's value); it changes lighting smoothness, not main-frame time. |
| `gridStackInterval` | tradeoff | `0` | line | the buildings-in-front scans run every this many frames while you stay put and are not aiming or climbing (0 = stock; 8), so a hide may show a few frames late. |
| `roofHideDebounceFrames` | tradeoff | `0` | line | a carport roof's hide or show must hold this many frames before it changes (0 = stock; 8), so it doesn't flicker. |
| `roofHideSpatial` | speedup | `false` | its unit | with roofHideDebounceFrames, a carport roof changes as soon as you have moved 0.6 tiles past the point where it last agreed, so only jitter at a doorway waits for the frames. |
| `cutawayInvalidateChanged` | speedup | `false` | its unit | only chunks where a wall's cutaway actually changed are redrawn, so fewer chunks are rebuilt. |
| `cutawayVisitPrefilter` | speedup | `false` | its unit | walls that cannot cut away are skipped before their squares are checked, so the cutaway pass costs less. |
| `cutawayRadius` | tradeoff | `0` | line | cutaway wall checks only reach chunks this close to you (0 = stock; 6); only far zoomed-out views change. |
| `cutawayFast` | speedup | `true` | its unit | clean chunks reuse their stored cutaway occluder masks instead of testing every square again. |
| `rainSplashesFast` | tradeoff | `false` | its unit | rain splashes start by skipping idle squares with a local random generator; the same odds, with less work per frame. |
| `rainTiles` | speedup | `false` | its unit | rain and snow particles are packed once per frame; the copies for the other screen cells are made on the render thread. |
| `weatherMaskIdleSkip` | speedup | `false` | its unit | with no clouds, fog or precipitation active (and none fading out), the weather mask is not drawn. |
| `weatherFxAuto` | tradeoff | `false` | line | while frames are limited by the graphics card, rain, snow and fog effects are drawn at half the screen size and stretched back (softer edges); full size again after 3 calm seconds. Off by default: it changes the picture. |
| `puddleEarlyZ` | speedup | `false` | its unit | puddles take their depth from the vertex, so hidden wet ground is rejected before the costly shader; the look is the same. |
| `fogEarlyZ` | speedup | `false` | its unit | fog takes its depth from the vertex, so hidden fog is rejected before the costly shader; the look is the same. |
| `treesInChunkTexture` | tradeoff | `false` | line | trees that are not fading or cut away are drawn into the chunk textures instead of every frame (the game's own tree bake, switched on). |
| `driveTreeCutaway` | tradeoff | `true` | line | true is the game's rule (while driving every tree near the car turns see-through); false uses Build 42.20's rule while driving. |
| `treeBakeMaxChunksPerSec` | speedup | `0` | fixed | with treesInChunkTexture, while more new chunk textures than this arrive a second their trees stay per frame (0 = off). |
| `edgeTestFast` | speedup | `false` | its unit | the wall, window and door "is the way blocked" test is written out directly; the same answers with less work per zombie. |
| `translucentTilesInChunkTexture` | tradeoff | `false` | line | fences, railings, signs and wall decorations are drawn into the chunk textures instead of every frame. |
| `glassTilesPerFrame` | tradeoff | `true` | overrides | with translucentTilesInChunkTexture, glass tiles stay per frame so characters behind them stay visible. |
| `translucentCharacterGate` | tradeoff | `false` | overrides | needs translucentTilesInChunkTexture. A see-through tile stays drawn each frame, as in the stock game, while a player or zombie stands behind it (on its square or up to two squares away from the camera), so what it hides stays right; every other see-through tile is drawn into the chunk picture. A walking zombie makes the pictures around it redraw, so this costs speed where many zombies stand near glass or curtains. |
| `translucentLightsPerFrame` | speedup | `true` | its unit | with translucentTilesInChunkTexture, lit fixtures stay per frame (drawn in, they showed through floors). |
| `bloodFadeFix` | tradeoff | always on | fixed | blood pushed out of a chunk's 1,000 splats disappears at the next redraw instead of fading over hundreds of redraws. |
| `bakeMipLevels` | tradeoff | `0` | line | chunk textures keep only this many detail levels after a redraw (0 = all of them, the game's way; 3 keeps the full one and two smaller, enough for the widest zoom). |
| `bakeScheduler` | tradeoff | `false` | line | chunk texture redraws are spread over frames under the budgets below; a waiting texture keeps its last picture. New chunks and object changes never wait. |
| `bakeFrameBudget` | tradeoff | `8` | fixed | with bakeScheduler, the most redraws that may wait their turn in one frame (overdue ones always go). |
| `bakeBudgetAdaptive` | tradeoff | `false` | its unit | with bakeScheduler, the budget halves after a frame over 90 % of the frame cap's time and grows by one after four frames in a row under 60 %. The frame's time is the longer of the game thread's and the render thread's. |
| `bakeArrivalQuota` | tradeoff | `0` | fixed | with bakeScheduler, how many never-drawn map levels are drawn for the first time per frame, lowest floor first (0 = no limit; 1 to 256). A waiting level is not shown yet, so new areas can appear a few frames late. All levels of a floor you move to are drawn at once. |
| `bakeDeadlinePct` | tradeoff | `0` | fixed | with bakeScheduler and a frame cap, when the frame's work before the redraws already took more than this percent of the frame's time, only redraws that cannot wait are done (0 = off; 1 to 100). |
| `bakeBudgetPriced` | tradeoff | `false` | its unit | with bakeScheduler, once the graphics card's speed is measured, the redraws that can wait share a time budget (2 ms of graphics-card time a frame) priced by each map level's size, instead of a fixed number of redraws. |
| `bakeBudgetFence` | tradeoff | `false` | its unit | with bakeBudgetAdaptive, the budget follows whether the graphics card finished the last frame's bakes before the next frame was shown, instead of frame times, so a slow game step does not lower it. |
| `occlusionGrantedOnly` | tradeoff | `false` | its unit | with bakeScheduler, the hidden-behind-buildings check ignores textures that wait this frame. |
| `idleBakeBoost` | tradeoff | `false` | its unit | while the player stands still and bakes wait, the frame's bake budget grows by a few pairs until the waits stop, the player acts, or 45 s pass (then a 30 s rest). |
| `rebakeBudget` | speedup | `4` | fixed | with bakeScheduler, cutaway, tree and redraw redraws a frame (0 = only bakeFrameBudget limits them). |
| `rebakeMaxFrames` | tradeoff | `3` | fixed | with bakeScheduler, the longest a cutaway, tree or redraw redraw waits, in frames. |
| `lightingRebakeBudget` | speedup | `8` | fixed | with bakeScheduler, light-only redraws a frame (0 = only bakeFrameBudget limits them). |
| `lightingRebakeMaxFrames` | tradeoff | `30` | fixed | with bakeScheduler, the longest a light-only or blood redraw waits, in frames. |
| `lightingRebakeMs` | speedup | `250` | fixed | with bakeScheduler, the shortest time between two light-only redraws of one texture (0 = no limit). |
| `lightingStrongDelta` | speedup | `6` | fixed | with bakeScheduler, a texture where a square's light moved this much (0-255) since it was drawn goes first, like a torch beam (0 = every light change). |
| `lightingStrongBudget` | speedup | `8` | fixed | with bakeScheduler, strong-light redraws a frame (0 = only bakeFrameBudget limits them). |
| `lightingStrongFrameMs` | speedup | `9` | fixed | with bakeScheduler, a frame step longer than this halves the next frame's strong-light redraws. |
| `lightingGlobalDeltaPct` | speedup | `2` | fixed | with bakeScheduler, a light change across most of the screen above this % (a flash, a fast dusk) is spread like a slow one (0 = off). |
| `bloodRebakeCoalesceMs` | tradeoff | `250` | fixed | with bakeScheduler, a texture whose only change is new blood waits this long so several splats share one redraw (0 = at once). |
| `persistentVbo` | tradeoff | `false` | line | the sprite and puddle ring buffers keep persistently mapped storage (OpenGL 4.4) instead of new storage and a map per 64 KB batch. |
| `persistentVboSlots` | speedup | `4` | fixed | with persistentVbo, storages per buffer, used in turn (1 to 8; fewer when the rings would pass 64 MB). |
| `persistentVboFrameSync` | speedup | `true` | its unit | acts only with persistentVbo. One fence per frame decides when a storage can be written again (false: one fence per batch). |
| `vboBatchKb` | speedup | `0` | fixed | batch size in KB of the drawer for lines, shapes, the map, fog and rain (0 = the game's 4; 8 to 1792). |
| `vboSizeClasses` | speedup | `off` | fixed | that drawer's uploads go into storage of a few fixed sizes, orphan or subdata, instead of new storage of the exact size each time (off = the game's way). |
| `vboSizeClassMinKb` | speedup | `64` | fixed | with vboSizeClasses, the smallest storage size in KB (4 to 4096, rounded down to a power of two). |
| `smartTextureRelease` | speedup | `false` | its unit | a character's or item's old combined texture goes back to the pool when it is rebuilt, instead of staying in video memory until the model is removed. |
| `bakeNoSync` | speedup | `false` | its unit | texture and framebuffer names come from a pool; framebuffer checks, uniform locations and the current shader are answered without asking the driver. |
| `bakeNoSyncState` | speedup | `false` | its unit | needs bakeNoSync; the viewport and the framebuffer bindings are answered from a record of what the game last set, instead of asking the driver. |
| `spriteDrawReuse` | speedup | `false` | its unit | the render state keeps the sprite draw objects it releases, so the next sprites reuse them instead of allocating. The reused objects carry their fields from the last use; test it in game before enabling. |
| `fboChunkMisc` | speedup | `false` | its unit | contains checks on the square's object lists scan without a callback per element. |
| `lightVisionOnce` | speedup | `false` | its unit | the lighting pass asks every square's line-of-sight answer once per chunk update instead of asking the same squares and directions again through each diagonal check. |
| `bakeBudgetGpu` | tradeoff | `false` | its unit | with bakeBudgetAdaptive, the bake budget also counts the GPU's time for the frame (GPU timestamps read three frames later, never waited for). |
| `vboQuadFast` | speedup | `false` | its unit | the game's four-corner shapes (rain, effects) are written to the vertex buffer in one go, with the same bytes. Needs a restart. |
| `qualityGovernor` | tradeoff | `true` | its unit | lowers blood decals, puddles, skybox and reflections in steps while the frame rate is under qualityTargetFps, and restores your settings afterwards (see qualityMayLower). |
| `qualityMayLower` | tradeoff | `true` | line | the quality governor may lower blood decals, puddles, skybox and reflections while the frame rate is under target; off keeps every step at your settings (the other governors are unaffected). |
| `qualityTargetFps` | tradeoff | `60` | overrides | the frame rate the quality governor aims for, 30-144; the display's refresh rate and the game's cap lower it. |
| `qualityScaleBlood` | speedup | `true` | overrides | the governor also reduces blood decals with the frame rate; off leaves them at your setting. |
| `nullModelGuard` | tradeoff | always on | fixed | a model slot whose model is not loaded yet (a freshly spawned NPC) is skipped for one pass instead of stopping the render loop and killing the character's 3D view for the session. |
| `puddleDepthFast` | speedup | `true` | its unit | puddle vertices get their depth from plain arithmetic instead of up to eight thread-local lookups per square; the same values. Needs a restart. |
| `shadowPrep` | speedup | `false` | its unit | with animBonesParallel, a frame worker computes a zombie\'s shadow size right after its bones, with the game\'s own calculation; the game thread uses it in the same frame while the zombie faces the same way (needs the signed preload start). |
| `lightingReadParallel` | speedup | `false` | its unit | the per-square light refresh of changed chunks runs on the frame workers, one chunk per task (needs frameThreads 2 or more and the signed preload start). |
| `skinnedUniformSkip` | speedup | `false` | its unit | the skinned-model shader setters skip an upload whose value has not changed since the last one on that shader. |
| `uniformCache` | speedup | `false` | its unit | a 1f or 1i uniform that already holds the same value on the program skips its upload; binding a program clears the memory. |
| `texParamCache` | speedup | `false` | its unit | texture filters and wrap modes are re-sent only when they change for that texture. |
| `chunkZExtentsFast` | speedup | `true` | its unit | the chunk-map z-extents loop only visits the cells whose chunk lookup can answer, instead of all cells of the swap array, with the same result. |
| `renderLastFast` | speedup | `false` | its unit | the per-character inventory walk after drawing is skipped when no item could draw anything (vanilla items only, no other Java mod active). |
| `shaderWarmup` | speedup | `false` | its unit | the model shaders every model script names are built on the render thread while the world loads instead of when the first model of each kind is drawn. |
| `mipmapArrays` | tradeoff | `false` | line | texture mip levels and the alpha premultiply are computed on plain arrays instead of byte by byte on the native buffers. |
| `texMipsGpu` | tradeoff | `false` | overrides | with mipsOnLoader, a picture's smaller copies are built on the graphics card instead of the loading thread (OpenGL 4.3). Edges of see-through art stay crisper at a distance; this changes how distant art looks. Textures taken by texCompress keep the loading-thread build. |
| `lightingBudget` | tradeoff | `0` | line | a lighting change refreshes the square light info of at most this many chunks a frame (oldest change first) and the rest follow on the next frames instead of all in one frame; 0 = stock, all at once. 8 is the value to try. |
| `lightingFlush` | tradeoff | `false` | overrides | with lightingBudget, the chunks still waiting are refreshed just before the next lighting pass, so a fast drive does not leave dark patches; costs the spike back on those frames. |
| `lightInfoChunkGate` | speedup | `false` | its unit | the per-frame square light refresh skips squares of a chunk level the lighting engine did not change, unless the square has no light info yet; the change list is read once per lighting update. |
| `lightingNewChunkBudget` | tradeoff | `0` | line | a lighting pass lights at most this many never-lit chunks (nearest the centre first); the others keep waiting for the next pass. A big backlog (a load or a teleport) turns it off until all are lit. 0 = stock, all at once. |
| `renderChunkTopUp` | speedup | `0` | fixed | keeps this many free render chunks of each of the two sizes the current zoom uses, made a few a frame ahead of need, so a burst of newly visible chunks (a fast drive into new ground) does not pay the texture creation in the frame. 0 = stock; 32 is the value to try. |
| `translucentOrderCache` | speedup | `false` | its unit | the translucent pass of a chunk level builds its square order from a 64-bit mask of the three input lists instead of merging and sorting them; anything but plain squares of that chunk level runs the game\'s merge and sort. |
| `treeRebakeLazy` | tradeoff | `false` | overrides | with treesInChunkTexture, a tree that turns see-through or fades only dirties its chunk texture when it leaves the bake; fade starts and ends that do not change whether the bake holds it are skipped, and a tree returning to the bake is drawn per frame until the next check, then the chunk is redrawn once. |
| `treeCutawayReach` | tradeoff | `false` | overrides | with treeRebakeLazy and treesInChunkTexture, a tree the cutaway would make see-through stays in the chunk texture until its sprite box comes within 256 pixels of the cutaway mask's marked area; far trees are drawn as opaque ones. Off while wind sprite effects are on. |
| `treeBakeDirect` | speedup | `false` | its unit | with treesInChunkTexture, a tree baked into a chunk texture is drawn through the plain sprite path instead of the game's tree batch, which drops JUMBO trees beside town buildings. |
| `stencilMaskProgram` | speedup | `false` | its unit | the cutaway stencil mask quad is always drawn with the default shader program: a queued draw binds it (and resets the game's bound-program record) just before the mask is drawn, whatever raw GL pass ran earlier in the frame. |
| `weatherNoGlGet` | speedup | `false` | its unit | the weather particle draw reads the bound shader program from the game's own record instead of asking the driver every frame (a driver query stalls the render thread on some drivers); an unknown record falls back to the query. |
| `puddleCache` | speedup | `false` | its unit | a chunk level's wet-ground vertices are packed once and kept; each frame the kept block is copied and only the lights, the camera jiggle and the depth are patched, instead of walking and packing every puddle square again. The picture is the same. Needs a restart. |
| `puddleCacheFrames` | speedup | `60` | fixed | with puddleCache, a kept block is built again after at most this many frames (spread over the chunks; 1 builds every frame, which is the stock cost). |
| `puddleVbo` | speedup | `false` | its unit | with puddleCache, each chunk level's puddle squares sit in a GPU buffer of their own that is uploaded only when its lights or depth change; the camera's sub-pixel jiggle is a shift of the puddle projection instead of a change to every vertex. The picture is the same. Needs a restart. |
| `fogPass` | speedup | `false` | its unit | the heavy-fog rectangles of a frame are drawn in one batch into a smaller buffer, tested against the scene depth, and laid over the scene once, instead of one screen-wide draw per rectangle. Its own shaders; any shader, buffer or blit failure puts the stock drawing back for the session. Needs a restart. |
| `visPolyAsync` | speedup | `false` | its unit | the vision cone's shadow polygon is computed by the game's own code on one extra thread, started when the tile render begins and joined where the game would compute it; the cone is the same. One player only. If the thread fails, the game computes it itself from then on. Needs a restart. |
| `occlusionCountParallel` | speedup | `false` | its unit | when the occlusion grid was rebuilt, the rendered-squares count of every on-screen chunk level is worked out in one batch on the frame workers (they only read), instead of level by level in the render loop. The counts are the same. Needs frameThreads; a failed batch leaves the stock count. Needs a restart. |
| `charDrawPrep` | speedup | `false` | its unit | when the moving-object pass begins, the draw data of the on-screen 3D-model zombies (their model lights and the render records of every body, hair and clothing part) is built as one batch on the frame workers instead of one zombie at a time on the game thread; the draw takes the finished data. Needs frameThreads; a failure puts the stock build back from the next frame. Needs a restart. |
| `hordeBatch` | speedup | `false` | its unit | zombie model draws are queued during the moving-object pass and drawn at its end grouped by model, each model drawn at least 10 times in the last frame in one instanced draw with the game's own instanced character shaders (the game's debug-only zombieRenderInstanced pipeline). Draws are no longer in stock order. Needs OpenGL 4.3 (not macOS); if the instanced shaders do not compile the queue draws model by model. Needs a restart. |
| `atlasBatch` | speedup | `false` | its unit | far zombies drawn as body-atlas quads that follow each other directly in the draw list share one GL tail (unbind, program 0, re-issue the cached state) instead of paying it after every quad; the quads, their state and their order are unchanged. Needs a restart. |
| `atlasBatchFlush` | speedup | `false` | its unit | with atlasBatch, a far zombie whose next command is a zombie of the same body atlas also leaves its VBORenderer run queued, and one flush draws the whole run of them (one buffer upload instead of one per zombie). Anything that returns early, and the swap, flush what is queued. Off by default. |
| `renderPrewarm` | speedup | `false` | its unit | once per session, on the first frame with a world, the render thread creates what the first horde frame would create lazily: the instanced character shader (with hordeBatch) and the far-zombie atlas shader (with atlasBatch), so the first zombies do not cost a hitch. Needs a restart. |
| `renderPrewarmOutlines` | speedup | `false` | its unit | with renderPrewarm, the character outline pass's three screen-sized framebuffers are also created at that first frame. |
| `skinTransformsPrecompute` | speedup | `false` | its unit | with animBonesParallel, the worker that rebuilt a zombie's bones also multiplies the skin matrices of the models that zombie drew last frame (body, hair, clothes), so the draw finds them ready; a model new this frame is still done on the game thread. Same matrices as stock, computed earlier on another thread. |
| `rainTilesInstanced` | speedup | `false` | its unit | with rainTiles, rain and snow are drawn by one instanced GPU draw per texture over all screen cells (the cell origin from the instance number) from a vertex buffer packed once, instead of copying every particle into every cell and queueing ~90,000 quads. Needs OpenGL 3.3. A GL error in the first draw switches it off and the copies come back. Off by default. |
| `compositeReuse` | speedup | `false` | its unit | when a zombie's clothing texture blend has exactly the same inputs as one drawn earlier, the earlier texture is handed out again instead of drawing a second one (up to 24 are kept). Blends with a random shader value are always drawn. Off by default until the S6 A/B and a look check. |
| `bodyModelCache` | speedup | `false` | its unit | a character's body model (male, female, skeleton) is kept with the descriptor it was worked out from and reused while that descriptor is the same object and nothing that could change the answer has been written (gender, skeleton flag, the body models' load). Animals and debug sessions are never kept. Off by default. |
| `skinPalettePrecompute` | speedup | `false` | its unit | with skinTransformsPrecompute, the worker that computed a model's skin matrices also keeps them as the floats of the matrix palette, stamped with the set's version, and the render preparation copies them in one bulk put instead of 16 single puts per matrix; a set recomputed since gets the stock stores. Same floats. Off by default. |
| `fogDepthInPlace` | speedup | `false` | its unit | with fogPass, the scene depth is read where it is instead of copied first. If the scene's buffers do not allow it, the copy is used and the log says why. Needs a restart. |
| `fogMaskCache` | tradeoff | `false` | its unit | which squares the heavy fog covers (outdoors, not in a room) is kept per chunk level instead of looked up for every square every frame. After a wall or roof change the fog can lag by fogMaskFrames frames. Needs a restart. |
| `fogMaskFrames` | tradeoff | `30` | fixed | with fogMaskCache, a kept answer is looked up again after this many frames (1 to 600). |
| `qualityVerifySteps` | tradeoff | `false` | overrides | with qualityGovernor, each step down is judged on the frames that follow it; one that does not cut the slow frames (p95 by 5 % or p99 by 10 %) is undone and no further step is tried for 30 s, then 120 s. A weak first step can then keep the stronger later ones from being reached. |

### Zombies, characters and animals (switch: `entitiesFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `characters` | tradeoff | `true` | line | unit switch for Characters on screen. false: every part of this unit acts as in the unmodded game. |
| `entity` | tradeoff | `true` | line | unit switch for Entity update. false: every part of this unit acts as in the unmodded game. |
| `zombieStride` | tradeoff | `false` | overrides | with luaBudget on and the Tripping Zombies fix mod loaded, that mod's per-zombie handler runs once in 6 of a zombie's own updates; a zombie with a fall, knockdown or unstick pending runs every update. |
| `animalLosFast` | speedup | `false` | its unit | an animal's sight pass counts the zombies that cannot affect it (it does not flee zombies, or they are more than 10 squares away) and applies them in one step, in order, instead of one call each. |
| `zeroFacingFix` | speedup | always on | fixed | a character asked to face a zero-length direction keeps its facing instead of the game stopping with "Forward Direction cannot be zero length vector". |
| `zombieSight` | tradeoff | always on | fixed | a zombie that stands in the open on a tile the game marks unseen, beside a tile you see, is still shown. |
| `numberZombiesBlended` | tradeoff | `0` | line | how many of the most relevant zombies get blended animations (0 = the game's 20; 1 to 64). Fewer looks stiffer and costs less. |
| `zombieLodFixed3d` | tradeoff | `0` | line | changes the simulation. At most this many zombies are drawn as 3D models, the rest as flat sprites that update less often, as the game does past 510 (0 = the game's 510; 50 to 510). |
| `zombieModelAddBudgetUs` | tradeoff | `0` | line | changes the simulation for a few frames. Microseconds a frame for zombies getting their 3D model; past it they stay sprites a frame longer (0 = no limit, as the game). |
| `zombieSimLodTiles` | tradeoff | `0` | line | changes the simulation. Zombies and animals farther than this many tiles from every player update less often, one step more than the game's 30/60/80 (0 = off). |
| `zombieSimLodSteps` | tradeoff | `1` | fixed | with zombieSimLodTiles, how many extra steps, each at twice the previous distance (1 to 3). |
| `playerLosFast` | speedup | `true` | its unit | the player's sight pass checks "seen this one before" with a set instead of searching a list; the same answers. |
| `zombieCullSortFast` | speedup | `true` | its unit | the sort that picks which zombies get 3D models works each zombie's score out once and orders only the 510 that can get one; the same 510 in the same order. |
| `stateMachineNoIter` | speedup | `false` | its unit | the lowest update level a zombie\'s states allow is found by walking them by index, without an iterator object for every zombie every frame. Needs a restart. |
| `statsNoBox` | speedup | `false` | its unit | character stat reads skip a throwaway object per read; the same values. |
| `zombieFovAwareness` | tradeoff | `false` | line | a zombie's sight test rejects targets outside a 90 degree cone around its facing. Changes which zombies notice the player, so it is off by default. |
| `zombieVocalSet` | speedup | `true` | its unit | the vocal manager tracks its emitters in a working set and updates only those, not the whole list. |
| `indexedHotLoops` | speedup | `false` | its unit | the named hot loops (a state machine's update tier, meta-chunk zone lookups, stencil square tests) iterate arrays and lists with an index instead of a stream or iterator. The same answers, no throwaway objects. |
| `animBonesParallel` | speedup | `false` | its unit | the zombies' bone math runs on PZ Butter's frame workers at the end of the post-update loop. Needs luaWorkerGate, frameThreads of 2 or more, and a restart. |
| `zombieAnimDistantSkip` | tradeoff | `false` | line | zombies farther than zombieAnimDistantTiles from every player refill their bone matrices on one of every zombieAnimDistantEvery of their own updates (staggered); movement, events and the animation clock stay stock. A busy zombie (fighting, aimed at, holding or carrying items, its model new) always refills. Changes what you see. Off until the in-game check. |
| `zombieAnimDistantTiles` | speedup | `50` | fixed |  |
| `zombieAnimDistantEvery` | speedup | `4` | fixed |  |
| `zombieBoneSkipOffscreen` | tradeoff | `false` | its unit | with one local player (split screen: off), zombies off screen refill their bone matrices on one of every zombieBoneSkipOffscreenEvery of their own updates; rules as zombieAnimDistantSkip. Off until the in-game check. |
| `zombieBoneSkipOffscreenEvery` | tradeoff | `8` | fixed |  |
| `ecsLookupFast` | speedup | `false` | its unit | each character keeps its state machine component in a field, component lookups for a fixed class find its slot once, and the component class lookup is remembered per class. Needs a restart. |
| `lazyPose` | speedup | `false` | its unit | an animation tick searches no keyframes; a bone\'s keyframe span is found when the bone is first read, by the game\'s own search for that tick\'s time (a zombie without a model reads one or two of its 60 bones). Needs the signed preload start. |
| `zombieDropItemsGuard` | tradeoff | always on | fixed | a zombie's dropHeavyItems no longer sends PlayerDropHeldItems, whose setData throws on a zombie and logs the send. |
| `characterMaskLookup` | speedup | `false` | its unit | CharacterMask.Part count and fromInt answer from a table seeded once, instead of cloning the constants on every call. |
| `bodyLocationOnce` | speedup | `false` | its unit | bodyLocationOnce (Lua): getAllItemsForBodyLocation resolves the body-location string once per call instead of once per clothing item it checks. |
| `findItemOnce` | speedup | `true` | its unit | ScriptManager.FindItem returns after the lookup it makes before its module loop; the loop only repeats that same lookup (its bug), so a missing item no longer costs one lookup per module. |
| `findItemKept` | speedup | `false` | its unit | keeps the item each FindItem name resolves to (an item, or nothing) until the game edits its script tables again (generation counter plus item/module counts). |
| `findItemMiss` | speedup | `false` | its unit | a name that has no item is answered from a small memory cleared whenever the game reloads its scripts. |
| `actionGroupCache` | speedup | `false` | its unit | a zombie's two action groups are looked up once and kept instead of by name every update. |
| `stateParamMemo` | speedup | `false` | its unit | AI state scratch values are read without a new lambda per read, and a zombie keeps its last parameter map (the map lookup uses ecsLookupFast). |
| `ragdollGate` | speedup | `false` | its unit | the three ragdoll questions on a character answer false at once while no animation player holds a ragdoll controller. |
| `boneIndexCache` | speedup | `false` | its unit | a character's animation player remembers eight bone name lookups (the head and feet the shadow code asks for every frame) on the main thread. |
| `zombieSpotFast` | tradeoff | `false` | its unit | a zombie whose spot chance is already zero skips the rest of the modifier chain, the vehicle test and the random roll (one fewer draw from the shared generator). |
| `zombieStatsFold` | speedup | `false` | its unit | the zombies' travel distances are summed once per frame and written to the statistics once, instead of a map lookup and an achievement check per zombie. |
| `ecsValuesCache` | speedup | `false` | its unit | an object's ECS components are visited from a cached array of the map's values (rebuilt after a component is added or removed) instead of a fresh iterator each visit. |
| `actionConditionFast` | speedup | `false` | its unit | an action-condition operand that is a boolean or int animation variable is read through its typed getter instead of being printed to a string and parsed back, compared with a constant without boxing, and each variable reference decides once how it is looked up. |
| `separateEdgeCache` | speedup | `false` | its unit | the 'is the neighbouring square blocked' answers the push-apart pass asks are kept for the frame, so zombies sharing a square ask the grid once. |
| `separateEdgeBits` | speedup | `false` | its unit | experimental, not yet run in game: with separateEdgeCache, the answers are kept until a door, window or stair changes or a map square is recalculated, not just for the frame. |
| `zombieAtlasFast` | speedup | `false` | its unit | a zombie's render and the game's character render are one method (the character render's own body, in place), so the chain from the object loop to the sprite call has one call fewer per zombie; the same tests, writes and sprite call run in the same order. Needs a restart. |
| `modelLockPerInstance` | speedup | `false` | its unit | every 3D model instance gets its own lock object instead of the one shared string every instance used. Only the model slot update takes it, so it matters once the animator runs on frame workers; with the stock single thread nothing changes. Needs a restart. |
| `entityUpdateParallel` | tradeoff | `true` | line | the calm zombies of each update bucket run their update (simulation level, pre-update, frame step, update) on PZ Butter's frame workers, one zombie per task, and the game thread waits for them. Players, animals, vehicles, physics objects and dead bodies stay on the game thread. Lua events fired on a worker are replayed on the game thread in queue order. A worker that throws switches the key off for the session. Needs frameThreads of 2 or more, luaWorkerGate and a restart; the census gate passed (R-213: no unguarded worker write in S6 or the S4 walk). |
| `entityUpdatePipeline` | speedup | `false` | its unit | with entityUpdateParallel, all the update buckets of a frame queue their work and fly as one batch: the calm zombies run on the workers while the game thread runs the players, vehicles and other zombies, each under its own bucket's update multiplier; the join and the deferred calls follow in queue order. A frame in which a player aims or attacks runs as before. A calm zombie of an early bucket now sees the others as they were at the start of the frame. Off by default until measured. |
| `entityUpdateSafeStates` | speedup | `true` | its unit | with entityUpdateParallel, only calm zombies (idle, walking toward, sitting; no target; no player within 12 squares; not ragdolled, falling, burning, grappled or fake-dead; no ballistics target) run on workers. Off: every zombie except grappled, grappling and reanimated-player ones. A path finding zombie always stays on the game thread. |
| `schedulerClassifyParallel` | speedup | `false` | its unit | the update scheduler's start of frame works out every moving object's simulation level (distance to the players, visibility, activity) on PZ Butter's frame workers; the game thread then files the objects into the update buckets in the same order as before. Needs frameThreads of 2 or more, luaWorkerGate and a restart. Stands down while zombieSimLodTiles is on. A task that throws switches it off for the session. |
| `schedulerFillParallel` | speedup | `false` | its unit | with schedulerClassifyParallel, the workers also read each object's missing-square flag and bucket list slot, so the game thread files the objects from arrays (an object whose square was missing is fixed and classified again on the game thread). |
| `playerLosParallel` | tradeoff | `false` | its unit | the local player's sight pass asks each zombie's square 'could you see this / can you see this'; the frame workers answer those before the pass runs and the pass reads the stored answers (a square whose lighting would be refreshed is asked the stock way). Same answers, the loop itself stays on the game thread. Single player only. |
| `separateParallel` | tradeoff | `false` | its unit | before each update bucket the frame workers scan the zombies' push-apart neighbours (the nine squares, solid, same height, not walled off); each zombie then does the push arithmetic itself at its usual place from that short list, on live positions. Not exact: a neighbour that changed state or a door that opened during the bucket shows one bucket late. Single player only. |
| `postupdateParallel` | speedup | `false` | its unit | before each post-update bucket the frame workers run the zombies' movement (collision against walls, stairs, sloped floors, stepping to the next square); a zombie whose move would change shared state (change squares' lists, hop a fence, open or hit a door, meet a car, leave the loaded area) is put back and moves the stock way at its turn. Not exact: a worker moves a zombie against the world at the start of the loop, not after the zombies ahead of it. Single player only. |
| `actionEvalParallel` | tradeoff | `false` | its unit | inside the zombie post-update loop an eligible zombie stops after its forward direction, aim angle and turning flags and is queued; at the end of the loop the frame workers work out its next action state (the transition conditions), and the game thread then does the state change, the animator and the model update in queue order. A zombie whose conditions would change something when read, or run Lua, is evaluated on the game thread as stock. Not exact: a queued zombie's second half runs after the whole loop. Single player only. |
| `animatorParallel` | tradeoff | `false` | its unit | with actionEvalParallel, the animation state machine of each queued zombie (AdvancedAnimator update) runs on the frame workers after every zombie's state change; the animation events it fires are recorded and replayed on the game thread in queue order before the zombie's events are cleared. The two callbacks the vanilla zombie animation sets read that are not plain reads (bHasTarget, shouldSprint) are read on the game thread first. A zombie being grabbed or grabbing keeps the game thread. A task that fails skips that zombie's last piece (as an exception would in stock); five failures switch the key off. Not exact: the animator of a queued zombie runs after the whole loop, not at its place in it. Single player only. |
| `zombieSpawnSpread` | tradeoff | `false` | line | single player; zombies the native population makes real in one step are created oldest first under a per-frame budget instead of all at once, so a horde arriving does not cost one long frame. Zombies near a player are created at once, none waits past 3 s, and the first 3 s after the load are created at once. The same zombies a few frames later; random draws shift in their sequence. Off by default. |
| `zombieSpawnShells` | speedup | `0` | fixed | with zombieSpawnSpread and slackWork (a frame cap), spare frame time keeps this many never-used zombies in the game's own reuse queue (made after the load window, single player), so a spawn takes one instead of constructing it. 0 builds none. Default 0. |
| `zombieLodDynamic` | tradeoff | `false` | line | the model cap (up to 510) and the blended-animation count (up to 20) follow one detail level: a median game step over 90 percent of the frame cap's budget lowers it (more the further over) and blocks climbing for 3 seconds, a p90 under 70 percent raises it a small step. Uncapped, the target is zombieLodUncappedFps (0 = stock detail). Off by default. |
| `zombieLodUncappedFps` | tradeoff | `0` | fixed | with zombieLodDynamic and no frame cap, the frame rate to hold (0 = stock detail). |
| `zombieLodBand` | tradeoff | `0` | fixed | with zombieLodDynamic, a zombie that already has its 3D model keeps it until it ranks this many places past the model cap, so a zombie at the edge does not swap between model and sprite every frame (0 = off, or the zombieLodPriced rule of a tenth of the cap, at least 5; 8 is a good value; 1 to 64). |
| `zombieLodPriced` | tradeoff | `false` | its unit | with zombieLodDynamic, the model cap is solved from a measured price instead of stepped from the frame time: the game-thread work each modelled zombie costs a frame is timed, and once a second the cap moves halfway to the number the unused frame budget buys. A zombie that already has its 3D model keeps it a tenth past the cap, so models do not swap back and forth. Render-thread model time is not in the price. Off by default. |
| `animatorPipeline` | speedup | `false` | its unit | with animatorParallel, the workers take the zombies' animator tasks in queue order and the game thread replays each zombie's recorded animation events and runs its last piece as soon as that zombie's task has ended, instead of after the whole batch joined; the replay overlaps the workers' tail. Off by default. |
| `zombieFirstSightSprite` | tradeoff | `false` | line | when a horde comes into view, the clothing composites of its zombies are built a few at a time (0.6 ms of render-thread time a frame, at least one) instead of all in the frame they are first drawn; a zombie that has to wait is not drawn that frame (the game's own not-ready state, no body sprite) and waits at most 250 ms; when the budget cannot clothe all waiting ones in that time, a frame builds the even share that can. A zombie already clothed once does not wait. Off by default. |
| `animBatchAsync` | tradeoff | `false` | its unit | with animBonesParallel, the bone batch of the postupdate loop is started and the game thread carries on with the frame; the batch is joined at the next frame's postupdate. A game-thread read of a zombie's bones that a worker is still building waits for that zombie only; a zombie no worker has started is computed on the spot. Off by default. |
| `zombieAnimDistantFarTiles` | tradeoff | `0` | fixed | with zombieAnimDistantSkip, zombies farther than this use zombieAnimDistantFarEvery instead (0 = one tier only). |
| `zombieAnimDistantFarEvery` | tradeoff | `8` | fixed | the update interval past zombieAnimDistantFarTiles. |
| `zombieAnimDistantUnderLoad` | tradeoff | `false` | its unit | while qualityGovernor has the quality lowered, the distant distances move 6 tiles closer (not below 18) and the intervals grow by half. |
| `zombieAnimDistantChasing` | tradeoff | `false` | overrides | distant zombies that are chasing or thumping may skip too; attacking, hit, highlighted and aimed-at ones never do. You may see far chasers move less smoothly. |

### Sound (switch: `soundFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `sound` | tradeoff | `true` | line | unit switch for Sound. false: every part of this unit acts as in the unmodded game. |
| `soundTickHz` | tradeoff | `0` | line | ambience and zombie sound parameters refresh at this rate (0 = stock; 60 refreshes them at 60 Hz). |
| `emitterIdleSkip` | speedup | `false` | its unit | a silent zombie skips its sound parameters and emitter ticks. |
| `emitterLazyPosition` | speedup | `false` | its unit | with emitterIdleSkip, a silent zombie's sound source is moved to the zombie when a sound starts instead of on every update. |
| `worldSoundCleanupFast` | speedup | `false` | its unit | world sounds are cleaned up by visiting only the chunks whose sounds expire now, and the same sounds are heard. |
| `hearingHoist` | speedup | `false` | its unit | zombies pick the loudest sound they hear with less repeated work, and the same sound is picked. |
| `worldSoundFast` | speedup | `false` | its unit | fish scaring is worked out once per game minute for each sound position, so repeated sounds cost less. |
| `soundZoneCache` | speedup | `false` | its unit | ambient zone sound levels are reused while you stay on one square, so the zone lookup costs less each frame. |
| `electricityLevelRange` | speedup | always on | fixed | the power check scans only the height range of loaded chunks, so the same result comes back with less work. |
| `fliesToggleFix` | speedup | always on | fixed | moving between chunks next to an unchanged corpse pile no longer redraws that chunk, which removes a hitch. |
| `fmodNullHandleFix` | speedup | `false` | its unit | when FMOD is out of event slots, the emitter sound is dropped instead of crashing the game. |
| `corpseFliesCap` | tradeoff | `false` | line | flies around corpse piles are counted up to 12, which also lowers corpse sickness next to piles above 12. |
| `audioLimiter` | tradeoff | `false` | line | changes what you hear. Loud peaks are held under the ceiling below, using FMOD's own limiter on the master output. |
| `audioLimiterCeilingDb` | tradeoff | `-2` | fixed | the highest level the limiter lets through, in dB (-12 to 0; -2 leaves some headroom). |
| `audioLimiterStereoFold` | speedup | `true` | its unit | with a stereo output, the limiter works on the stereo mix. Only acts together with audioLimiter. |
| `emitterParamSkip` | speedup | `false` | its unit | a character with no sound playing, waiting or stopping skips its sound parameters (their values reach only its own playing sounds); a sound about to start always gets fresh values, and a playing one refreshes at the sound tick (soundTickHz). |
| `fmodAsync` | speedup | `false` | its unit | the FMOD sound system starts on a boot thread instead of blocking the main thread for about a second; what needs its banks is built after it finishes. |
| `emitterDefer` | tradeoff | `true` | its unit | with entityUpdateParallel, the sound-emitter update of a zombie updated on a worker (parameters, position, tick) runs on the game thread after the join, in queue order, so workers do not wait on the sound engine's locks. Nothing happens without entityUpdateParallel. With this off, entityUpdateParallel stays off. |

### World streaming and saves (switch: `worldFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `streaming` | tradeoff | `true` | line | unit switch for World streaming. false: every part of this unit acts as in the unmodded game. |
| `hotsaveWarmup` | speedup | `false` | its unit | single player; right after the world loads, the map metadata, zone and animal zone serialisers run three times into a throwaway buffer, so the first hot save of the session does not run them cold. |
| `doorToggleNpeGuard` | speedup | always on | fixed | a zombie toggling a door no longer throws in the music-intensity call that ends ToggleDoorActual; the toggle and its sync already happened. |
| `squareDefer` | tradeoff | `false` | line | other mods' chunk and square handlers run a little later, nearest chunk first, under a small per-frame budget, so a fast drive does not turn a run of fresh chunks into one long tick. |
| `squareDeferOnFoot` | speedup | `true` | its unit | also defer the handlers while on foot. Off runs them as they arrive when the player is not driving. |
| `gloveBoxFix` | speedup | always on | fixed | a vehicle whose GloveBox part has no item container no longer throws when adding a key. |
| `vehicleAnimIdleSkip` | speedup | `true` | its unit | parked car parts skip unchanged animation updates. |
| `chunkHandoffDivisor` | tradeoff | `0` | line | joins per frame capped by 1 + queued/divisor (0 = off). |
| `chunkHandoffFrameBudgetUs` | speedup | `0` | fixed | budget in microseconds for joins this frame (0 = off). |
| `handoffRecalcFast` | speedup | `true` | its unit | a joining chunk's squares recompute their properties once per join. |
| `wake` | speedup | `true` | its unit | the chunk streamer wakes when a chunk job is queued instead of sleeping through it. |
| `hotsaveIntervalSec` | tradeoff | `0` | line | seconds between hot saves of the world's other state (map meta, zones, animals, game time, visited map, entities, and an extra character save), which stock writes on the game thread each time the chunk save queue empties (0 = stock, the default). DANGER after a crash or power loss: changed map areas are still saved as before, so the saved map can be newer than your character. The game still saves the character and vehicles on its own 10-second timer, but stock also saves the character right after the map. An item moved in those seconds between your character and the ground or a container in the world can end up in both places or in neither. The other state can be up to this many seconds older. Saving and quitting normally always write everything. |
| `hotsaveFlagIntervalSec` | speedup | `0` | fixed | how often changed chunks are queued for a hot save, in seconds (0 = stock 1 s). A crash can lose at least that many seconds of the world, and several times that when many chunks changed (the game writes at most about 10 chunks per hot save). Saving and quitting always write everything. |
| `hotsaveStaged` | speedup | `false` | its unit | the hot save of the world's other state runs as six steps on six frames instead of one long step (needs the signed preload start). A full save that starts in between first writes the finished steps, then saves everything. |
| `hotsaveSlack` | tradeoff | `false` | its unit | with a frame cap (needs slackWork), the hot save of the world's other state waits for spare frame time and runs there in one piece; after 2 s without room it runs the stock way. hotsaveStaged takes precedence (needs the signed preload start). |
| `vehicleSmooth` | tradeoff | `false` | line | while frames come evenly (a cap or vsync that holds), the vehicle physics step rate is the smallest multiple of the frame rate that is at least 100 Hz, so every frame has the same number of steps and driving does not judder. Uneven frames and multiplayer keep the game\'s 100 Hz. Bumps from bodies under a moving car are applied once per step, so they grow with the step rate. |
| `physicsStepHz` | speedup | `0` | fixed | a fixed vehicle physics step rate, 30 to 1000 Hz (0 = the game\'s 100). With vehicleSmooth it is used only while frames are uneven. Single player only. |
| `vehicleEarlyParse` | speedup | `off` | fixed | vehicleEarlyParse (MP client): off, verify (keep the packet the game dropped and compare it with the server's answer), or on (also parse it early). |
| `chunkRefill` | speedup | `false` | its unit | chunkRefill (MP client): request a dropped chunk slot again while the player stays in one chunk; at most 6 per pass, one pass every 3 s. |
| `vehicleRemoteSmooth` | speedup | `false` | its unit |  |
| `nearVehicleGrid` | speedup | `false` | its unit | the nearby-vehicle and siren checks every character makes answer 'none' at once when no chunk around it holds a vehicle, and otherwise look only at the chunks that do (one grid of vehicle chunks per frame). |
| `vehicleCull` | speedup | `false` | its unit | a zombie's vehicle line-of-sight test walks only the vehicles near enough to its target (one sorted list per frame) and skips one whose bounding circle cannot reach the segment before the exact box test. |
| `chunkMapFast` | speedup | `false` | its unit | the chunk map's height-range recompute loops over the grid width on each axis instead of the chunk array length (width squared), and the chunk map's square lookup does its index math in one method instead of through helper calls. |
| `chunkGridWidth` | tradeoff | `0` | line | how many chunks wide the loaded grid is. 0 keeps the game's own width (at most 19); a number from 5 to 41 is rounded up to odd and may be below stock (less to simulate, light and draw, but the world ends nearer the screen edge when zoomed out); auto is the narrowest grid, never below stock, that covers the screen at the widest zoom. A wider grid loads more chunks. |
| `chunkGridFollowView` | speedup | `false` | its unit | with a grid wider than stock, the grid centre moves north-west by 3 tiles per floor above the ground so the upper corners of the screen stay loaded. |
| `chunkHandoffSlackWork` | tradeoff | `false` | its unit | under a frame cap with a short chunk queue, streamed chunks are joined to the world one at a time in the frame's spare time instead of inside the frame (needs slackWork). |
| `chunkHandoffSlackMaxWait` | tradeoff | `6` | fixed | with chunkHandoffSlackWork, a queued chunk that waited this many frames is joined even if it does not fit the spare time. |
| `chunkHandoffForceAnyFrame` | speedup | `false` | its unit | with chunkHandoffSlackWork, an overdue chunk is joined in a heavy frame too, not only in a light one. |
| `squareFlagsHelper` | speedup | `false` | its unit | PZ Butter's shared square filter also answers whether a loaded square has a container or a resting object (a corpse), so mod handlers that only care about those skip every other square. |
| `centerFirstLoad` | tradeoff | `false` | line | at a world load the chunks nearest the spawn load first, the loader stops waiting once the 7 x 7 chunks around it are in, and the rest of the grid keeps streaming while you play. Single player only. |
| `handoffLinkDefer` | speedup | `false` | its unit | experimental, not yet run in game: while a map chunk joins, the update of each square's links to its neighbours is put off and run once, before anything reads or writes them and when the chunk is done. devRecalcDeferCheck=true turns this off. |
| `handoffPairMemo` | speedup | `false` | its unit | experimental, not yet run in game: while a map chunk joins, a pair of neighbouring squares whose collision, path and sight results were already computed in this join, with no square around them recalculated since, is not computed again (pairs next to stairs or slopes always are). devPairMemoCheck=true turns this off. |
| `handoffBorderBits` | speedup | `false` | its unit | experimental, not yet run in game: while a map chunk waits to join, the collision, path and sight results across its edge are computed on another thread from copies of the squares, and used at the join if the squares have not changed. |

### Engine internals (switch: `engineFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `lookups` | tradeoff | `true` | line | unit switch for Fast lookups. false: every part of this unit acts as in the unmodded game. |
| `quietLog` | tradeoff | `false` | its unit | changes the log. Vanilla lines the game already worked around (font fallback, name sanitising, defaulted helper bone, skipped vehicle script part, a duplicate item id) are not printed; other lines print like before. |
| `profilerThreadMemo` | speedup | `false` | its unit | the game thread's profiler instance is remembered instead of looked up per call. Needs a restart. |
| `sleepCheckMemo` | speedup | `false` | its unit | "all players asleep" is worked out once per frame. Needs a restart. |
| `poolStatsBatched` | speedup | `false` | its unit | in single player the game stops counting pooled objects (worker threads contend on those counters; nothing reads them outside multiplayer and the debug animation recorder). Multiplayer and debug mode count as stock. Needs the signed preload start. |
| `isLocalFast` | speedup | `false` | its unit | single player only: a character is local without the network component lookup. |
| `propIdCache` | speedup | `false` | its unit | a tile property lookup by type keeps the property's number instead of finding it by name every time (dropped when the property table is rebuilt). |
| `lookupMemo` | speedup | `false` | its unit | clothing guid/path lookups and animation variable handle lookups are remembered per exact spelling in front of the case-insensitive tree. |
| `propertySurfaceNoAlloc` | speedup | `false` | its unit | a tile property container works out its surface values by walking the map's arrays directly instead of through a lambda it allocates per call. |
| `parallel` | speedup | `false` | overrides | after a streamed chunk's squares are created, the rest of its recalculation (roof flags, collision, path and sight data) runs on worker threads and the chunks are handed to the world in the original order. Single player only. |

### Server and hosting (switch: `serverFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `server` | tradeoff | `true` | line | unit switch for Server & network. false: every part of this unit acts as in the unmodded game. |
| `containerSendGuard` | speedup | always on | fixed | skip sendAddItemToContainer calls that have no character, parent object or world item to send to (stock returns without sending). |
| `processItemsMerge` | speedup | `false` | its unit | batch adds to a cell's process items in one pass; only batches of 128 or more, never on a multiplayer client. |
| `serverPrewarm` | speedup | `false` | its unit | first server tick loads the animation sets and action groups the first player, vehicle, zombie and every animal would load. |
| `serverClassPrewarm` | speedup | `false` | its unit | first server tick loads the game classes our patches target, so ZombieBuddy weaving happens before the first join. |
| `hostZombieBuddy` | speedup | `false` | its unit | carry the client's ZombieBuddy agent into a game hosted from the menu, only when its agent arguments allow no prompt. |
| `hostJvmArgs` | tradeoff | `false` | its unit | pass a small jvm.args file (<=4 KB, ASCII, <=16 lines) to the hosted server after the game's -Xms/-Xmx. |
| `serverCellSpread` | speedup | `false` | its unit | serverCellSpread (server): spread a cell's second-stage load over ticks inside a per-tick budget (at least one chunk per tick); keeps a 120 ms floor near a player. |
| `serverNioPool` | speedup | `false` | its unit | serverNioPool (server): oversized network packets (>2048 bytes) come back around in a small pool of direct buffers instead of one allocation per packet; the game's own pool covers the common sizes already. |
| `vehicleSendMs` | tradeoff | `150` | fixed | Remote vehicles (covers SmoothRide). vehicleSendMs: driver physics send period, 16-150, 150 = stock. vehicleRemoteSmooth: buffer and draw other players' cars smoothly. |

### Other mods (switch: `modsFeatures`)

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `chunkDispatch` | tradeoff | `false` | its unit | fix mods that share the square filter get their square handlers once per loaded chunk (one Lua entry per chunk, only the squares a handler wants) instead of once per square. A handler sees a square after its whole chunk has loaded. |
| `modCallSites` | speedup | `false` | its unit | PZ Butter's call-site speedups that are valid in any caller (today ecsLookupFast's component lookup) are also applied inside installed Java mods' classes as they load, each only while its own key is on. A class whose rewrite does not verify stays as its mod wrote it. Off by default. |
| `modHookSafety` | tradeoff | `false` | line | a hook of another installed Java mod that throws an error no longer reaches the game code it runs in: the error is logged once per hook class and that call of the hook does nothing, as if the mod had caught it. Changes what happens when another mod fails, so it is off by default. PZ Butter's own hooks are not touched. |
| `modProfile` | tradeoff | `custom` | line | custom uses modCompat and uiRetainedMods as written; performance = modCompat report and uiRetainedMods true; compatibility = modCompat auto and uiRetainedMods false. |
| `modCompat` | tradeoff | `off` | line | other Java mods that patch a game method PZ Butter replaces, or replace one PZ Butter patches. off; report (list them at start); auto (also switch those PZ Butter features off). |
| `windSwayAutoTreeDetail` | speedup | `true` | its unit | auto-tune WindSway tree detail from PZ Butter's GPU timer (PZButter_WindSway WS-2). |
| `ltpeVirtualInsertion` | speedup | `false` | overrides | LTPE-3 core variant inserts oats into parsed distribution data instead of mutating the Lua tables. Off by default; mutually exclusive with the LTPE fix mods in practice. |
| `modDamnlib` | modpatch | `true` | overrides | patch for DAMN Lib: runs while that mod is enabled. Set -modDamnlib in overrides to turn it off. |
| `modKi5` | modpatch | `true` | overrides | patch for KI5's vehicle mods: runs while that mod is enabled. Set -modKi5 in overrides to turn it off. |
| `modTsarslib` | modpatch | `false` | overrides | patch for Tsar's Common Library: held (no measured gain yet, refinery round first); runs while that mod is enabled once on. Set +modTsarslib in overrides to turn it on. |
| `modConvenienceDoorLocks` | modpatch | `true` | overrides | patch for ConvenienceDoorLocks: runs while that mod is enabled. Set -modConvenienceDoorLocks in overrides to turn it off. |
| `modConvenienceLargeGates` | modpatch | `true` | overrides | patch for ConvenienceLargeGates: runs while that mod is enabled. Set -modConvenienceLargeGates in overrides to turn it off. |
| `modLiveWater` | modpatch | `true` | overrides | patch for LiveWater: runs while that mod is enabled. Set -modLiveWater in overrides to turn it off. |
| `modViewpointVisibleLoot` | modpatch | `true` | overrides | patch for ViewpointVisibleLoot: runs while that mod is enabled. Set -modViewpointVisibleLoot in overrides to turn it off. |
| `modFittedBarricades` | modpatch | `true` | overrides | patch for FittedBarricades: runs while that mod is enabled. Set -modFittedBarricades in overrides to turn it off. |
| `modFletcher` | modpatch | `true` | overrides | patch for Fletcher: runs while that mod is enabled. Set -modFletcher in overrides to turn it off. |
| `modHorseMod` | modpatch | `true` | overrides | patch for HorseMod: runs while that mod is enabled. Set -modHorseMod in overrides to turn it off. |
| `modLegendaryUtilityLoot` | modpatch | `true` | overrides | patch for LegendaryUtilityLoot: runs while that mod is enabled. Set -modLegendaryUtilityLoot in overrides to turn it off. |
| `modRepairableWindows` | modpatch | `true` | overrides | patch for RepairableWindows: runs while that mod is enabled. Set -modRepairableWindows in overrides to turn it off. |
| `modSMBSteps` | modpatch | `true` | overrides | patch for SMBSteps: runs while that mod is enabled. Set -modSMBSteps in overrides to turn it off. |
| `modConvenienceStructureHealth` | modpatch | `true` | overrides | patch for ConvenienceStructureHealth: runs while that mod is enabled. Set -modConvenienceStructureHealth in overrides to turn it off. |
| `modMoodleQuarters` | modpatch | `true` | overrides | patch for MoodleQuarters: runs while that mod is enabled. Set -modMoodleQuarters in overrides to turn it off. |
| `modNeatUIGameOptions` | modpatch | `true` | overrides | patch for NeatUIGameOptions: runs while that mod is enabled. Set -modNeatUIGameOptions in overrides to turn it off. |
| `modProjectFullHD` | modpatch | `true` | overrides | patch for ProjectFullHD: runs while that mod is enabled. Set -modProjectFullHD in overrides to turn it off. |
| `modProjectViewpointQOL` | modpatch | `true` | overrides | patch for ProjectViewpointQOL: runs while that mod is enabled. Set -modProjectViewpointQOL in overrides to turn it off. |
| `modVFE` | modpatch | `true` | overrides | patch for VFE: runs while that mod is enabled. Set -modVFE in overrides to turn it off. |
| `modProjectReflectionsRefresh` | modpatch | `false` | overrides | patch for Project Reflections V2: redraws distant reflections at most every second frame. Changes the picture, so it is held until checked by eye. Set +modProjectReflectionsRefresh in overrides to turn it on. |
| `modProjectReflectionsBack` | modpatch | `false` | overrides | patch for Project Reflections V2: draws one surround cube face per frame. Changes the picture, so it is held until checked by eye. Set +modProjectReflectionsBack in overrides to turn it on. |
| `modRevival` | modpatch | `true` | overrides | patch for Revival: runs while that mod is enabled. Set -modRevival in overrides to turn it off. |
| `modGradualStress` | modpatch | `true` | overrides | patch for GradualStress: runs while that mod is enabled. Set -modGradualStress in overrides to turn it off. |
| `modViewpointPhysicsProps` | modpatch | `true` | overrides | patch for ViewpointPhysicsProps: runs while that mod is enabled. Set -modViewpointPhysicsProps in overrides to turn it off. |
| `modViewpointVehicleHandling` | modpatch | `true` | overrides | patch for ViewpointVehicleHandling: runs while that mod is enabled. Set -modViewpointVehicleHandling in overrides to turn it off. |
| `modViewpointAtmospherics` | modpatch | `false` | overrides | patch for ViewpointAtmospherics: held (no measured gain yet, refinery round first); runs while that mod is enabled once on. Set +modViewpointAtmospherics in overrides to turn it on. |
| `modXensEnhancedGUIViewpoint` | modpatch | `false` | overrides | patch for XensEnhancedGUIViewpoint: held (no measured gain yet, refinery round first); runs while that mod is enabled once on. Set +modXensEnhancedGUIViewpoint in overrides to turn it on. |
| `modShelfContents3D` | modpatch | `true` | overrides | patch for ShelfContents3D: runs while that mod is enabled. Set -modShelfContents3D in overrides to turn it off. |
| `modViewpoint` | modpatch | `true` | overrides | patch for Viewpoint: runs while that mod is enabled. Set -modViewpoint in overrides to turn it off. |
| `modSizeMatter` | modpatch | `true` | overrides | patch for Size Matters: runs while that mod is enabled. Set -modSizeMatter in overrides to turn it off. |

### Logs and diagnostics

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `frameLog` | diag | `false` | overrides | one line per frame in Zomboid/pzbutter/frames.out:   <epoch ms> <frame no> <ms since the last frame started> <ms in the frame step> <its main-thread CPU ms> and per presented frame in present.out, per second in threads.out. |
| `luaTiming` | diag | `false` | overrides | once a minute, the ten slowest Lua event handlers to the console (and lua.out with frameLog). |
| `luaAdvise` | diag | `false` | overrides | once a minute, name each Lua handler that costs more than 5 ms per second of Lua time, once per session (advice only). |
| `luaBoundary` | diag | `false` | overrides | diagnostic at telemetryLevel=deep. Counts every Java method called from Lua, and how often the same one is called twice in a frame, once a minute. Off by default. |
| `uiTiming` | diag | `false` | overrides | once a minute, the UI's time per frame and the 15 slowest windows go to the console and ui.out (diagnostic). |
| `uiCensus` | diag | `false` | overrides | diagnostic; with uiTiming on, also counts what each UI window reads per frame and how often it read the same values twice in a row. |
| `uiRetainCheck` | diag | `false` | overrides | diagnostic; never reuses a window, but compares each draw list it would have reused with the live one and logs differences. |
| `entityTiming` | diag | `false` | overrides | diagnostic; once a minute, the time per frame of the zombie update phases goes to the console (and entity.out with frameLog). |
| `spikeContext` | diag | `false` | overrides | diagnostic for the frame log. Each frame over spikeThresholdMs is classified by what the player was doing and appended to Zomboid/pzbutter/spikes.out; once a minute the counts go to the console. |
| `spikeThresholdMs` | diag | `50` | overrides | with spikeContext, a frame longer than this many ms is a spike (default 50). |
| `spikeContextWindowMs` | diag | `750` | overrides | with spikeContext, a chunk load or a context menu this many ms before a spike names it (default 750). |
| `spikeSpans` | diag | `false` | overrides | diagnostic. Named time spans are collected for each frame so a spike names its top three causes; needs a restart while the game runs. Off by default. |
| `stallCapture` | diag | `false` | overrides | diagnostic. A rolling JFR recording keeps the last 45 s of stacks, so a stall of a second or more dumps a profile to Zomboid/pzbutter/stall (stall-0..3.jfr). Off by default. |
| `hitchSampler` | diag | `false` | overrides | diagnostic for the frame log. A watchdog outside the frame samples the game and render threads while a frame runs far past its recent median, and writes one line per hitch to Zomboid/pzbutter/hitches.out. |
| `bootSampler` | diag | `false` | overrides | diagnostic. From premain until the world's first frame (at most 900 s), the main thread's stack is read every 50 ms and written to Zomboid/pzbutter/bootstacks.out. |
| `netStats` | diag | `false` | overrides | diagnostic. Per-packet-type counts and bytes once a second in Zomboid/pzbutter/net.out (client) or net-server.out (server). |
| `stallProbe` | diag | `false` | overrides | diagnostic. A sleeper outside the game threads writes Zomboid/pzbutter/stalls.out when a 2 ms sleep returns 50 ms or more late, with safepoint, GC and page-fault deltas. |
| `bakeNoSyncCheck` | diag | `false` | overrides | diagnostic for bakeNoSync; every 256th answer is checked against the driver and mismatches go to the console. |
| `gpuStats` | diag | `false` | overrides | diagnostic; once a minute, what the sprite buffer and GPU keys did goes to the console (and gpu.out with frameLog). |
| `glCounters` | diag | `false` | overrides | counts GL calls per frame for the minute line; a diagnostic. |
| `patchTable` | diag | `false` | overrides | print one line per PZ Butter patch target at startup (class.method, mode, owner keys, on/off/yielded/foreign); a diagnostic. |
| `gcPauseStream` | diag | `false` | overrides | prints a line for every garbage collector pause of 25 ms or more (JFR stream, needs jdk.jfr in the runtime); a diagnostic. |
| `telemetryLevel` | diag | `off` | overrides | once a minute one console line (and telemetry.csv) says whether the game is CPU- or GPU-bound, what each thread allocated, what the GC did and the host memory. off, light, full or deep; light and above switch glCounters on. A diagnostic. |
| `squareDeferTiming` | diag | `false` | overrides | a line a minute with the deferred squares, the drain and the stalls. |
| `streamTiming` | diag | `false` | overrides | records chunk streamer add-to-pickup latency (diagnostic). |
| `driveTrace` | diag | `false` | overrides | diagnostic; writes a per-frame CSV of car, player and camera values while driving. |
| `handlerCensus` | diag | `true` | overrides | record Events.<Name>.Add/.Remove for per-tick and per-frame events, name each handler's mod owner and print one overview line at the end of load. On by default; the list and route helper are always available to other mods. |
| `serverTickLog` | diag | `false` | overrides | one line per server tick in Zomboid/pzbutter/ticks.out (same columns as frames.out); a minute line gives p50/p99/max. |
| `serverLuaSample` | diag | `false` | overrides | diagnostic; a watchdog samples the server main thread when a tick runs long and writes Zomboid/pzbutter/hitches.out. |

### Developer tools

| Id | Kind | Default | Where | What it does |
|---|---|---|---|---|
| `devWovenCheck` | dev | `false` | overrides | in a launch served from woven.jar, compares the hook calls of every served class with the jar's copy at the first frame. It redefines those classes, so such a launch caches none of them. |
| `devLuaLoadCheck` | dev | `false` | overrides | with luaLoadPrefilter, every handler still runs; a call that would have been skipped and had an effect is logged. Needs a restart. |
| `devCensus` | dev | `false` | overrides | diagnostic for the zombie-update work; counts, in play, which game calls a calm zombie's update reaches (Zomboid/pzbutter/census.out once a minute). Needs the preload (one restart). Off by default. |
| `devMark` | dev | `false` | overrides | a key writes window marks to Zomboid/pzbutter/marks.out (next to frames.out). |
| `devMarkKey` | dev | `F9` | overrides | the key name (resolved with org.lwjglx.input.Keyboard.getKeyIndex). |
| `devAutoContinue` | dev | `false` | overrides | on the main menu, press Continue once per process. |
| `devBakeRecordCheck` | dev | `false` | overrides | dev check for the per-thread draw recorder. Runs recorded draw units serially both ways (straight, and recorded then spliced in stock order) and logs how many draws differ. Needs a caller that supplies units; off by default. |
| `devTileStartCount` | dev | `false` | overrides | diagnostic, changes nothing: counts the per-tile depth shader starts of the tile draws (IsoSprite.startTileDepthShader and startTileDepthShader2) and logs the totals once a minute, to size what tileVertexDepth would save (F12). |
| `devScene` | dev | `off` | overrides | off \| stand \| walk \| drive \| ui \| map. stand keeps the clock only; ui cycles inventory, crafting, character info and a context menu every 5 s; map opens the world map and pans and zooms it. |
| `devSceneSettle` | dev | `fixed` | overrides | fixed \| auto. auto starts the scene when the frame time is stable and chunks have loaded, with a 60 s timeout (needs devScene). |
| `devSceneSettleSec` | dev | `20` | overrides | seconds after world ready before scene.start (needs devScene). |
| `devSceneShot` | dev | `false` | overrides | diagnostic for the drive scene: zooms the camera all the way out and takes the game's own full screenshot (Zomboid/Screenshots) when the car is not moving and once a minute while driving (needs devScene with the drive scene). Default off. |
| `devShaderCompileTime` | dev | `false` | overrides | diagnostic, changes nothing: adds up the time of every glCompileShader and glLinkProgram call (game and mods, every thread) and logs the totals every 20 s, to size a compiled-shader cache. Default off. |
| `devLootTiming` | dev | `false` | overrides | diagnostic (C-272, SPEC 6.5 lootTiming): once a minute, one log line with the count and time of a chunk join (doLoadGridsquare), of each square in it (loadGridSquareIfNeeded: its container rolls and its LoadGridsquare Lua event), of the container rolls alone (fillContainer) and of building stories (ChunkLoaded). The rows nest, so they overlap. It decides whether lootDefer is worth building. Nothing changes in the game. |
| `devRunCount` | dev | `false` | overrides | diagnostic, changes nothing: counts the SpriteRenderer's quads and state runs (GL draw calls) and how many runs start only because a quad has a different Texture object although it is on the same GL texture, logged once a minute (sizes spriteRunMerge, C-216). Default off. |
| `devSpriteNullGuard` | dev | `false` | overrides | diagnostic (C-242): logs the first null entry of a sprite state's post-render list with its neighbours and drops nulls, so the frame stops repeating its NullPointerException. |
| `devHordeInstanceDump` | dev | `false` | overrides | diagnostic (C-200) with hordeBatch lifted by -Dpzbutter.devAllowUnsafe=hordeBatch: counts the queued zombie draws whose model transform is not the identity and those with more than 60 bones (the instanced shader reads MatrixPalette[60] in world space and ignores the transform), logs the first three non-identity transforms, and one summary line per scene end. |
| `devInvokeQueueStats` | dev | `false` | overrides | diagnostic (C-271): at the start of every flush of the main-thread and render-thread invoke queues it counts the length of the incoming queue, and logs one line at the end of a scene run (flushes, non-empty, max, mean, how many were 32 or more). It sizes invokeQueueFrontPop before that is built. Nothing changes in the game. |
| `devVisCount` | dev | `false` | overrides | diagnostic, changes nothing: counts the zombie sight test's neighbour-tile lookups and how many repeat a tile already looked up in the same frame, logged once a minute (sizes a per-frame cache, C-237). Default off. |
| `devVisCache` | dev | `false` | overrides | A/B switch for a per-frame answer table in the zombie sight test (C-237 step 2): a tile asked twice in one frame reuses the game's first answer. Default off until the S6 pair shows a gain. |
| `devSceneSec` | dev | `60` | overrides | seconds from scene.start to scene.end (needs devScene). |
| `devSceneQuit` | dev | `false` | overrides | quit to desktop 3 s after scene.end (needs devScene). |
| `devNewSave` | dev | `` | overrides | with devAutoContinue, create a new Sandbox world with this name on the active mod list instead of   pressing Continue (default sandbox settings, unemployed, no traits). Used by tools/newsave.sh. |
| `devNewSaveAt` | dev | `13652,3136,0` | overrides | where the new world's player starts, x,y,z in squares. |
| `devJoin` | dev | `` | overrides | with devAutoContinue, join a server (host:port:user:password) from the main menu instead of pressing Continue,   and create a character if the account has none. Used by tools/mp.sh. |
| `devPopulation` | dev | `0` | overrides | zombies spawned once at settle start (needs devScene). |
| `devRoute` | dev | `` | overrides | square offsets for devScene=walk, "dx,dy;dx,dy;..." (default empty = stand) (needs devScene). |
| `devDriveCar` | dev | `Base.CarNormal` | overrides | vehicle script name for devScene=drive. |
| `devDriveKmh` | dev | `60` | overrides | target speed for devScene=drive. |
| `devWeather` | dev | `off` | overrides | weather applied once at settle start (off = nothing; storm = the game's own debug storm trigger; fog = fog intensity held at 1; puddles = puddle size and wet ground held at 1, so puddles form at once) (needs devScene). |
| `devHour` | dev | `-1` | overrides | hour of day set once at settle start (-1 = leave it; 0-23; anything else is ignored) (needs devScene). |
| `devLightingReadCheck` | dev | `false` | overrides | diagnostic with lightingReadParallel; for 1 square in 16 the game thread asks the lighting library again after the workers and logs (first 10) any different answer. |
| `devEdgeBitsCheck` | dev | `false` | overrides | diagnostic, with separateEdgeCache: each answer separateEdgeBits would reuse is computed again, the game's result is used, and differences are counted in the log. |
| `devTexMipsGpuCheck` | dev | `false` | overrides | with texMipsGpu, the first three built chains are read back and compared with the CPU reference, plus or minus one per channel; the first worse difference switches texMipsGpu off and logs where. Diagnostic. |
| `devPhysicsStepLog` | dev | `false` | overrides | diagnostic for vehicleSmooth; writes one line per physics frame (time, frame length, steps, step rate) to Zomboid/pzbutter/physsteps.out, also with vehicleSmooth off. Default off. |
| `devChunkDump` | dev | `false` | overrides | diagnostic; once per world, 3 s after the chunk queue is empty, writes every loaded square's collision, path, sight and roof flags to Zomboid/pzbutter/chunkdump-p<parallel>w<workers>.out so two runs can be diffed. Off by default. |
| `devRecalcDeferCheck` | dev | `false` | overrides | diagnostic, changes nothing: while a map chunk joins, checks whether putting off the update of each square's neighbour links to the end would give the same links, and logs the count each minute. Slows chunk loading. |
| `devPairMemoCheck` | dev | `false` | overrides | diagnostic, changes nothing: while a map chunk joins, computes every pair as the game does and logs how many of the pairs handoffPairMemo would have skipped gave different results. Slows chunk loading. |
| `devWriterCensus` | dev | `false` | overrides | diagnostic, changes nothing: counts every call of the listed methods that write the entity-update fields the static audit could not clear, split into frame-worker threads and the rest; the table is written to pzbutter/writer-census.txt every 30 seconds and at exit. Slows the game a little; for entityUpdateParallel audits only. |
| `devBorderBitsCheck` | dev | `false` | overrides | diagnostic, changes nothing: at a map chunk join the game computes every edge pair as usual and the log counts the pairs whose results differ from the ones handoffBorderBits would have used. |
| `devTlOrderCheck` | dev | `false` | overrides | diagnostic with translucentOrderCache; every mask-built order also recomputes the stock merge and sort and logs (first 10) any difference. |
| `devLuaOpCensus` | dev | `false` | overrides | diagnostic, slows all Lua; counts the Lua instructions run and the pairs that stand next to each other, into <Zomboid>/pzbutter/luaops.txt (rewritten every 67 million instructions and at exit). |
| `devGlStateCheck` | dev | `false` | overrides | diagnostic with weatherNoGlGet; each read also asks the driver and the first 10 disagreements are logged and counted. |
| `devOcclusionCountCheck` | dev | `false` | overrides | diagnostic with occlusionCountParallel; each batch count is made again in the stock place and compared, the first 10 differences are logged. |
| `devRagdollGateCheck` | dev | `false` | overrides | diagnostic with ragdollGate; the gate does not answer early, the stock body runs and each answer is checked against the gate's premise (true while no ragdoll controller is held), the first 10 differences are logged. |
| `devLookupMemoCheck` | dev | `false` | overrides | diagnostic with lookupMemo; each memo hit on the clothing guid/path tables is compared with the table's own answer, the first 10 differences are logged. |
| `devEntityUpdateCheck` | dev | `false` | overrides | diagnostic with entityUpdateParallel; after each batch joins, every queued zombie is checked against what it was at dispatch (it moved no further than one square per unit of the bucket multiplier, it is not queued twice); the first 10 violations are logged and one summary line a minute. |
| `devEntityUpdateTime` | dev | `false` | overrides | diagnostic with entityUpdateParallel; times the game thread in the zombie fork-join and in the deferred replay, and sums the workers' step time, so the batch's cost can be compared with the work it moved (C-204). The totals are in the entityUpdateParallel status line. |
| `devSchedCheck` | dev | `false` | overrides | diagnostic for schedulerClassifyParallel; recomputes every object's level on the game thread and counts the differences (the status line shows them; 0 expected). Off by default. |
| `devSchedFillCheck` | dev | `false` | overrides | diagnostic for schedulerFillParallel; compares every update bucket list with a serial fill of the same levels (0 expected). Off by default. |
| `devLosCheck` | dev | `false` | overrides | diagnostic for playerLosParallel; asks the stock lighting question as well and counts answers that differ (0 expected). Off by default. |
| `devSepCheck` | dev | `false` | overrides | diagnostic for separateParallel; scans again on the game thread at each replay and counts the lists that differ. Off by default. |
| `devPostupdateCheck` | dev | `false` | overrides | diagnostic for postupdateParallel; each worker-moved zombie also runs the stock movement at its turn and the fields are compared (differences are counted in the log). Off by default. |
| `devActionEvalCheck` | dev | `false` | overrides | diagnostic for actionEvalParallel; the game thread evaluates every queued zombie's transitions as stock as well and the results are compared (differences are counted in the log). Off by default. |
| `devWind` | dev | `off` | overrides | wind applied once at settle start (off = nothing; calm = wind intensity 0 held by the admin override; windy = intensity 0.5) (needs devScene). |
| `devViewpoint` | dev | `false` | overrides | switches into Viewpoint's first-person view at settle start (needs devScene and the Viewpoint mod). |
| `devStates` | dev | `false` | overrides | swaps hunger, thirst, stress, wetness and other character stats between low and high every 2 s (needs devScene). |
| `devTeleport` | dev | `off` | overrides | the player is moved once at settle start to x,y,z world coordinates (off = nothing; for example 10600,9400,0) (needs devScene). |
| `devWounds` | dev | `off` | overrides | the player gets a scratch or a cut on the first n body parts (1 to 15) once at settle start, so injury windows have wounds to draw (off = nothing) (needs devScene). |
| `devTexCompressGpuCheck` | dev | `false` | overrides | with texCompressGpu, the first 32 levels are read back and compared with the worker encoder's blocks; the first difference switches the GPU encoder off and logs where. Diagnostic. |
| `devCompositeCensus` | dev | `false` | overrides | diagnostic, changes nothing: counts how often a zombie clothing texture blend repeats an earlier one exactly, and how many hold a random value, in the log. |
<!-- keys:end -->
