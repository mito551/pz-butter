# Butter Smooth Frames settings

Back to the [README](README.md).

The mod creates `~/Zomboid/PZButter.properties` on first start and reads it once at game start. The master switch `enabled` is on by default. Each feature has its own default, chosen from measured gain and risk; each key is described in the file itself. At every start the file is brought up to date: new keys appear with their comments, your values are kept, and keys the mod no longer uses are kept at the end. The first such update saves the old file as `PZButter.properties.bak`.

| Key | What it does |
|---|---|
| `enabled` | Master switch. While it is `false`, the mod does nothing and the game runs stock. |
| `defaultsRev` | Written by PZ Butter; do not edit. Lets a changed default reach an existing file once. |
| `frameLog` | Writes one line per frame to `~/Zomboid/pzbutter/frames.out`. |
| `uiTiming` | Diagnostic: once a minute, the UI's time per frame and the 15 slowest windows to the console (and `~/Zomboid/pzbutter/ui.out` with `frameLog`). |
| `uiCensus` | Diagnostic, needs `uiTiming`: per window, what each render reads and calls, and how often it read the same values as its previous render (stable fraction and stable ms/s), and the same for the panels inside each window (reusable ms/s). Printed with the `uiTiming` report. |
| `uiRetained` | A window that read nothing new since its last frame is drawn from its recorded draw list instead of running its Lua again. Off by default. Needs `uiVerify`. |
| `uiRetainedChildren` | Every panel inside a window gets its own record, so a window that has to run its Lua again still reuses the panels in it that did not change, and a clean window calls its panels instead of redrawing them. Off by default. Works with `uiRetained` or `uiRetainCheck`. A window with a Java-drawn child (text box, map, button) still runs its own Lua each time; that child's own panels are reused. |
| `uiVerify` | Before `uiRetained` reuses a window it checks everything the window read: Lua fields, Java answers, item icons, its place and size, and its children. Lua upvalues (module `local`s) are outside its view: a window that reads only upvalues can replay stale state, so leave `uiRetained` off for such mods. On by default; `uiRetained` stays off without it. |
| `uiRetainedMods` | On by default. With `false`, only the game's own windows are reused; windows from mods always run. Used with `modProfile=custom`; the other profiles set it. |
| `uiRetainExclude` | Windows that always run live, by Java class name or Lua `Type`, comma separated. Default `ObjectTooltip,ISToolTip,ISToolTipInv`. |
| `uiRetainCheck` | Diagnostic: never reuses a window, but compares each draw list it would have reused with the live one and logs the first differences per window. |
| `luaWorkerGate` | Lua that Butter Smooth Frames's frame workers reach waits its turn and runs as the game thread, so the game's single Lua stack is never used by two threads. Needed by the zombie and entity updates on workers (a later version); until then it changes nothing. Off by default. |
| `luaFileWriteThrottle` | Changes when mod files reach the disk. A heartbeat, pulse, ping or temp-log file a mod opens again within 2 s, or any file it rewrites within 0.5 s, is kept in memory and written once the time is up (one disk write instead of up to 120 a second). The last content always reaches the disk, and a mod that reads the file back gets the latest content first. Off by default. |
| `logDedupe` | Changes the log. A line printed again within 3 s is dropped; every 3 s one summary line says how often it repeated. Lines with values filled in by the game are never dropped. Off by default. |
| `quietLog` | Changes the log. Vanilla lines the game already worked around (a font falls back to its image, a name is sanitised, a helper bone is ignored, a vehicle script part spec is skipped, a duplicate item id) are left out. Other lines print like before. Off by default. |
| `errorBoxOff` | The red on-screen ERROR counter box is not drawn; errors still go to the log. Off by default. |
| `modProfile` | `custom` (default) uses `modCompat` and `uiRetainedMods` as written. `performance` sets `modCompat=report` and `uiRetainedMods=true`; `compatibility` sets `modCompat=auto` and `uiRetainedMods=false`, whatever those two lines say. |
| `modCompat` | Other Java mods that patch a game method Butter Smooth Frames replaces, or that replace a method Butter Smooth Frames patches. `off` (default); `report` lists them in the console at start; `auto` also switches those Butter Smooth Frames features off. Only exact class names are compared (a patch written with a class pattern is not seen), and a pair is listed even when the Butter Smooth Frames feature behind it is already off. |
| `soundTickHz` | `0` is stock. `60` refreshes ambience and zombie sound parameters at 60 Hz. |
| `emitterIdleSkip` | A silent zombie skips its sound parameters and emitter ticks. |
| `worldSoundCleanupFast` | World sounds are cleaned up with fewer chunk scans per frame. The same sounds are heard. |
| `hearingHoist` | Zombies pick the loudest sound they hear with less repeated work. The same sound is picked. |
| `worldSoundFast` | Fish scaring is worked out once per game minute for each sound position, so repeated sounds cost less. |
| `soundZoneCache` | Ambient zone sound levels are reused while you stay on one square, so the zone lookup costs less each frame. |
| `electricityLevelRange` | The power check scans only the height range of loaded chunks, so the same result comes back with less work. |
| `fliesToggleFix` | Moving between chunks next to an unchanged corpse pile no longer redraws that chunk, which removes a hitch. |
| `fmodNullHandleFix` | When FMOD is out of event slots, the emitter sound is dropped instead of crashing the game. |
| `corpseFliesCap` | Flies around corpse piles are counted up to 12, which also lowers corpse sickness next to piles above 12. |
| `audioLimiter` | Changes what you hear: loud peaks are held under the ceiling, using FMOD's own limiter on the master output. |
| `audioLimiterCeilingDb` | The highest level the limiter lets through, in dB (-12 to 0; default -2). |
| `audioLimiterStereoFold` | With a stereo output, the limiter works on the stereo mix. Only acts together with `audioLimiter`. |
| `occlusionSkipLightingOnly` | The wall occlusion grid is rebuilt only when something other than light changed. Light updates cost less. |
| `lightInfoOncePerFrame` | A clean square's light is read once per lighting update, so the light lookups cost less. |
| `lightSwitchCheckFrames` | `0` is stock. `15` lets a light switch reuse its power answer for 15 frames (0.25 s at 60 fps). |
| `lightingFps` | `0` leaves the game's lighting rate. `1` to `120` sets the lighting thread's rate; it changes lighting smoothness, not main-frame time. |
| `lightingSyncPark` | `false` is stock. `true` parks the lighting thread to its next update instead of yield-spinning. |
| `corePlacement` | `false` by default. When `true` and the CPU is hybrid, the game, render and lighting threads and Butter Smooth Frames's frame workers restrict themselves to the performance cores. `off (not hybrid)` when the CPU is not hybrid. On Linux, threads the game starts after the pin inherit the placement. Linux and Windows only; untested on hybrid hardware. |
| `gpuPstate` | `false` by default. AMD GPUs on Linux only. When the sysfs files are writable, a daemon thread keeps the GPU clock at a steady level from each frame's GPU time. Needs a udev rule making the sysfs attributes writable (untested here): `ACTION=="add", SUBSYSTEM=="drm", KERNEL=="card[0-9]", DRIVERS=="amdgpu", RUN+="/bin/chgrp video /sys/%p/device/pp_dpm_sclk /sys/%p/device/power_dpm_force_performance_level", RUN+="/bin/chmod g+w /sys/%p/device/pp_dpm_sclk /sys/%p/device/power_dpm_force_performance_level"`. The first amdgpu card found is used. Restores the original level on shutdown; after a hard crash run `echo auto | sudo tee .../power_dpm_force_performance_level`. Only starts when the original level is `auto`. Untested here (NVIDIA machine). |
| `workerQosMac` | `off` by default. macOS only: sets the calling frame worker's QoS class with `pthread_set_qos_class_self_np` at the start of `run` (`user-interactive`, `user-initiated`, `utility`). Does nothing on Linux and Windows. |
| `gridStackInterval` | `0` is stock. `8` runs the buildings-in-front scan every 8 frames while you stay put. |
| `roofHideDebounceFrames` | `0` is stock. `8` holds a carport roof's hide or show for 8 frames, so it doesn't flicker. |
| `cutawayInvalidateChanged` | Only chunks where a wall's cutaway actually changed are redrawn. |
| `cutawayVisitPrefilter` | Walls that cannot cut away are skipped before the cutaway walk, so it costs less. |
| `cutawayRadius` | `0` is stock. `6` limits cutaway wall checks to chunks near you; only far zoomed-out views change. |
| `cutawayFast` | Clean chunks reuse their stored cutaway occluder masks instead of testing every square again. |
| `rainSplashesFast` | Rain splashes start with fewer random-number calls. The same odds. |
| `rainTiles` | Rain and snow are packed once per frame instead of once per screen cell. The look is the same. |
| `weatherMaskIdleSkip` | With no clouds, fog or precipitation active (and none fading out), the weather mask is not drawn. |
| `puddleEarlyZ` | Hidden puddles are rejected before the costly shader. The look is the same. |
| `fogEarlyZ` | Hidden fog is rejected before the costly shader. The look is the same. |
| `treesInChunkTexture` | Trees that are not fading or cut away are drawn into the chunk textures instead of every frame (the game has this built in, switched off). Off by default; a large tree near a chunk edge may be clipped. |
| `driveTreeCutaway` | On by default. `true` is the game's own rule: while driving, every tree near the car turns see-through. `false` uses Build 42.20's rule: only trees between you and the camera. |
| `treeBakeMaxChunksPerSec` | `0` is off. With `treesInChunkTexture`, while more new chunk textures than this arrive a second (driving), their trees stay per frame; they are drawn in once arrivals slow down. |
| `edgeTestFast` | The wall, window and door "is the way blocked" test is written out directly. The same answers with less work per zombie. |
| `translucentTilesInChunkTexture` | Fences, railings, signs and wall decorations are drawn into the chunk textures instead of every frame. Windows, curtains, glass and lit fixtures stay per frame. |
| `glassTilesPerFrame` | With `translucentTilesInChunkTexture`, glass tiles stay per frame, so characters behind them stay visible. On by default. |
| `translucentLightsPerFrame` | With `translucentTilesInChunkTexture`, lit fixtures stay per frame. On by default. |
| `bloodFadeFix` | Blood pushed out of a chunk's 1,000 splats disappears at the chunk's next redraw instead of fading over hundreds of redraws. |
| `bakeMipLevels` | `0` is the game's way (every detail level). `3` keeps three levels (the full one and two smaller) after each chunk redraw, enough for the widest zoom. |
| `zoomEaseMs` | `0` is the game's fixed zoom step per frame. `300` makes a mouse-wheel zoom take 300 ms on a smooth curve at any frame rate. |
| `zoomEase` | The zoom curve as a cubic Bézier `x1,y1,x2,y2`. Default `0.25,0.1,0.25,1.0` (CSS "ease"). Only with `zoomEaseMs`. |
| `bakeScheduler` | Chunk texture redraws (cutaways, light, blood, redraws) are spread over frames under the budgets below; a waiting texture keeps its last picture. New chunks and object changes never wait. Off by default. |
| `bakeFrameBudget` | With `bakeScheduler`: the most redraws that may wait their turn in one frame. Overdue ones always go. Default `8`. |
| `bakeBudgetAdaptive` | With `bakeScheduler`: the budget halves after a frame over 90 % of the frame cap's time and grows by one under 60 %. |
| `idleBakeBoost` | While the player stands still and bakes wait: the frame's bake budget grows by a few pairs until the waits stop, the player acts, or 45 s pass (then a 30 s rest). Off by default. |
| `occlusionGrantedOnly` | With `bakeScheduler`: the hidden-behind-buildings check ignores textures that wait this frame. |
| `rebakeBudget` | With `bakeScheduler`: cutaway, tree and redraw redraws a frame. `0`: only `bakeFrameBudget` limits them. Default `4`. |
| `rebakeMaxFrames` | With `bakeScheduler`: the longest a cutaway, tree or redraw redraw waits, in frames. Default `3`. |
| `lightingRebakeBudget` | With `bakeScheduler`: light-only redraws a frame. `0`: only `bakeFrameBudget` limits them. Default `8`. |
| `lightingRebakeMaxFrames` | With `bakeScheduler`: the longest a light-only or blood redraw waits, in frames. Default `30`. |
| `lightingRebakeMs` | With `bakeScheduler`: the shortest time between two light-only redraws of one texture. `0`: no limit. Default `250`. |
| `lightingStrongDelta` | With `bakeScheduler`: a texture where a square's light moved this much (0-255) since it was drawn goes first, like a torch beam. Default `6`. |
| `lightingStrongBudget` | With `bakeScheduler`: strong-light redraws a frame. `0`: only `bakeFrameBudget` limits them. Default `8`. |
| `lightingStrongFrameMs` | With `bakeScheduler`: a frame step longer than this halves the next frame's strong-light redraws. Default `9`. |
| `lightingGlobalDeltaPct` | With `bakeScheduler`: a light change across most of the screen above this % (a flash, a fast dusk) is spread like a slow one. `0`: off. Default `2`. |
| `bloodRebakeCoalesceMs` | With `bakeScheduler`: a texture whose only change is new blood waits this long, so several splats share one redraw. `0`: at once. Default `250`. |
| `zeroFacingFix` | A character asked to face a zero-length direction keeps its facing, instead of the game stopping with "Forward Direction cannot be zero length vector". Only the calls the game would have stopped on change. Off by default. |
| `gloveBoxFix` | A vehicle whose GloveBox part has no item container no longer throws when adding a key. Off by default. |
| `vehicleAnimIdleSkip` | Parked car parts skip unchanged animation updates. Off by default. |
| `chunkHandoffDivisor` | Caps how many streamed chunks join per frame while driving (0 = off). Try 8. |
| `chunkHandoffFrameBudgetUs` | Microsecond budget for joining streamed chunks per frame (0 = off). Try 1500. |
| `handoffRecalcFast` | A joining chunk's squares recompute their properties once per join instead of on every neighbour pass (the same result as the game's; in testing it skipped 93 % of those recalculations). On by default. |
| `driveLookSmooth` | Above the frame cap the game assumes, the camera's look-ahead (driving, aiming, panning) moves by elapsed time instead of a fixed step per frame. Models, trees, shadows and overlays follow it in fractional pixels; the ground still moves in whole pixels. Off by default. |
| `cameraScreenPixels` | Zoomed in, models, trees, shadows and overlays follow the camera's look-ahead in whole screen pixels instead of whole offscreen pixels (smaller steps); the ground keeps offscreen pixels. Off by default. |
| `frameClockSmooth` | Changes simulation timing. Each frame's simulated time is a whole number of display-refresh periods (with vsync) or frame-cap periods, and the remainder carries into the next frame, so the game neither runs fast nor slow, but frame-time jitter no longer becomes uneven movement steps. No grid without a cap or vsync; without vsync it acts only while the game holds its cap (below it the game's own step is kept). Off by default: it changes simulation timing and nobody has judged the motion in game yet. |
| `wake` | The chunk streamer wakes when a chunk job is queued instead of sleeping through it (in testing, a queued chunk waited 4 ms on average instead of 61 ms). Needs the signed preload start; without it the game's sleep runs. On by default. |
| `streamTiming` | Records chunk streamer add-to-pickup latency once a minute (diagnostic). Off by default. |
| `driveTrace` | Writes a per-frame CSV of car, player and camera values while driving (diagnostic). Off by default. |
| `hotsaveIntervalSec` | Hot-save interval in seconds (0 = stock 1 s; 30 = 30 s). A crash can lose at least that many seconds of the world, and several times that when many chunks changed (the game writes at most about 10 chunks per hot save). Saving and quitting always write everything. |
| `numberZombiesBlended` | How many of the most relevant zombies get blended animations. `0` keeps the game's 20; `1` to `64`. Fewer looks stiffer and costs less. |
| `zombieLodFixed3d` | Changes the simulation. At most this many zombies are drawn as 3D models; the rest are flat sprites and, like the game's own zombies past 510, update less often. `0` keeps the game's 510; `50` to `510`, never below `numberZombiesBlended`. |
| `zombieModelAddBudgetUs` | Changes the simulation for a few frames. Microseconds a frame for zombies getting their 3D model; past it the next ones stay sprites (and update less often) one frame longer. At least one gets its model each frame. `0`: no limit, as the game. |
| `zombieSimLodTiles` | Changes the simulation. Zombies and animals farther than this many tiles from every player update every other frame (and every 4th, 8th with more steps), one step nearer than the game's own 30, 60 and 80 tiles. `0`: off. |
| `zombieSimLodSteps` | With `zombieSimLodTiles`: extra steps, each at twice the previous distance (`1` to `3`). Default `1`. |
| `playerLosFast` | The player's sight pass checks "have I seen this one before" with a set instead of searching a list of every zombie seen recently (millions of checks a frame in a big horde). The same answers. A Java or Lua mod that kept the player's old list from before the swap would see a list that no longer changes. Off by default. |
| `zombieCullSortFast` | The sort that picks which zombies get 3D models works each zombie's score out once instead of twice per comparison. The same order. Off by default. |
| `statsNoBox` | Character stat reads skip a throwaway object per read. The same values. Off by default. |
| `zombieFovAwareness` | A zombie's sight test rejects targets outside a 90 degree cone around its facing. Changes which zombies notice the player, so it is off by default. |
| `zombieVocalSet` | The vocal manager tracks its emitters in a working set and updates only those, not the whole list. Off by default. |
| `indexedHotLoops` | The named hot loops (a state machine's update tier, meta-chunk zone lookups, stencil square tests) iterate arrays and lists with an index instead of a stream or iterator. The same answers, no throwaway objects. Off by default. |
| `modReadAhead` | While the join scans the mods, spare daemon threads read (and discard) the four media subtrees the animation checksum and script load will read, so the OS file cache is warm when the game reads them for real. Stops at 1.5 GB read. Off by default. |
| `modFloorPackCompress` | With the texture-compression option on, mod floor packs (.floor) keep their compression bit and upload BC3 (texCompress does the encoding), not raw RGBA. Boot time rises while the pages compress. Off by default. |
| `windowPump` | Windows only. While the game thread holds a frame for 300 ms during the join, a background thread pumps the window's message queue so the window does not turn "Not Responding"; ignores close requests during the hold, stops after 6 minutes. Windows untested; Linux and macOS do nothing. Off by default. |
| `luaGcNoop` | A mod's `collectgarbage()` no longer forces a full collection. Off by default. |
| `entityTiming` | Diagnostic. Once a minute the console gets the time per frame of the zombie update phases (sorting into update tiers, update, movement and animation, 3D model picking, the player's sight pass) and the zombie count (the phases overlap: the sight pass runs inside the update and movement phases, so do not add the columns up); with `frameLog`, one line per frame in `Zomboid/pzbutter/entity.out`. Off by default. |
| `skipIdChecks` | The building and room ID consistency walks the game runs on every continued save run only in debug; outside debug their findings only went to the debug log. Off by default. |
| `noLoadFade` | Changes what you see: no 350 ms fade to black between the finished load and the first game frame. Not on the first new game of a session. Off by default. |
| `shaderCache` | A model whose shader is already built takes it without a render-thread round trip. In testing it removed about 20 s of waits from the loading thread, but the load was no shorter: it then waited for clothing and animation assets instead. Off by default. |
| `nullModelGuard` | A model slot whose model is not loaded yet (a freshly spawned NPC) is skipped for one render pass instead of stopping the render loop and killing the character's 3D view for the session. On by default. |
| `lotReadFast` | Lot files' integers are read from the file buffer already in memory instead of one `read()` call per byte; same values, same position, fewer calls. Off by default until an in-game world-load timing says it pays. |
| `qualityGovernor` | When the frame rate is under `qualityTargetFps`, blood decals, puddles, skybox and reflections step down a tier at a time, and come back when the frames are fast again. The player's own settings are restored exactly at the main menu, on exit, and after a crash. While Viewpoint is active only blood decals change. Off by default: it changes how the game looks. |
| `qualityTargetFps` | The frame rate the governor aims for, 30-144. The display's refresh rate and the game's own cap lower the budget. 60 by default. |
| `qualityScaleBlood` | Whether the governor also reduces blood decals. Off leaves them at the player's setting. On by default. |
| `doorToggleNpeGuard` | A zombie opening or closing a door no longer logs an NPE (isLocalPlayer on a null player) after the door's state is already toggled and synced. On by default. |
| `loaderCpuFixes` | Vehicle zones are de-duplicated in one pass (debug string built only when vehicle debug is on). With vehicle debug output on, the duplicate-zone lines are the same but name Butter Smooth Frames as their caller. In testing it removed about 3 s of the loading thread's work (the load itself was bounded by asset loading). On by default. |
| `scriptParserFast` | Large script files have their comments stripped in linear time, with the same result (the game's 6.4 MB `tileGeometry.txt`: 1.2 s to about 0.03 s at boot). Small files keep the game's own code. In testing, boot was about 2 s shorter. On by default. |
| `textureBufferMb` | During the world load: decoded texture data that may wait for upload before the decoders pause, in MB (0 = stock 50). Default `-1`: 256 where `fileThreads` auto widens the pool, else stock. Together with the next two, the world load fell from about 54 s to 45 s on a 12-core PC (each alone, to about 50 s); peak memory during the load is about 200 MB higher. In play all three are stock. |
| `fileThreads` | During the world load: width of the file thread pool (0 = stock: 4, or 2 on 4 cores or fewer). Default `-1`: cores minus 4, at most 8, never below stock (machines with 8 cores or fewer keep stock). |
| `fileInflight` | During the world load: file tasks in flight at once (0 = stock 16). Default `-1`: 64 where `fileThreads` auto widens the pool, else stock. Needs the preload start (one restart after a change); the console line `filePipeline` says whether the rewrite is active. |
| `modWatchAsync` | The game watches every installed mod's media folders for changes and walks them all on the game thread at boot. With this key the walk and the watch registration run on a background thread: the watches are the same, complete a few seconds later (a mod file changed in that time goes unnoticed). In testing with 364 workshop items (49,507 folders), boot fell from about 54 s to 38 s. On by default. |
| `texCompress` | With the game's texture compression on, the driver compresses every texture on the render thread while the world loads. Butter Smooth Frames encodes them (BC3/DXT5) on the file-loading threads instead and uploads the ready blocks; any texture that does not match exactly is left to the driver. It acts only with the game's texture compression on, and only where the driver itself would store the textures as S3TC (checked once at start with one small texture; a driver that keeps them uncompressed gets no change). Needs the preload start (one restart after a change); the console line `texCompress` says whether it acted. In testing (RTX 3080), the world load fell from about 45 s to about 40 s, and the textures looked the same in a side-by-side check. On by default. |
| `ecsLookupFast` | The game looks up a component's class root with a superclass walk on every component access; this remembers the answer per class. Off by default: a microbenchmark (2026-11-13) found it only about 10 % faster than the stock walk (3.87 ns against 4.29 ns), under the 20 % bar. Needs a restart. |
| `profilerThreadMemo` | The game thread's profiler instance is remembered instead of looked up in a thread-local on every call. Off by default until measured. Needs a restart. |
| `puddleDepthFast` | Puddle vertices get their depth without thread-local lookups. The same values, about 17 % less time per square in the microbenchmark (2026-11-19). On by default. Needs a restart. |
| `squareDefer` | Other mods' square and chunk handlers run a little later, nearest chunk first, under a small per-frame budget, so a fast drive does not turn a run of fresh chunks into one long tick. The squares still run, just spread over the next few frames. Off by default. With Let Me Drive! enabled it stays off: that mod smooths the same handlers itself. |
| `squareDeferBudgetMs` | The most time per frame the deferred handlers may take, 1-8 ms. The drain lowers it by itself while the frames are slow. 4 ms by default. |
| `squareDeferMinFps` | The frame rate the drain may work down to, 0-244. 0 follows the game's own frame cap. |
| `squareDeferOnFoot` | Also defer the handlers while on foot. Off runs them as they arrive when the player is not driving. On by default. |
| `squareDeferTiming` | A line a minute with the deferred squares, the drain and the stalls. Off by default. |
| `sleepCheckMemo` | "All players asleep" is worked out once per frame instead of on every call. Off by default until measured. Needs a restart. |
| `frameThreads` | Width of Butter Smooth Frames's frame worker pool for the zombie update on workers. Needs `luaWorkerGate`, and one restart after it changes. `0` or `1`: no pool, no class changes. Max `32`. Nothing uses the pool yet in this version. Off by default (`0`). |
| `animBonesParallel` | The zombies' bone math runs on the frame workers at the end of the post-update loop instead of on the game thread inside it. Needs `luaWorkerGate`, `frameThreads` of 2 or more, and a restart. Off by default. |
| `zombieAnimDistantSkip` | Zombies farther than `zombieAnimDistantTiles` tiles from every player refill their bone matrices on one of every `zombieAnimDistantEvery` of their own updates (staggered, so it also holds for zombies the game already updates less often). Movement, events and the animation clock stay stock: a skipped update still runs the game's own movement-only track update. A busy zombie always refills: fighting, on the floor, grappled, in a vehicle, aimed at, holding or carrying items, or with a model that just came back into view. Changes what you see. Off by default until the in-game check. |
| `zombieAnimDistantTiles` | Distance for `zombieAnimDistantSkip` (`50`). |
| `zombieAnimDistantEvery` | Cadence for `zombieAnimDistantSkip` (`4`). |
| `zombieBoneSkipOffscreen` | With one local player (split screen: off), zombies off screen refill their bone matrices on one of every `zombieBoneSkipOffscreenEvery` of their own updates, with the same rules as `zombieAnimDistantSkip`. The game already skips this work for most off-screen zombies; the in-game check decides whether enough are left to keep it. Off by default. |
| `zombieBoneSkipOffscreenEvery` | Cadence for `zombieBoneSkipOffscreen` (`8`). |
| `persistentVbo` | The sprite and puddle buffers keep storage that stays mapped (OpenGL 4.4 or `GL_ARB_buffer_storage`) instead of asking the driver for new storage and a mapping every 64 KB of sprites. Off by default; stays off by itself on older drivers. |
| `persistentVboSlots` | With `persistentVbo`: storages per buffer, used in turn (`1` to `8`, default `4`; fewer when the buffers would pass 64 MB). |
| `persistentVboFrameSync` | With `persistentVbo`: one fence per frame decides when a storage may be written again, and a storage from 8 frames ago is reused without asking. `false`: one fence per batch. Default `true`. |
| `vboBatchKb` | Batch size, in KB, of the game's drawer for lines, shapes, the world map, fog and rain (`0` keeps the game's 4 KB; `8` to `1792`). Bigger batches mean fewer uploads and draw calls. |
| `vboSizeClasses` | Covers VRAM Steady. That drawer's uploads go into storage of a few fixed sizes (`orphan` re-specifies the same size, `subdata` only grows) instead of new storage of the exact size each time. Video memory then stays level instead of climbing and dropping. `off` by default; it switches itself off for the session if uploads take over 250 ms a second. Use this or VRAM Steady, not both. |
| `vboSizeClassMinKb` | With `vboSizeClasses`: the smallest storage size in KB (default `64`). |
| `smartTextureRelease` | Covers Character Texture VRAM Leak Fix. When a character's or item's combined texture is rebuilt (blood, dirt, clothes), the old one goes back to the game's texture pool instead of staying in video memory until the model is removed. Never gives a texture back twice. Off by default. Use this or that mod, not both. |
| `bakeNoSync` | Texture and framebuffer names come from a pool, and framebuffer checks, uniform locations and "which shader is active" are answered from Butter Smooth Frames's own records instead of asking the driver. Each such question makes a threaded driver finish all queued work first. Off by default. |
| `bakeNoSyncCheck` | Diagnostic for `bakeNoSync`: every 256th answer is checked against the driver and up to five mismatches go to the console. Off by default. |
| `spriteDrawReuse` | The render state keeps the sprite draw objects it releases so the next sprites reuse them instead of allocating new ones. The reused objects keep their fields from the last use; watch the in-game checks before enabling. Off by default. |
| `fboChunkMisc` | Contains checks on the square's object lists scan directly instead of paying a callback per element. Off by default. |
| `viewpointPartsSum` | Diagnostic for the Viewpoint mod. Once a minute, its 12 main-thread render parts (average and worst ms per frame) go to the console, and the lights part is split into its seven calls (lamps, floor plans, torches, headlights, flames, blood, daylight). Off by default. |
| `lightVisionOnce` | The lighting pass asks every square's line-of-sight answer once per chunk update instead of asking the same squares and directions again through each diagonal check. Off by default. |
| `bakeBudgetGpu` | With `bakeBudgetAdaptive`: the bake budget also counts the GPU's time for the frame, from GPU timestamps read three frames later. It never waits for the GPU. Off by default. |
| `gpuStats` | Diagnostic. Once a minute the console gets what the Plan 9 keys did: mappings saved, storage waits, uploads and storage changes, textures given back, names from the pool, answers from the records, GPU time per frame. With `frameLog`, the same as one line a minute in `Zomboid/pzbutter/gpu.out`. Off by default. |
| `glCounters` | Diagnostic. Counts what the game asks the GL driver to do each frame (draw calls, vertices, program switches, texture binds, uniform calls, buffer uploads, redundant state calls) in per-thread-free counters published at each swap; the minute line `gl:` prints them. Adds one flag read per GL entry point when on; no GL call is skipped or changed. |
| `patchTable` | Diagnostic. Prints one line per PZ Butter patch target at startup: `patch: <class>.<method> \| <mode> \| <owner keys> \| <state>`, state `on`, `off`, `yielded` (modCompat switched the owner key off) or `foreign` (another jar replaces the same method). The count line `patches: ...` always prints. |
| `telemetryBoundPct` | Default 90. The telemetry minute calls the game main-, render- or GPU-bound when that stage takes at least this percent of the frame interval. |
| `telemetryFreePct` | Default 70. A stage counts as free, so the frame is limited by the cap or vsync, when it takes less than this percent of the frame interval. |
| `gcPauseStream` | Diagnostic. Prints `gc pause start_ms=<epoch> end_ms=<epoch> duration_ms=<d> gc_id=<id> name=<name>` for every garbage collector pause of 25 ms or more, from a JFR stream (needs `jdk.jfr` in the Java runtime; prints `gc pause stream off: <reason>` and stops otherwise). |
| `telemetryLevel` | Diagnostic. `off`, `light`, `full` or `deep`. Once a minute one console line and a row of `telemetry.csv` say whether the game is main-, render-, GPU-bound, frame-limited or mixed, the frame time percentiles, what each thread allocated, what the garbage collector did and the host memory. `light` also switches `glCounters` on; `full` adds per-segment GPU time, per-thread CPU and the GC pause stream; `deep` adds what the spike and handler diagnostics register. |
| `limiterSleep` | The frame limiter sleeps until 0.2 ms before the frame instead of spinning. On by default. |
| `lowerCpuMode` | Sleeps after each main, lighting and render pass while the window is behind or the game is paused: 1 = paused or behind, 2 = paused and behind, 3 = always (frame cap by sleeping), 4 = never. Off by default. |
| `renderIdleWait` | The render thread waits for the next frame instead of spinning. Off by default. |
| `presentPacing` | Hold each swap to a steady time after the game moment it shows (`auto` with VRR, `off`, `on`). Off by default. |
| `presentPacingMaxPct` | With `presentPacing`: the longest hold, as a percentage of a frame (default `100`). |
| `presentPacingMarginPct` | With `presentPacing`: a margin added to the hold (default `0`). |
| `vrr` | Variable refresh rate (`auto` detects it from the display driver; `off`/`on` force it). Off by default. |
| `vrrCap` | With VRR: uncapped, or above the panel maximum cap at refresh minus refresh squared over 3600. `false` by default. |
| `borderlessFullscreen` | Make the borderless window a fullscreen window at the desktop mode (`auto` with VRR). Off by default. |
| `vsyncAdaptive` | Use swap interval -1, so a late frame tears instead of waiting a refresh. On by default. |
| `gpuMaxFrames` | At most this many frames queued for the GPU (`0` = off). Acts only when the GPU falls behind (default `2`). |
| `reflexSleep` | Measure each frame's queue wait and start the next frame that much later. Off by default: it costs about 2.5 % fps in a horde (2026-11-12). |
| `reflexBoost` | Use NVIDIA's prefer-maximum-performance mode while in a world. Off by default. |
| `reflexCapFps` | With vsync: the frame cap (`0` = automatic, refresh minus refresh squared over 3600). |
| `vblankLock` | With vsync: start frames a measured time before vblank (X11 and NVIDIA only). Off by default. |
| `luaBudget` | The merged LuaBudget mod. Its rules stay in `Zomboid/LuaBudget.properties`; with no rules it has no effect. On by default. |
| `luaSkipEmpty` | Do not call Lua functions with an empty body (`function() end`). On by default. |
| `luaTiming` | Diagnostic. Once a minute, the ten slowest Lua event handlers go to the console, and to `lua.out` with `frameLog`. Off by default. |
| `luaAdvise` | Names Lua handlers over `luaAdviseMs` per second once per session, with advice only: nothing is throttled. Off by default. |
| `luaAdviseMs` | The threshold for `luaAdvise`, in ms per second (default `5`, range 1-100). |
| `luaBoundary` | Diagnostic at `telemetryLevel=deep`: counts every Java method Lua calls, and how often the same one is called twice in a frame (once a minute). Off by default. |
| `luaRawgetFast` | Lua table reads do one hash lookup instead of two. Measured slower than stock, so off by default. |
| `luaInternConstants` | Intern the string constants of loaded Lua, so table lookups match by identity first. On by default. |
| `uiTickStagger` | Run each window's ten-per-second Lua update in its own slot instead of all in one frame. On by default. |
| `uiLuaFast` | The inventory item list skips its second drawing pass when nothing is dragged. On by default. |
| `modOptionsFast` | While Lua (re)loads (game boot, and a save load that reloads Lua), `PZAPI.ModOptions.load` reads `ModOptions.ini` once instead of once per mod, about 2 s at boot by the profile. Every call still does what stock does (resets `OtherOptions`, re-applies the saved value of every registered option, keeps the lines of mods that are not installed), and a mod that replaces `load` itself wins. The wrapper is installed by a shared Lua file, which the game runs before any client file, so it is in place for every mod. The console shows `modOptions: N load calls, M ini reads, T ms` at the main menu and at game start (with the key off it only counts). Stock `load` is back at the main menu. Off by default until the in-game check. |
| `luaFastGlobals` | Lua calls such as `getGameTime()`, `getPlayer()`, `getCore()` and `GameTime.getInstance()` (the 27 singleton getters of the game's global table and 15 exposed classes whose whole body is a read of one static field) skip the game's reflective call path. They return the same objects as stock at every call, so a new `GameTime` after a save load is followed, and a mod that defines its own `getGameTime` keeps its own. A call with arguments goes to the stock function, and all calls do while `uiRetained` or `uiCensus` is on (they record the calls). Off by default until the in-game check. |
| `textWidthCache` | Keep measured text widths; context menus otherwise re-measure every option on every opening. On by default. |
| `mapStreetMemo` | Keep street lengths and names per view and language, and one index map per label sort. On by default. |
| `mapStreetCache` | Reuse the street-label layout while the map view is unchanged. On by default. |
| `mapVisitedFast` | Build the explored-area texture a row at a time. On by default. |
| `inputLatch` | Poll fresh input when the frame starts. On by default. |
| `keyboardFresh` | Read the keyboard from the poll this frame swapped in. On by default. |
| `frameStartGate` | Wait for the render thread before reading input. On by default. |
| `cursorLatch` | Move the cursor to the newest pointer position just before the frame is drawn. Off by default. |
| `aimHoldMs` | Right-button hold before aiming starts, in ms (default `150`; `0` aims at once). |

The options page (Plan 19): Options > Mods > "Butter Smooth Frames" offers this main table's boolean keys as tickboxes. A tickbox writes the settings file at once (`Settings.setFromUi` accepts only the canonical `true`/`false` — anything else is rejected, the old value stays, and the tickbox goes back to it) and applies at the next game start. The `ModOptions.ini` file the game saves for every mod is never read back for these values.

### Server and hosting (Plan 15)

These keys act only on a dedicated server or a game hosted from the menu; on a client they stay off with one console line.

| Key | What it does |
|---|---|
| `serverTickLog` | One line per server tick in `Zomboid/pzbutter/ticks.out`, in the same five columns as `frames.out`; once a minute a line gives p50, p99 and max. A tick over 100 ms also names its largest stage (net, Lua event or world). Off by default. |
| `serverLuaSample` | Diagnostic. A watchdog samples the server main thread when a tick runs long and writes `Zomboid/pzbutter/hitches.out`. Off by default. |
| `containerSendGuard` | Skips `sendAddItemToContainer` calls that have no character, parent object or world item to send to; the game returns without sending in exactly those cases. Every working call still goes through. On by default. |
| `processItemsMerge` | Adds a batch of 128 or more items to a cell's process list in one pass instead of scanning the list once per item; the same list and order. Never on a multiplayer client. Off by default. |
| `serverPrewarm` | First server tick loads the animation sets and action groups the first player, vehicle, zombie and every animal would load, and logs the extra heap. Off by default. |
| `serverCellSpread` | Spreads a cell's second-stage load (`RecalcAll2`) over server ticks inside a per-tick budget, at least one chunk per tick; keeps `isLoaded` false between slices so the half-done cell is invisible, keeps a 120 ms floor near a player. Off by default. |
| `serverNioPool` | Server: oversized network packets (>2048 bytes) come back around in a small pool of direct buffers instead of one allocation per packet (the game's own pool covers the common sizes). Off by default. |
| `serverClassPrewarm` | First server tick loads the game classes Butter Smooth Frames patches, so ZombieBuddy's weaving happens before the first join rather than during it. Off by default. |
| `hostZombieBuddy` | Carries a ZombieBuddy `-javaagent:` entry into the hosted server's child JVM, but only when that agent already runs a non-interactive policy (`deny-new` or `allow-all`); an untrusted headless child would otherwise wait on a console prompt. Off by default. |
| `hostJvmArgs` | Uses `Zomboid/PZButter-host.args` as an extra `@file` in the hosted server's child JVM, after the game's `-Xms/-Xmx`. The file is ignored unless it is at most 4 KB, ASCII and 16 lines of blanks, comments, a small `-Xms` or a plain `-Xlog` line. Off by default. |

### Lua handlers (Plan 17)

| Key | What it does |
|---|---|
| `handlerCensus` | Diagnostic and public API. Wraps `Events.<Name>.Add/.Remove` for per-tick and per-frame events, records each handler's function, source file, first line and registration count, then at `OnGameStart`/`OnGameBoot` assigns it to its mod folder and prints one overview line. Run-time registrations only bump a counter. On by default. |

### Multiplayer client (Plan 15)

These keys act only on a multiplayer client; on a server they stay off.

| Key | What it does |
|---|---|
| `vehicleEarlyParse` | `off`, `verify` or `on`. A full vehicle update can arrive before its chunk, in which case the game drops it and the car pops in later. `verify` keeps the bytes and compares the next answer without ever placing the car early; `on` also places it at the end of the client update and removes it before a different answer. Off by default. |
| `zombieDropItemsGuard` | A zombie's item drop no longer sends the PlayerDropHeldItems packet (its setData throws on a zombie, nothing was ever sent). Player drops keep working. On by default. |
| `kahluaPoolDoublePut` | A failed Lua-to-Java call no longer returns its argument object to the game's argument pool twice (the second put made two nested calls share one object and fail far from the real error). Same overload choice, calls, return values and errors. On by default. |
| `chatIconsRace` | Collecting the allowed chat icons reads an ordered snapshot of the shared texture table under a lock it shares with the table's writers, instead of scanning the live table while background loading changes it (which crashed a join). Icon coverage is unchanged, and icon names that only differ in case keep their stock winner. On by default. |
| `characterTexturePaths` | The smart-texture overlay entry points (blood, dirt, clothing patches) build their mask path strings once per body part, not once per call. Off by default. |
| `characterMaskLookup` | CharacterMask.Part count and fromInt answer from a table seeded once, instead of cloning the constants on every call. Off by default. |
| `modelPathCache` | `AnimatedModel.processModelFileName` and `PopTemplateManager.processModelFileName` answer each normalised model path from a cache keyed by the input string. Off by default. |
| `animTransformPool` | Matrix4f objects used for model and skin transform sizing come from a pool with an explicit owner, so a released transform is not allocated again. Off by default. |
| `bodyLocationOnce` | `getAllItemsForBodyLocation` (used by A-Life's creator) resolves the body-location string once per call instead of once per clothing item it checks. Order, comparisons and results are unchanged. Off by default. |
| `findItemOnce` | `ScriptManager.FindItem` returns after the lookup it makes before its module loop; the loop only repeats that same lookup (its bug), so a missing item costs one lookup instead of one per loaded module. Same items for every name. On by default. |
| `findItemKept` | Keeps each `FindItem` answer (an item, or nothing) per name until the game edits its script tables again, so repeated lookups for the same name read a cache. Off by default. |
| `findItemMiss` | A `FindItem` name that has no item is answered from a small memory cleared whenever the game reloads its scripts. Off by default. |
| `luaBreakpointSkip` | The Lua debug-breakpoint checks answer at once while no breakpoint is set anywhere; the debugger keeps working once one is. Off by default. |
| `kahluaTableAlloc` | Lua table constructors build tables whose backing store is pre-sized, so the usual first growth step is gone; iteration order is unchanged. Off by default. |
| `luaRequireIndex` | The Lua require list answers `contains` from a name hash rebuilt when a change of the list shows up in its size. Off by default. |
| `luaCallInvoker` | Java methods Lua has called 64 times run through a MethodHandle instead of reflection; the arguments, return values and the logged-throw behaviour stay the same. Off by default. |
| `translatorPlainText` | Translations with no percent sign and no arguments are returned as is; the formatter (and its allocation) only runs for texts that use it. Off by default. |
| `uiElementUpdateSkip` | An invisible UI element with no children runs no update tick of its own or of Lua (its children still update). Off by default. |
| `glBufferBindCache` | Ignored (dead code). The bind cache faulted the GPU with persistentVbo on (Xid 13, 2026-11-16) and measured about 12 % slower; it is parked until the bind it skips wrongly is found. |
| `skinnedUniformSkip` | The skinned-model shader setters skip an upload whose value has not changed since the last one on that shader. Off by default. |
| `uniformCache` | A 1f or 1i uniform that already holds the same value on the program skips its upload; binding a program clears the memory. Off by default. |
| `texParamCache` | Texture filters and wrap modes are re-sent only when they change for that texture. Off by default. |
| `chunkZExtentsFast` | The chunk-map z-extents loop only visits the cells whose chunk lookup can answer, instead of all cells of the swap array, with the same result. On by default. |
| `enumParseCache` | `tryParseEnum` and the NetworkVariables `fromString` methods (ThumpType, WalkType, ZombieState) answer from a hash map of the enum names instead of a throw-caught valueOf or a linear scan; same answer for a name that exists and for one that does not. Off by default. |
| `animFolderMissing` | The per-mod animation folder walk only runs when the folder exists; a missing AnimSets or actiongroups folder no longer logs a NoSuchFileException with a stack. On by default. |
| `animFolderScope` | For each animation-set load, the walk for a state folder runs only on roots that listed that state in the same load; roots without it are skipped for that load only (the listing itself verifies each checked folder). Off by default. |
| `workshopAutoInstall` | On the server's workshop confirm screen the install button is pressed 1.2 s after every required item shows its details, no error showed and the items needing download stay under 3 GB; holding Esc keeps the screen. Off by default. |
| `rightDoubleTap` | A quick right-click double tap opens the context menu instead of being swallowed; a held right press still aims. On by default. |
| `invTooltipCache` | The inventory tooltip's measure pass is answered from a 250 ms cache; the draw pass stays live. Off by default. |
| `luaListWalk` | The media/lua folder lists are built with one filesystem walk instead of one OS canonical-path query per folder entry; junction-tainted trees keep the game's code. Same list and order. Off by default. |
| `modScanWalk` | Inside loadMod the file list and each relative path come from one directory walk of the mod root; a root with a link, junction, %, non-ASCII, trailing-dot/space or dot-segment name keeps the game's code. Same list, order and strings. Off by default. |
| `zbScanCache` | **Ignored: the row cannot be turned on, because on the full list a cache hit crashes the boot** (ZombieBuddy applies two mods' patches to a class that is not loaded yet, both through its "new load" path, and the second define throws `LinkageError: duplicate class definition`; stock boots dodge it because the slow scan lets the game load the class first). Kept for a future fix. ZombieBuddy's per-mod class scans (`PatchEngine.collectPatches`) are kept on disk in `Zomboid/pzbutter/zbscan/`, keyed by the SHA-256 of ZombieBuddy's jar, the package and every scanned jar. A hit loads the same classes by name from the same loader, in the same order, and repeats the same Lua exposures; any missing class falls back to the scan. Signature checks and jar hashes are untouched. Off by default. |
| `zbsFetchParallel` | ZombieBuddy reads every Java-mod author's signature keys from the Steam profile page at once, up front, instead of one author at a time during the check. Same keys, same checks. Off by default, and best left off: Steam can answer the burst with HTTP 429, and a signature check that cannot load the profile stops the start at ZombieBuddy's approval dialog. The most it can save is about 6 s of a 7-minute start. |
| `zbsKeyCacheHours` | Keeps the signature keys an author's Steam page listed for this many hours (0 to 6; 0 = off, a larger number counts as 6). The Ed25519 check of every jar and the jar hash still run at every start; only the page download is skipped. A jar that fails against cached keys is checked again against the live list before ZombieBuddy reports it. A key an author removes stays trusted for at most this many hours. Off by default. |
| `bootDirCache` | During boot, worker threads list every active mod folder once; the game's folder, path and attribute questions (`searchFolders`, `getRelativeFile`, `getCanonicalFile`, the media/lua list) are answered from that list. A root with a link, junction, `%`, non-ASCII name, trailing dot or space, or one still being listed takes the game's code. Same lists, order and strings; one answer in 64 also asks the OS and the counts go to the log. Ends when the world loads. Off by default: measured 2026-11-21 on the full mod list, a start of 485.8 s took 476.5 s (-1.9 %, inside the run-to-run spread of about 3 %), and a clear win of 2 % is the bar. |
| `chunkRefill` | Asks again for a chunk slot whose load failed while the player stays in one place, since the streamer keeps the dead entry until the player moves away. A hole is due after 4 s quiet or 25 s busy, at most 6 asks every 3 s, with 15-120 s backoff. Off by default. |
| `vehicleSendMs` | The physics send period of a car you drive, 16-150 ms. Only vanilla's moving period (exactly 150 ms) is shortened; its 300 ms parked period and other mods' periods stay. The server forwards each packet at once, so other players get the shorter period. Covers SmoothRide MP's send boost. Default 150 (stock). |
| `vehicleRemoteSmooth` | Draws other players' cars from a buffer at an adaptive delay (about 60-120 ms with a 33 ms send period, against vanilla's 500 ms), on a curve between packets when the curve stays close to the straight line. Through a short packet drop the car keeps turning and slowing as it was; every jump is blended in over about 120 ms, and a trailer is drawn at its car's instant. It stays off, with one console line, if this game build's fields do not match or its self-test fails. Covers SmoothRide MP's receiver. Off by default. |

### PZO-inspired keys (Plan 31)

Off by default until a frame-log test sets a default.

| Key | What it does |
|---|---|
| `slackWork` | At a frame cap, deferred jobs (chunk hand-offs, Lua load steps) run in the time the game thread would park before the next step, one at a time while their estimated cost fits. Inspired by PZO slackWork. Inert without a cap. |
| `slackMarginUs` | Microseconds kept free before the next step when `slackWork` runs a job (default 700). |
| `luaTickHz` | Handlers of the events in `luaTickEvents` run at about this rate when the frame rate is higher (0 = stock, 60 = about 60 Hz). A handler runs at most `luaTickMaxStaleFrames` frames late, and handlers that are cheap or listed in `luaTickModsEveryFrame` run every frame. Inspired by PZO luaTickStagger. |
| `luaTickEvents` | The events `luaTickHz` spaces (default OnTick,OnPlayerUpdate,OnTickEvenPaused). |
| `luaTickMaxStaleFrames` | No spaced handler waits longer than this many frames (default 8). |
| `luaTickCheapUs` | A handler measured cheaper than this many microseconds runs every frame (default 20). |
| `luaTickModsEveryFrame` | Comma list of mod folders whose handlers always run every frame, for mods that need a per-frame tick. |
| `jvmJson` | PZ Butter edits the vmArgs in `ProjectZomboid64.json` for the next launch: a heap of half your RAM, only when you have set none (`-Xmx`, `-Xms` or a RAM percentage), plus the flag keys that need it. The file is backed up once as `ProjectZomboid64.json.pzbutter.bak`. With the key off it only removes its own entries. Inspired by PZO. |
| `actionGroupCache` | A zombie's two action groups (`zombie`, `zombie-crawler`) are looked up once and kept, instead of by name on every update. Same groups. Inspired by PZO. |
| `isLocalFast` | Single player only: a character counts as local without the network component lookup. Multiplayer client and server run stock. Inspired by PZO. |
| `emitterParamSkip` | A character with no sound playing, waiting or stopping skips recomputing its sound parameters until the `soundTickHz` tick is due (every call when that is 0). A sound that is about to start always gets fresh values. Inspired by PZO. |
| `renderLastFast` | After a character is drawn, the walk over its inventory items that calls their `renderlast` is skipped, because the vanilla items that have one draw nothing. Stays off when any Java mod other than PZ Butter is active. Inspired by PZO. |
| `luaStringFast` | Lua `string.find`, `match`, `gmatch` and `gsub` take their position objects from the heap instead of the shared locked pool, which one mod calling `gsub` every update made a hot spot. Same results. Inspired by PZO. |
| `stateParamMemo` | AI state scratch values (`State.Param`) are read without allocating a lambda per read, and a zombie remembers the parameter map of the last state class it asked about. The map lookup path needs `ecsLookupFast`. Same values. Inspired by PZO. |
| `ragdollGate` | The three ragdoll questions on a character (`isRagdoll`, `isRagdollSimulationActive`, `isFullyRagdolling`) answer false at once while no animation player holds a ragdoll controller, so they stop looking up the character's animation player. A stale animation player is then refreshed by the next ordinary lookup instead. Inspired by PZO. |
| `boneIndexCache` | A character's animation player remembers eight bone-name lookups (the head and feet the shadow code asks for each frame) instead of probing the hash map each time. Main thread only; the bone workers use the game's lookup. Same answers. Inspired by PZO. |
| `propIdCache` | A tile property lookup by property type keeps the property's number instead of finding it by name every time. The numbers are dropped whenever the game rebuilds its property table. Same answers. Inspired by PZO. |
| `zombieSpotFast` | A zombie whose spot chance is already zero (the player is beyond its vision radius, or behind it) skips the rest of the modifier chain, the vehicle test, the power function and the random roll, then runs the same failed-roll bookkeeping as stock. A forced spot takes the stock path. The shared random generator is drawn once less per skipped zombie, so the random sequence shifts; outcomes keep their distribution. Inspired by PZO. |
| `zombieStatsFold` | The zombies' travel distances (walked, ran, crawled) are added into three per-frame sums while the scheduler's update loop runs, then written to the statistics once and checked for achievements once, instead of a map lookup, an add and an achievement check per zombie. The float adds keep their order, so the totals are bitwise equal to stock. The first zombie of each statistic each frame runs stock. Inspired by PZO. |
| `nearVehicleGrid` | The nearby-vehicle check (getNearVehicle, four squares) and the siren check (isNearSirenVehicle, five squares) every non-player character makes answer 'none' at once when no chunk in the window holds a vehicle. A table of chunks that hold vehicles is built once per frame on the first query, from every active chunk map; a vehicle added later in the same frame is seen one frame late. Servers run stock, and the player's own override is untouched. Inspired by PZO. |
| `vehicleCull` | A zombie's vehicle line-of-sight test (is a car between it and its target) first rejects every vehicle whose bounding circle cannot reach the zombie-to-target segment, then runs the game's exact box test on the rest. The circle is half the horizontal diagonal of the vehicle's script box plus its centre-of-mass offset plus one tile; a vehicle without a script is never skipped. Same answer. The per-frame candidate list of the PZO design is not built (the loop still visits every vehicle, at a few float operations each). Inspired by PZO. |
| `lookupMemo` | Two case-insensitive lookups get an exact-spelling memo in front: the file guid tables' guid-to-path and path-to-guid getters (clothing items, about 20 asks per dressed zombie; a table's memo is dropped whenever it is loaded or cleared, game thread only) and the animation variable handle pool's get-or-create (a name's handle is never replaced). A miss is remembered as a miss. The tree stays the only source of answers. The guid memo adds a field to the table class, so it needs a signed preload start. Inspired by PZO. |
| `ecsValuesCache` | Visiting an object's ECS components (the per-frame step, the state-enter visits and the animation variable logger) loops over a cached array of the component map's values, in the map's own order, instead of allocating an iterator each visit. The array is built on first use and dropped when a component is added or removed. Adds methods to the ECS entity interface and a field to IsoObject, so it needs a signed preload start. A callback that changes the component map during a visit no longer raises the stock concurrent-modification error. Inspired by PZO. |
| `propertySurfaceNoAlloc` | A tile's property container works out its surface values (surface height, item height, sloped-surface direction and heights) by walking the property map's own arrays and calling the per-entry code directly, instead of through forEachEntry with a lambda that is allocated on every call. The walk visits the same entries in the same order. The spec's per-thread accumulator and publish-last change (a race fix that applies even with the flag off) is not built. Inspired by PZO. |
| `chunkMapFast` | The chunk map's height-range recompute (run when chunks arrive or the map shifts) loops over the grid width on each axis instead of over the chunk array's length, which is the width squared; the lookup answers null past the width, so the result is the same with far fewer calls. The per-square lookup inlining of the PZO design is not built, because the JIT inlines those small helpers itself. Inspired by PZO. |
| `actionConditionFast` | An action-context transition condition whose operand is a boolean or int animation variable reads the variable through its typed getter instead of printing the value to a string and parsing it back, for every condition of every transition of every character each frame. An int is passed through an absolute value to match the game's parser, which drops the sign. Float and string variables keep the stock path. The test runs the game's own parser over random ints when the class loads headless. Inspired by PZO. |
| `separateEdgeCache` | The 'is the neighbouring square blocked' question the push-apart pass (IsoMovingObject.separate) asks for each zombie and each of the nine squares around it is kept per square pair for the frame, so zombies standing on the same square ask the grid once. A door or wall that changes later in the same frame shows one frame late. Game thread only; other threads ask the grid. The PZO design's zombie-specialised separate body (separateFast) and per-square stamped fields are not built. Inspired by PZO. |
| `luaPatternFast` | Lua `string.find`, `match`, `gmatch` and `gsub` with a pattern run on plain integer positions instead of one object per matching step. Same results and error texts; a pattern with a back-reference (`%1`) stays on the stock code. Inspired by PZO. |
| `luaPatternNoPool` | With `luaPatternFast`, a pattern call does not take the shared locked matcher pool at all. Inspired by PZO. |
| `luaPatternSingle` | With `luaPatternFast`, a pattern that is one class item (for example `%s+` or `[%w_]`) remembers its answer for each character below 256. Inspired by PZO. |
| `luaEventDispatchFast` | The loop that calls an event's Lua handlers builds its profiler label only while the profiler runs, and finds a handler's own list slot before searching the whole list after each call. Same handlers in the same order, including when a handler changes the list. Inspired by PZO. |
| `luaJavaConvertCache` | A Java result handed to Lua finds its converter from a per-class cache instead of a map lookup on every call; adding a converter drops the cache. Same results. Inspired by PZO. |
| `luaTickStagger` | With `luaTickHz`, handlers that are spaced out are placed on the least loaded frame near their ideal one instead of all landing on the same frames, and every 240 frames they are placed again, heaviest first. Inspired by PZO. |
| `luaTickCostAware` | With `luaTickStagger`, a handler weighs what it measured (not 1) when frames are balanced, and the re-placing goes heaviest first. Inspired by PZO. |
| `luaTickScan` | With `luaTickHz`, a handler whose code reads input, camera or screen positions, draws or moves things, or takes a modulo of its tick count keeps running every frame instead of being spaced out. The scan reads the handler's bytecode once when it is first seen. Inspired by PZO. |
| `luaTickScanKinds` | Which of `input`, `screen`, `ui`, `move` and `ticks` the `luaTickScan` looks for. Inspired by PZO. |
| `luaZombieLod` | Handlers of `OnZombieUpdate` run every update only for zombies near a player; zombies on screen get them about 10 times a second and the rest about 4 times, stretched when they cost more than `luaZombieBudgetUs` a frame. A handler seen changing a zombie, and the known every-frame ones, keep full rate. Inspired by PZO. |
| `luaZombieNear` | With `luaZombieLod`, zombies this many squares from a live local player run every handler every update. |
| `luaZombieBudgetUs` | With `luaZombieLod`, microseconds a frame the throttled handlers may cost before their rates are stretched. |
| `luaZombieHotMs` | With `luaZombieLod`, a handler seen changing a zombie keeps full rate this many milliseconds. |
| `luaZombieExempt` | With `luaZombieLod`, comma list of parts of Lua file paths whose `OnZombieUpdate` handlers always run every update. |
| `luaZombieWriters` | With `luaZombieLod`, `learn` (a handler seen changing a zombie keeps full rate for a while) or `off`. |
| `worldgenPatternCache` | The world generator's floor placement rules compile each pattern once instead of on every check. Same answers. Inspired by PZO. |
| `zoneEdgePrefilter` | When map zones are tested against a chunk's sides, polygon edges far from the tested side skip the intersection arithmetic. Same answers. Inspired by PZO. |
| `kidsRoomMemo` | While a house is being trashed during chunk generation, each room's 'is it a kids room' answer is scanned once instead of once per wall square. Same answers. Inspired by PZO. |
| `voronoiFast` | The zombie-density noise of a map cell is computed once per sector instead of being re-drawn nine times per sample. The numbers are bit-identical to stock; it runs on the map loader threads during world load. Inspired by PZO. |
| `chunkGridWidth` | How many chunks wide the loaded grid is. `0` keeps the game's own width (at most 19); a number is rounded up to odd; `auto` covers the screen at the widest zoom (up to 41). A wider grid loads and draws more chunks, so it costs frame time; look at it before using it. Inspired by PZO. |
| `chunkGridFollowView` | With a grid wider than stock, the grid centre moves 3 tiles north-west per floor above the ground (never more than the extra half width), so the upper corners of the screen stay loaded. Single player only. Inspired by PZO. |
| `chunkHandoffSlackWork` | Under a frame cap with a short chunk queue, streamed chunks are joined to the world one at a time in the frame's spare time instead of inside the frame (needs `slackWork`; single player). Inspired by PZO. |
| `chunkHandoffSlackBacklog` | With `chunkHandoffSlackWork`, this many queued chunks or more (world load, teleport) go back to the in-frame hand-over. |
| `chunkHandoffSlackMaxWait` | With `chunkHandoffSlackWork`, a queued chunk that waited this many frames is joined even if it does not fit the spare time. |
| `chunkHandoffForceAnyFrame` | With `chunkHandoffSlackWork`, an overdue chunk is joined in a heavy frame too, not only in a light one. Inspired by PZO. |
| `depthMapFast` | A tile's depth values are read from the decoded page one row at a time instead of one pixel at a time. Same values and empty flag. Inspired by PZO. |
| `pngPaethFast` | PNG decoding unfilters Paeth rows of four-byte pixels with the neighbours in locals, and copies palette images through a 256-entry table one line at a time. Same bytes. Inspired by PZO. |
| `packIndex` | The end of each page of an old-format texture pack is remembered in a small file in the cache, so later boots seek to it instead of reading the page byte by byte. A changed pack (size or time) or a damaged file is ignored and rebuilt. Inspired by PZO. |
| `noIntroWait` | The click-to-start prompt of a new game appears as soon as the world is loaded instead of after the 33 s intro. Single player. Inspired by PZO. |
| `noClickToStart` | The loading screen goes into the world by itself once loading is done, instead of waiting for a click. Single player; a new game still waits for the intro unless `noIntroWait` is on. Inspired by PZO. |
| `bootPump` | While the game boots, a background thread hands finished file loads (texture pages, animations) to the game every 3 ms instead of waiting for the first frame. It stops when the main thread starts its own pumping. The file pool width stays with `fileThreads`. Inspired by PZO. |
| `earlyModels` | The 3D model manager starts right after the scripts load, so the animation imports run during the Lua load instead of after it (best with `bootPump`). Inspired by PZO. |
| `preloadAnimSets` | The player, zombie, vehicle and crawler animation-set files are parsed on a background thread during boot; the lookup becomes synchronized. Inspired by PZO. |
| `parallelDepthMaps` | The tile depth-map PNGs are decoded on the file pool in parallel instead of one at a time under a lock. The same tilesets are made; a name is decoded once. Inspired by PZO. |
| `earlyTilePacks` | The tile texture packs are registered and the tile depth maps start decoding during the boot instead of at its end, so the world load no longer waits for them (best with `bootPump`). A depth-map finish that arrives while the world loader refills the sprite maps waits for the next pump. Inspired by PZO. |
| `bodyAtlasPrewarm` | The 128 generic zombie body pictures used for far zombies are made a couple per frame after the world is up, so the first horde does not make them all at once. Same pictures, earlier. Inspired by PZO. |
| `bodyAtlasPrewarmPerFrame` | With `bodyAtlasPrewarm`, pictures made per frame. |
| `bodyAtlasPrewarmDelayFrames` | With `bodyAtlasPrewarm`, render frames to wait after the world is up. |
| `fmodAsync` | The FMOD sound system starts on a boot thread instead of blocking the main thread; the sound singletons and volumes are built after it finishes, before the scripts load. Inspired by PZO. |
| `shaderWarmup` | The model shaders every model script names are built on the render thread while the world loads, instead of when the first model of each kind is drawn. Inspired by PZO. |
| `noLoadingScreen` | While a single-player world loads the screen stays plain black, the fade-in from black on entry is skipped, and the lighting thread runs at 240 fps for the first three seconds. Errors, version dialogs and world conversions still show the stock screen. Inspired by PZO. |
| `itemParamSwitch` | An item script line finds its branch by table instead of walking about 360 name comparisons. Script load only. A key the table does not know runs the stock chain. Inspired by PZO. |
| `mipmapArrays` | Texture mip levels and the alpha premultiply are computed on plain arrays instead of byte by byte on the native buffers. The bytes are identical to stock; the debug mip-colour option keeps the stock loops. Inspired by PZO. |
| `luaPrecompile` | The game's and every mod's Lua files are compiled on background threads while the game boots, and a file the game loads later takes the finished result (matched by name, length and two hashes of its text; a changed file is compiled as usual). Inspired by PZO. |
| `animClipCache` | The clips of an imported animation file are kept in the cache folder, so later boots read them instead of importing the file again. A changed file, a changed skeleton or a damaged cache file is imported as usual. Inspired by PZO. |
| `parallel` | After a streamed chunk's squares are created, the rest of its recalculation (roof flags, collision, path and sight data) runs on worker threads and the chunks are handed to the world in the original order; a pass that throws is run again whole on the streamer thread. Single player only. Inspired by PZO. |
| `workers` | With `parallel`, the number of worker threads that recalculate chunks while playing. 0 picks half the cores minus one, clamped to 1..15 and to the cores minus one; 1 keeps the stock single thread. Inspired by PZO. |
| `loadWorkers` | With `parallel`, the number of worker threads while the world loads (the loader thread exists). 0 picks half the cores, never fewer than `workers`; the pool shrinks again after 10 s idle. Inspired by PZO. |
| `tileDefPreload` | While the main menu is up, the game's and the mods' tile definitions (about 61,000 sprites) are parsed into a private sprite manager on a background thread; the menu binds their textures 4000 a frame. The first world load then skips its tile definition block: it binds the rest, moves the sprites into the world's manager and goes on. Used once per boot and only when the mod list and the language are unchanged; otherwise the stock block runs. Not in debug mode, multiplayer or on a server. Inspired by PZO. |
| `centerFirstLoad` | At a world load the streamer's requests are ordered nearest the spawn chunk first, the loader stops waiting for the whole queue once the 7 x 7 chunks around the spawn are loaded, only the chunks within `centerFirstEntryRadius` of it are joined to the world before the first frame (the rest go back to the queue and are joined a few per frame), and the lighting engine is fed nearest-first for 20 s. Single player only. Inspired by PZO. |
| `centerFirstEntryRadius` | With `centerFirstLoad`, the radius in chunks (0 to 3) joined before the first frame. Inspired by PZO. |
| `luaLoadStream` | A streamed chunk's join (its squares with the mod events, and the loot pass) can stop at a square boundary when the frame's budget is spent and resume over the next frames; no new chunk starts while one waits, and the chunk is not lit or drawn until its last step. The order of the work inside a chunk is stock. Single player; stands down when `chunkHandoffSlackWork` is on. Inspired by PZO. |
| `luaLoadBudgetUs` | With `luaLoadStream`, the least microseconds of chunk-join work per frame (0 = 1500); the budget grows with the queue (1 + queued / 32 times, up to 8 ms), and 400 queued chunks or more join at stock speed. Inspired by PZO. |
| `lightingBudget` | Chunks refreshed per lighting change per frame (0 = stock). The dirty-level queue is the one reader of the engine's change flag. |
| `lightingFlush` | With lightingBudget: waiting chunks are refreshed just before the next lighting pass. |
| `lightInfoChunkGate` | Skip the per-frame light refresh of unchanged chunk levels (never-cached squares still refresh). |
| `lightingNewChunkBudget` | Never-lit chunks lit per lighting pass, nearest the centre first (0 = stock). |
| `lightingNewChunkBacklog` | Never-lit backlog above which lightingNewChunkBudget turns off until it is empty. |
| `renderChunkTopUp` | Free render chunks kept ready per pool size at the current zoom, made a few a frame (0 = stock). |
| `renderChunkTopUpPerFrame` | With renderChunkTopUp: the most chunks made in a frame. |
| `zoomRetain` | Chunk textures that leave the screen on zoom-in are kept inside the widest zoom's view; returning ones redraw a few a frame, nearest first. |
| `zoomRebakeBudget` | With zoomRetain: the most returned chunk textures redrawn a frame. |
| `zoomFrameMs` | With zoomRetain: a frame over this many ms halves the returned-chunk budget. |
| `translucentOrderCache` | Keeps a chunk level's merged, sorted translucent-pass square order and reuses it while the three input lists are unchanged. |
| `treeRebakeLazy` | With treesInChunkTexture: a tree's flips only dirty its chunk texture when it leaves the bake; a returning tree is drawn per frame until the next check. |
| `treeRebakeLingerMs` | With treeRebakeLazy: how long a returning tree stays per frame (0 = next check). |
| `treeCutawayReach` | With treeRebakeLazy and treesInChunkTexture: a see-through tree stays baked until its sprite box nears the cutaway mask's marked area. |
| `treeCutawayReachPx` | With treeCutawayReach: the margin in pixels at tile scale 2. |
| `treeBakeDirect` | With treesInChunkTexture: baked trees draw through the plain sprite path, not the tree batch (JUMBO trees beside buildings are not dropped). |
| `stencilMaskProgram` | Binds the default shader program (through ShaderHelper) just before the cutaway stencil mask is drawn. |
| `weatherNoGlGet` | Weather particles read the bound program from ShaderHelper's record instead of a driver query (fallback to the query when unknown). |
| `puddleCache` | A chunk level's wet-ground vertices are packed once and kept; each frame only the lights, the camera jiggle and the depth are patched. Same picture; needs a restart. |
| `puddleCacheFrames` | With puddleCache: the most frames a kept block lives before it is built again (spread over the chunks; 1 = stock cost). |
| `puddleVbo` | With puddleCache: each chunk level's puddle squares keep a GPU buffer, uploaded only when lights or depth change; the camera jiggle shifts the puddle projection. Same picture; needs a restart. |
| `fogPass` | The frame's heavy-fog rectangles are drawn in one batch into a smaller buffer, depth-tested against the scene, and composited once. Own shaders; any failure puts the stock drawing back for the session. Needs a restart. |
| `fogScalePct` | With fogPass: the fog buffer's size per side as a percentage of the screen (25 to 100). |
| `visPolyAsync` | Computes the vision cone's shadow polygon on one extra thread, started when the tile render begins and joined where the game would compute it. One player only; a thread failure puts the game's own computation back. Off by default. Restart needed. |
| `occlusionCountParallel` | When the occlusion grid was rebuilt, works out the rendered-squares count of every on-screen chunk level as one batch on the frame workers (they only read) instead of level by level in the render loop. Same counts. Needs frameThreads; a failed batch leaves the stock count. Off by default. Restart needed. |
| `charDrawPrep` | When the moving-object pass begins, builds the draw data of the on-screen 3D-model zombies (model lights and the render records of every body, hair and clothing part) as one batch on the frame workers instead of one zombie at a time on the game thread; the draw takes the finished data. Needs frameThreads; a failure puts the stock build back from the next frame. Off by default. Restart needed. |
| `zombieAtlasFast` | A zombie's render and the game's character render become one method (the character render's own body in place), so the chain from the object loop to the sprite call has one call fewer per zombie; the same tests, writes and sprite call run in the same order. Off by default. Restart needed. |
| `hordeBatch` | Queues zombie model draws during the moving-object pass and draws them at its end grouped by model, a model drawn often enough last frame in one instanced draw, with the game's own instanced character shaders (the game's debug-only zombieRenderInstanced pipeline). Draws are no longer in stock order. Needs OpenGL 4.3, not macOS. Off by default. Restart needed. |
| `hordeBatchThreshold` | With hordeBatch, a model drawn at least this many times in the previous frame gets the instanced shader (2 to 1000, default 10, the game's own value). |
| `atlasBatch` | Far zombies drawn as body-atlas quads that follow each other directly in the draw list share one GL tail (unbind, program 0, re-issue cached state) instead of paying it after every quad. Quads, state and order unchanged. Off by default. Restart needed. |
| `renderPrewarm` | Once per session, on the first frame with a world, the render thread creates what the first horde frame would create lazily: the instanced character shader (with hordeBatch) and the far-zombie atlas shader (with atlasBatch). Off by default. Restart needed. |
| `renderPrewarmOutlines` | With renderPrewarm, also creates the character outline pass's three screen-sized framebuffers at that first frame. Off by default. |
| `uiDepsKeyIndex` | With `uiRetained`: a window's read record keeps each table key once and finds repeats through a per-table index (from 4 keys). Same picture decisions, shorter list to re-read. Inspired by PZO's key index. |
| `uiAnimate` | With `uiRetained`: a window whose last redraw differed from the one before (under 100 ms ago) is redrawn every frame without checking its record, until one redraw comes out the same. |
| `uiSlack` | With `uiRetained` and a frame cap (`slackWork`): hover- and motion-driven redraws are done only while their cost fits the time left before the cap; a held-back window redraws once 1/60 s has passed. Input-driven redraws are never held. |
| `uiMoveReplay` | With `uiRetained`: a dragged top-level window that learned its picture is the same wherever it sits is drawn from its record shifted by the move. A size change or any mismatch clears it. |
| `modelLockPerInstance` | Every 3D model instance gets its own lock object instead of one shared string. Matters once the animator runs on frame workers; off by default (Plan 31 K5). Needs a restart. |
| `entityUpdateParallel` | The calm zombies of each update bucket run their update on the frame workers, one per task; Lua events fired there are replayed on the game thread in queue order. A throwing worker switches it off for the session. Needs frameThreads of 2 or more, luaWorkerGate and a restart. Do not turn on before the worker plan's census gate has passed (Plan 31 K1). |
| `entityUpdateSafeStates` | With entityUpdateParallel: only calm zombies (idle, walking toward, path finding, sitting; no target; no player within 12 squares; not ragdolled, falling, burning, grappled or fake-dead; no ballistics target) run on workers. Off: every zombie except grappled, grappling and reanimated-player ones. |
| `emitterDefer` | With entityUpdateParallel: a worker zombie's sound-emitter update runs on the game thread after the join, in queue order. Plan 31 K3. |
| `schedulerClassifyParallel` | The update scheduler's start of frame works out every moving object's simulation level on the frame workers; the game thread files the objects into the buckets in the same order. Needs frameThreads of 2 or more, luaWorkerGate and a restart; stands down with zombieSimLodTiles. A throwing task switches it off (Plan 31 K6). |
| `schedulerFillParallel` | With schedulerClassifyParallel: the workers also read each object's missing-square flag and bucket slot; the game thread files from arrays and redoes only objects whose square was missing. |
| `gcMode` | gcMode: the garbage collector of the next launch, written to the launcher JSON (needs jvmJson): stock = the launcher's own (undo), g1 = G1 in every vmArgs array that selects ZGC (an array that already selects G1 is left alone; the tuned set and pause target still go in), auto = G1 only at gcG1Cores logical cores or fewer. Applies on the next launch. |
| `gcG1Cores` | gcG1Cores: with gcMode=auto, G1 is chosen at this many logical cores or fewer. |
| `gcG1Tuned` | gcG1Tuned: with gcMode=g1 on Java 25, also write a tuned G1 flag set (short pauses, 5 ms target) when the running JVM knows every flag and your launcher JSON does not already set one of them. |
| `gcPauseMs` | gcPauseMs: G1 pause target in ms with gcMode=g1; 0 = G1's own default (5 ms with gcG1Tuned). |
| `jitSteady` | jitSteady: write -XX:PerMethodTrapLimit=0 -XX:PerBytecodeTrapLimit=0 -XX:-UseTypeSpeculation to the launcher JSON (needs jvmJson): the optimising compiler stops throwing code away after an uncommon trap. Skipped when you set one of them yourself. Applies on the next launch. |
| `aotCache` | aotCache: a Java AOT cache of one whole session, recorded on one launch and used on the following ones (needs jvmJson). Stays off with foreign AOT flags in the launcher JSON, in harness runs and after a game or mod file changed (it re-records). PZO measured no fps gain; the gain is load time. Needs a launcher classpath of jars only (the stock '.' stops the JVM from creating a cache, so the key stays off then) and turns the worker preload off (it refuses any AOT cache). |
| `aotNoIndy` | aotNoIndy: with aotCache, record without AOT class linking (-XX:-AOTClassLinking), which keeps the recording JVM from crashing on exit on some Java 25 builds. |
| `jitMode` | jitMode: tiered = stock; c1play = no C2 compilation after the world starts (fewer compile bursts on 4 cores, about 7 % less fps); c2idle = C2 compiler threads at idle priority (Linux JVM only); auto = c1play at 4 logical cores or fewer. |
| `playerLosParallel` | The local player's sight pass asks each zombie's square whether the player could see it and can see it. The frame workers answer those questions before the pass, and the pass reads the stored answers; a square whose lighting would be refreshed is asked the stock way. Single player only. Default off. Check with `devLosCheck`. |
| `skinTransformsPrecompute` | With `animBonesParallel`, the worker that rebuilt a zombie's bones also multiplies the skin matrices of the models that zombie drew last frame, so the draw finds them ready (same matrices as stock, computed earlier on another thread). Default off. |
| `separateParallel` | Before each update bucket the frame workers scan the zombies' push-apart neighbours (nine squares, solid, same height, not walled off); each zombie then does the push arithmetic itself, at its usual place, from that short list on live positions. Not exact: a neighbour that changed state or a door that opened during the bucket shows one bucket late. Single player only. Default off. Check with `devSepCheck`. |

### Dev keys



| Key | What it does |
|---|---|
| `devCensus` | Diagnostic. Counts, in play, which game calls a calm zombie's update reaches, and writes `Zomboid/pzbutter/census.out` once a minute. Needs the preload (one restart). Off by default. |
| `devMark` | Diagnostic. A key writes window marks (`mark <name> <epoch ms>`) to `Zomboid/pzbutter/marks.out` next to `frames.out`, for use with the frame log. Key: `devMarkKey` (default `F9`). Off by default. |
| `devMarkKey` | Dev. Key for `devMark` (default `F9`). |
| `spikeContext` | Diagnostic for the frame log. Each frame over `spikeThresholdMs` is classified by what the player was doing (driving, moving, chunk, menu, uncat) and appended to `Zomboid/pzbutter/spikes.out`; once a minute the counts go to the console (`[PZButter] spikes: ...`). Off by default. |
| `spikeThresholdMs` | Dev. With `spikeContext`, a frame longer than this many ms is a spike (default `50`). |
| `spikeContextWindowMs` | Dev. With `spikeContext`, a chunk load or a context menu this many ms before a spike names it (default `750`). |
| `spikeSpans` | Diagnostic. Named time spans are collected for each frame so a spike names its top three causes; needs a restart while the game runs. Off by default. |
| `spikeMedianFactor` | With `spikeSpans`, a frame is a spike above `max(spikeThresholdMs, this factor x the recent median frame time)` (default `3`). |
| `stallCapture` | Diagnostic. A rolling JFR recording keeps the last 45 s of stacks, so a stall of a second or more dumps a profile to `Zomboid/pzbutter/stall` (`stall-0..3.jfr`). Off by default. |
| `hitchSampler` | Diagnostic for the frame log. A watchdog outside the frame samples the game and render threads while a frame runs far past its recent median, and writes one line per hitch (`frame ms`, main frames, LuaTiming's current function, whether the game thread waits for the render thread, the render thread's deepest frames) to `Zomboid/pzbutter/hitches.out`. Off by default. |
| `netStats` | Diagnostic. Writes per-packet-type counts and bytes once a second to `Zomboid/pzbutter/net.out` on a client and `net-server.out` on a server. Off by default. |
| `bootSampler` | Diagnostic. From premain until the world's first frame (at most 900 s) the main thread's stack is read every 50 ms and written to `Zomboid/pzbutter/bootstacks.out` (`tools/bootstacks.py` summarises it). Off by default. |
| `stallProbe` | Diagnostic. A sleeper outside the game threads writes one line to `Zomboid/pzbutter/stalls.out` when a 2 ms sleep returns 50 ms or more late: how late, safepoint count/time deltas, GC collection deltas per collector, major page-fault delta and `MemAvailable`. Off by default. |
| `devAutoContinue` | Dev. On the main menu, presses Continue once per process. Off by default. |
| `devScene` | Dev. `off`/`stand`/`walk`/`drive` scene driver that writes scene.start and scene.end marks; needs a scene. Off by default. |
| `devSceneSettle` | Dev. `fixed` or `auto`: auto starts the scene when frame time is stable and chunks have loaded, with a 60 s timeout (default `fixed`); needs devScene. |
| `devSceneSettleSec` | Dev. Seconds after world ready before `scene.start` (default 20); needs devScene. |
| `devSceneSec` | Dev. Seconds from `scene.start` to `scene.end` (default 60); needs devScene. |
| `devSceneQuit` | Dev. Quit to desktop 3 s after `scene.end`. Needs devScene. Off by default. |
| `devNewSave` | Dev. With `devAutoContinue`, creates a new Sandbox world with this name on the active mod list instead of pressing Continue: default sandbox settings, an unemployed character with no traits. `tools/newsave.sh NAME` sets it for one launch. Empty (off) by default. |
| `devNewSaveAt` | Dev. Where `devNewSave`'s player starts, `x,y,z` in squares. Default `13652,3136,0`, the spot the earlier full test saves used. |
| `devJoin` | Dev. With `devAutoContinue`, joins the server `host:port:user:password` from the main menu instead of pressing Continue, and creates a character (random, default profession) if the account has none. Used by `tools/mp.sh`. Default empty (off). |
| `devPopulation` | Dev. Zombies spawned once at settle start. Needs devScene. Off by default. |
| `devRoute` | Dev. Square offsets for `devScene=walk`, `dx,dy;dx,dy;...` (default empty: walk acts like stand). Needs devScene. |
| `devDriveCar` | Dev. Vehicle script for `devScene=drive` (default `Base.CarNormal`). Needs devScene. |
| `devDriveKmh` | Dev. Target speed in km/h for `devScene=drive` (default 60). Needs devScene. |
| `devWeather` | Dev. Weather applied once at settle start (`off` = nothing; `storm` = the game's own debug storm trigger, refused where a weather period already runs). Needs devScene. Off by default. |
| `devHour` | Dev. Hour of day set once at settle start (-1 = leave it; 0-23; anything else is ignored). Needs devScene. Off by default. |
| `ltpeVirtualInsertion` | Long Term Preservation Extended: oats are inserted into the parsed distribution data instead of by changing the Lua tables. Off by default; in practice it excludes the LTPE fix mods. |
| `windSwayAutoTreeDetail` | WS-2 for the PZButter_WindSway mod (on by default): samples Butter Smooth Frames's GPU frame time and lowers Wind Sway's tree detail (and restores it) when the GPU stays above or below target. Butter Smooth Frames is the data source; Wind Sway applies it. |
| `devChunkDump` | Diagnostic. Once per world, 3 s after the chunk queue is empty and the streamer idle, writes one line `x y z flags` per loaded square (collision, path, sight, roof flags as hex) to `Zomboid/pzbutter/chunkdump-p<parallel>w<workers>.out`. Diff the files of two runs on one save and spawn to prove `parallel` changes no chunk data. Off by default. |
| `devTlOrderCheck` | Diagnostic: every reuse recomputes the stock order and logs the first 10 differences. |
| `devGlStateCheck` | Diagnostic with weatherNoGlGet: also asks the driver and logs the first 10 disagreements. |
| `devOcclusionCountCheck` | Diagnostic with occlusionCountParallel: each batch count is made again in the stock place and compared; the first 10 differences are logged. Off by default. |
| `devSchedCheck` | Diagnostic: recomputes every object's scheduler level on the game thread and counts differences (0 expected). |
| `devSchedFillCheck` | Diagnostic: compares every update bucket list with a serial fill of the same levels (0 expected). |
| `devLosCheck` | Diagnostic for `playerLosParallel`: also asks the stock lighting question and counts differing answers (0 expected). Default off. |
| `devSepCheck` | Diagnostic for `separateParallel`: scans again on the game thread at each replay and counts the lists that differ. Default off. |
