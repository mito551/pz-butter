-- Options page (Plan 19 Task 6; Plan 38 T7: built from Java's row list): the master switch, then per group its switch and its trade-offs.
-- The values live in Zomboid/PZButter.properties: read from Java at page registration (PZButter.setting),
-- written through it on Accept (PZButter.setFromUi); ModOptions.ini, which the game saves anyway, is never the
-- source. A write the key rejects keeps the old value and the tickbox goes back to it. Every change applies
-- at the next game start.
local api = PZAPI and PZAPI.ModOptions
if not api or not PZButter or not PZButter.setting or not PZButter.setFromUi or not PZButter.settingDefault then return end

-- The name each tick box shows, and what it does. The default is added from Java (settingDefault), so it stays correct.
local TEXT = {
	weatherFxAuto = { "Half-size weather effects when the GPU is busy", "While the graphics card limits the frame rate, rain, snow and fog effects are drawn at half size and stretched back (softer edges). Full size again after 3 calm seconds." },
	modHookSafety = { "Catch errors in other mods' hooks", "When a hook of another Java mod throws an error, it is logged once and that call does nothing, instead of the error reaching the game." },
	borderlessFullscreen = { "Borderless window as true fullscreen", "The borderless window becomes a fullscreen window at the desktop mode (auto: with VRR)." },
	-- not a page row today (a parameter of audioLimiter, set in overrides); options_text_test uses it for the negative-range number box
	audioLimiterCeilingDb = { "Audio Limiter Ceiling (dB)", "The highest level the limiter lets through, in dB (-12 to 0; -2 leaves some headroom)." },
	vrr = { "Variable refresh rate (G-Sync or FreeSync)", "Variable refresh (auto: detected from the display driver)." },
	fogMaskCache = { "Remember where fog lies", "Which squares the heavy fog covers is kept per chunk level instead of looked up every frame. After a wall or roof change the fog can lag a little." },
	gpuPstateCtx = { "Steady GPU clock (AMD, Linux)", "Holds a stable graphics card clock level for the game, chosen from the last second of frame times." },
	vehicleSendMs = { "Car position send interval (ms)", "How often a driver sends car physics to the server, 16 to 150; 150 is the game's own value." },
	vehicleRemoteMode = { "Other players' cars: smoothing", "How other players' cars are drawn on a server: realtime (as received, no delay), balanced (the default), or smooth (more delay, steadier). Needs the smoothing switch on." },
	zombieFirstSightSprite = { "Spread out a horde's first look", "When a horde comes into view, its zombies' clothing is built a few per frame instead of all at once." },
	zombieLodDynamic = { "Zombie detail follows frame time", "The number of fully detailed zombies goes down while frames are slow and back up when they recover." },
	zombieSpawnSpread = { "Spread out zombie spawns", "Zombies that appear in one step are created a few per frame, so a horde arriving does not cause a stutter." },
	actionEvalParallel = { "Parallel zombie action checks", "Inside the zombie post-update loop an eligible zombie stops after its forward direction, aim angle and turning flags and is queued; at the end of the loop the frame workers work out its next action state (the transition conditions), and the game thread..." },
	animFolderMissing = { "Skip missing animation folders", "Mods without an animation folder no longer log an error for it." },
	audioLimiter = { "Audio peak limiter", "Holds loud sound peaks under a ceiling. This changes what you hear." },
	bakeMipLevels = { "Map picture detail levels", "After a redraw, map pictures keep only this many detail levels (0 = all of them, the game's way; 3 keeps the full one and two smaller, enough for the widest zoom)." },
	bakeScheduler = { "Spread chunk texture redraws over frames", "Redraws of map chunk textures are spread across frames within a budget. A waiting chunk keeps its last picture. New chunks and object changes are drawn at once." },
	bloodFadeFix = { "Fix blood fade-out", "Blood pushed out of a chunk's 1,000 splats disappears at the next redraw instead of fading over hundreds of redraws." },
	bootFeatures = { "Game start and world load: on", "Untick to run every game start and world load setting as in the unmodded game." },
	cameraScreenPixels = { "Camera moves in whole screen pixels", "When zoomed in, models, trees, shadows and overlays move in whole screen pixels. The ground stays on whole offscreen pixels." },
	centerFirstLoad = { "Load the area around you first", "At a world load the chunks nearest the spawn load first, the loader stops waiting once the 7 x 7 chunks around it are in, and the rest of the grid keeps streaming while you play. Single player only." },
	chunkDispatch = { "Hand map-square handlers a whole chunk at once", "Patches that react to newly loaded map squares are called once per loaded chunk with only the squares they care about, instead of once for every square. They see a square slightly later, after its chunk has loaded. Needs a restart." },
	chunkHandoffDivisor = { "New map pieces per frame: queue divisor", "Limits the map joins per frame to 1 plus the queued count divided by this number (0 = off)." },
	corpseFliesCap = { "Cap flies on corpse piles", "Counts the flies around a corpse pile up to 12. This also lowers corpse sickness next to piles above 12." },
	cutawayRadius = { "Wall cutaway distance", "Wall cutaway checks only reach map chunks this close to you (0 = stock; 6). Only far, zoomed-out views change." },
	driveLookSmooth = { "Smooth camera look-ahead while driving", "While driving, aiming or panning, the camera look-ahead moves smoothly with elapsed time, above the frame rate the game assumes. Models and shadows follow in fractional pixels; the ground stays on whole pixels." },
	driveTreeCutaway = { "Trees near the car: game's rule", "While driving, trees near the car turn see-through. On: the game's own rule. Off: the rule from Build 42.20." },
	enabled = { "Mod on or off", "The master switch. When off, every feature is off and the game runs as stock." },
	engineFeatures = { "Engine internals: on", "Untick to run every engine internals setting as in the unmodded game." },
	entitiesFeatures = { "Zombies, characters and animals: on", "Untick to run every zombies, characters and animals setting as in the unmodded game." },
	qualityMayLower = { "Lower quality under load", "Under load the quality governor may lower blood decals, puddles, skybox and reflections in steps, and restores your settings when the frame rate recovers. Off keeps your settings." },
	entityUpdateParallel = { "Update zombies on several cores", "Zombies of each update group run their update (simulation level, pre-update, frame step, update) on PZ Butter's frame workers, one zombie per task, and the game waits for them." },
	entityUpdateSafeStates = { "Only calm zombies on several cores", "Safer and slower: only idle or wandering zombies with no target run on the worker cores. Off, every zombie except grappling ones does." },
	errorBoxOff = { "Hide the red error counter", "Hides the red on-screen error counter. Errors are still written to the log." },
	frameClockSmooth = { "Smooth game clock steps", "Each frame's simulated time is a whole number of frame periods, and the remainder carries over. Changes simulation timing slightly." },
	frameFeatures = { "Frame delivery and pacing: on", "Untick to run every frame delivery and pacing setting as in the unmodded game." },
	horde = { "Crowd engine (horde)", "The crowd engine adapted from pz-horde (MIT, holydrug): adaptive zombie scheduling, shared bone work, an impostor atlas for far zombies and per-frame savings. Its modules and options are in Zomboid/PZButter.properties." },
	gcForced = { "Force memory cleanups", "Asks for a full memory cleanup at the main menu, after loading and when memory is tight. Each one can freeze the game briefly." },
	gridStackInterval = { "Front building check interval", "The scan for buildings in front of you runs every this many frames while you stay put (0 = stock; 8), so a hide may show a few frames late." },
	hostJvmArgs = { "Hosted game: extra Java options file", "Gives a hosted server an optional jvm.args file of extra Java settings: at most 4 KB, plain ASCII, at most 16 lines. It is applied after the game's own memory settings (-Xms and -Xmx)." },
	hotsaveIntervalSec = { "Hotsave Interval (s)", "Time between hot saves, in seconds (0 = stock, 1 second; 30 = 30 seconds). A crash can lose at least that many seconds of the world, and several times that when many chunks changed (the game writes at most about 10 chunks per hot save)." },
	jitMode = { "Java compiler mode", "Tiered is the game's own. c1play stops the heavy compiler after the world starts (fewer compile bursts on 4 cores, about 7 % less fps); c2idle gives it idle priority (Linux only); auto picks c1play on 4 cores or fewer." },
	jvmJson = { "Let PZ Butter edit the launcher file", "Writes Java start options into ProjectZomboid64.json for the next start. If that file has no memory limit of its own, it sets one of half your RAM. Unticking removes only the entries PZ Butter added, at once." },
	lightSwitchCheckMs = { "Light switch power check interval", "A light switch reuses its power answer for this many milliseconds (0 = stock; 250 is a quarter second at any frame rate), so a power change shows that late." },
	lightingBudget = { "Light updates per frame (map pieces)", "A lighting change refreshes the light info of at most this many map chunks a frame (oldest change first), and the rest follow on later frames instead of all in one frame; 0 = stock, all at once. 8 is the value to try." },
	lightingNewChunkBudget = { "New map pieces lit per pass", "A lighting pass lights at most this many never-lit map chunks (nearest the centre first); the others wait for the next pass. A big backlog (a load or a teleport) turns the limit off until all are lit. 0 = stock, all at once." },
	logDedupe = { "Drop repeated log lines", "A line printed again within 3 seconds is dropped and counted, and one summary line is printed every 3 seconds. Changes the log." },
	logoSkip = { "Skip the start logos", "The studio logos and the credits screen at game start are skipped." },
	demandPrio = { "Menu texture requests jump the queue", "At the menu, textures the game asks for load before the long queue behind the loading bar; work queued in bulk stays last. Off loads the game's own way." },
	vehicleWarm = { "Warm car textures at the menu", "While the menu is open, car textures load a few scripts at a time in the background, so loading a world does not decode them behind the loading bar. It steps aside when the texture budget fills or a menu click is waiting." },
	queryCache = { "Answer the options screen on the spot", "The texture-compression question is answered once instead of one blocking render-thread trip per ask, and an unchanged display-mode request is skipped the same way. Off asks the render thread every time." },
	luaStringPool = { "Fast Lua pattern matching while loading", "While the game loads, string pattern matching skips the engine's synchronized pointer pool. Off keeps the engine's pool." },
	tileJit = { "Compile tile definitions with the small compiler", "The big compiler bails out of the tile-definitions pass and takes about 12 seconds; the small compiler, with inlining into it disabled, takes about 4. Off compiles the game's own way." },
	tileGeoPrefetch = { "Parse tile geometry in the background", "tileGeometry.txt is parsed on a background thread from the start of boot and awaited where the engine would parse it inline. Needs the one-pass script parser." },
	lowerCpuMode = { "Use less processor in the background", "Sleeps after each main, lighting and render pass while the window is behind or the game is paused: 1 = paused or window behind, 2 = only when paused and window behind, 3 = always (frame cap by sleeping 1000/fps - spent - 2 ms), 4 = never. 0 = stock, no..." },
	present = { "Present & pacing", "Frame pacing, variable refresh, vblank, input latch and camera/zoom. Off: the game paces its frames as stock." },
	lighting = { "Lighting", "Faster lighting passes. Off: stock lighting." },
	bakes = { "Chunk textures & bakes", "Chunk texture redraws spread over frames, with their caches. Off: stock redraws." },
	cutaway = { "Cutaway, roofs & trees", "Faster cutaway, roof hiding and tree handling. Off: stock." },
	weather = { "Weather effects", "Cheaper rain, snow, fog and wind effects. Off: stock." },
	gpu = { "GPU submission", "Faster sprite and draw submission to the graphics card. Off: stock." },
	characters = { "Characters on screen", "Cheaper zombie and player model, animation and draw work. Off: stock." },
	visibility = { "Visibility & occlusion", "Faster line-of-sight and hidden-object checks. Off: stock." },
	entity = { "Entity update", "Distance-based update levels and parallel zombie update. Off: stock." },
	lookups = { "Fast lookups", "Faster internal lookups and caches. Off: stock." },
	streaming = { "World streaming", "Faster chunk streaming and hand-off. Off: stock." },
	sound = { "Sound", "Cheaper sound updates. Off: stock." },
	luaEngine = { "Lua engine", "Faster Lua calls, patterns and events. Off: stock." },
	logs = { "Logs & file writes", "Quieter log and fewer file writes. Off: stock." },
	ui = { "UI, map included", "Cheaper UI and map drawing. Off: stock." },
	launch = { "Launch flags", "Faster Java launch settings. Off: stock." },
	loadCache = { "Load from cache", "Caches that speed up loading. Off: stock." },
	loadParallel = { "Load in parallel", "Loading work done on background threads. Off: stock." },
	parsers = { "Faster parsers & decoders", "Faster file parsers and decoders. Off: stock." },
	bootScreens = { "Boot screens", "Skips waiting screens at start. Off: stock screens." },
	power = { "CPU & GPU power", "CPU and graphics card power handling. Off: stock." },
	memory = { "Memory & GC", "Memory and garbage collection handling. Off: stock." },
	server = { "Server & network", "Faster dedicated server and network work. Off: stock." },
	luaBudget = { "Merged LuaBudget", "The merged LuaBudget mod: its rules are in the Zomboid folder's LuaBudget.properties file. With no rules, it does nothing." },
	modClassReadAhead = { "Read mod Java classes ahead", "At the first frame a background thread loads the Java mods' classes (it does not start them), so the game does not stop to load them during play. Stops after 15 seconds, 8,000 classes or when free memory drops under 700 MiB. Not used on a machine with 2 or fewer cores." },
	lootDefer = { "Roll far container loot later", "Changes when loot appears. Containers far from you get their loot rolled from spare time of later frames instead of all while the chunk loads; nearby containers still roll at once. The same loot, a little later, with the random numbers falling in a different order. Single player only. Off: stock." },
	lootDeferNear = { "Loot defer: near distance (tiles)", "Containers this close to you always roll while the chunk loads, and a waiting container that you come this close to rolls at once. Needs the option above. Default 40." },
	fastDebugLua = { "Faster Lua in debug mode", "Only when the game runs with -debug. The Lua interpreter skips the debugger's per-instruction work (line and variable tracking) until a breakpoint is set, so mod Lua runs much faster in debug. The pause and step buttons do nothing until a breakpoint exists. Without -debug nothing changes." },
	luaErrorThrottle = { "Limit repeated Lua errors in the log", "Changes the log. An error from the same mod script line is printed in full the first 3 times, then counted, with one line every 100. The in-game error counter, popup and error list still get every one. Off in debug mode." },
	luaFeatures = { "Lua and mod handlers: on", "Untick to run every lua and mod handlers setting as in the unmodded game." },
	luaFileWriteThrottle = { "Batch repeated mod file writes", "Mod files rewritten often, such as heartbeat, ping and temp-log files, are held in memory and written later. Changes when files reach the disk." },
	luaLoadPrefilter = { "Skip map handlers with nothing to do", "An event handler that takes a map square is not called on a square like one it was seen to do nothing on, while everything it read is unchanged. 1 skip in 64 runs anyway. Needs a restart." },
	luaLoadStream = { "Add new map pieces in small steps", "A streamed chunk's join (its squares, mod events and loot pass) is cut into square-sized steps that run over the next frames within a time budget; the chunk is not drawn until its last step." },
	luaTickHz = { "Throttled Lua update rate", "Mod script update handlers run this many times a second when the frame rate is higher (0 = stock; 60 = about 60 times a second)." },
	modCompat = { "Conflicts with other Java mods", "Other Java mods that patch a game method PZ Butter replaces, or replace one PZ Butter patches. off; report (list them at start); auto (also switch those PZ Butter features off)." },
	modsFeatures = { "Other mods: on", "Untick to run every other mods setting as in the unmodded game." },
	noClickToStart = { "Start the game without a click", "The loading screen goes into the world by itself once loading is done, instead of waiting for a click (single player; a new game still waits for the intro unless noIntroWait is on)." },
	fastRejoin = { "Rejoin a server without a click", "When joining a multiplayer server, continue into the world by itself once the loading text is done. Holding Escape keeps the screen. Off by default." },
	noIntroWait = { "No wait for the new game start prompt", "The click-to-start prompt of a new game appears as soon as the world is loaded instead of after the 33 s intro (single player)." },
	noLoadingScreen = { "Plain black loading screen", "While a single-player world loads the screen stays plain black, and the fade-in from black on entry is skipped. Lighting updates run at 240 frames per second for the first three seconds. Errors and dialogs still show. Looks only: the world did not load faster in tests (121.8 and 123.5 s with it on, 113.3 and 118.1 s off)." },
	numberZombiesBlended = { "Zombies with smooth animation blending", "How many of the most relevant zombies get blended animations (0 = the game's 20). Fewer looks stiffer and costs less." },
	playerLosParallel = { "Check player sight on several cores", "The local player's sight pass asks each zombie's square 'could you see this / can you see this'; the frame workers answer those before the pass runs and the pass reads the stored answers (a square whose lighting would be refreshed is asked the stock way)." },
	metaEntitySaveSec = { "Entity data save interval on a server (seconds)", "How often a server writes the entity data file while chunks are being saved. 0 is the game's own once a second; a longer wait means fewer hitches on a busy server and up to that many seconds of entity changes lost in a crash. World saves and shutdown still save at once." },
	bloodRelevanceCull = { "Send blood splatters only to nearby players (server)", "A server sends a blood splatter only to players whose view covers the spot instead of to everyone, which saves network traffic on a busy server; a player far away does not see a splatter they could not see anyway." },
	statIdleGate = { "Gather server statistics less often when nobody reads them", "While Prometheus is off and no admin has asked for statistics, the server gathers its network statistics every 30 seconds instead of every second; the statistics console command then shows values up to 30 seconds old." },
	vehicleParkedSyncSec = { "Parked vehicle passenger updates (seconds, 0 = every second)", "How often a server and its players update the passengers of an empty parked vehicle that has not changed; 0 is the game's own once a second. A vehicle with somebody in it, or whose occupants just changed, still updates every second, so getting in or out is not delayed. Saves network traffic with many parked cars." },
	mpZeroDebugPing = { "Process network packets at once (multiplayer client)", "A multiplayer client holds each received packet for 5 ms before handling it, a leftover of a debug ping; with this on, packets are handled in the frame after they arrive, so answers from the server show up a few milliseconds earlier. The order of packets is unchanged." },
	downloadDeflateFast = { "Faster map compression on a server", "Map chunks sent to players are compressed at the fastest level instead of the default one: less server CPU for each chunk, somewhat more network traffic. Players receive the same data." },
	sqliteWal = { "Faster vehicle and player saves (write-ahead log)", "The vehicle and player databases keep a write-ahead log instead of truncating a journal at every commit, so saving many vehicles syncs the disk less often; a committed vehicle still survives a crash. While a world is open two extra files (vehicles.db-wal and vehicles.db-shm) sit beside the database: back up the whole folder, not the .db file alone." },
	presentPacing = { "Even out frame delivery", "Each frame's swap is held to a steady time after the game moment it shows (auto: with VRR). Low-lag: the hold is the 95th percentile of how late frames are ready, so only unusually early frames wait. clock: no frame waits; the simulation steps the predicted time between presents instead (changes simulation timing)." },
	qualityGovernor = { "Lower quality to hold the frame rate", "Lowers blood decals, puddles, the skybox and reflections in steps while the frame rate is under the target, and restores your settings afterwards. It changes how the game looks." },
	quietLog = { "Quieter log", "Hides known harmless game messages that PZ Butter already works around. Other lines print as before." },
	rainSplashesFast = { "Faster rain splashes", "Rain splashes skip idle squares. Same odds, less work per frame." },
	reflexBoost = { "NVIDIA maximum performance mode", "Sets NVIDIA's prefer-maximum-performance power mode while you are in a world." },
	reflexCapFps = { "Frame cap with VSync for low delay", "With vsync, the cap (0: auto, refresh - refresh^2/3600)." },
	reflexSleep = { "Pace frames by queue wait", "Each frame measures how long it waited in the queue, and the next frame starts that much later." },
	renderFeatures = { "Rendering: on", "Untick to run every rendering setting as in the unmodded game." },
	roofHideDebounceFrames = { "Carport roof change delay (frames)", "A carport roof's hide or show must hold for this many frames before it changes (0 = stock; 8), so it does not flicker." },
	separateParallel = { "Parallel zombie push-apart checks", "Before each update bucket the frame workers scan the zombies' push-apart neighbours (the nine squares, solid, same height, not walled off); each zombie then does the push arithmetic itself at its usual place from that short list, on live positions." },
	serverFeatures = { "Server and hosting: on", "Untick to run every server and hosting setting as in the unmodded game." },
	slackWork = { "Do delayed work in idle frame time", "With a frame cap, postponed jobs (map chunk hand-offs, script load steps) run in the spare time before the next frame, one at a time while they fit." },
	softHeapAdaptive = { "Adjust Java's soft memory limit", "Moves the soft memory limit with loading and with how much memory the game keeps in use. It can cost frame time." },
	soundFeatures = { "Sound: on", "Untick to run every sound setting as in the unmodded game." },
	soundTickHz = { "Zombie and ambient sound update rate", "How many times a second ambience and zombie sound settings refresh (0 = stock; 60 refreshes them 60 times a second)." },
	squareDefer = { "Spread other mods' map loading work", "Other mods' chunk and square handlers run a little later, nearest chunk first, under a small per-frame budget, so a fast drive does not turn a run of fresh chunks into one long tick." },
	systemFeatures = { "CPU, GPU and memory: on", "Untick to run every cpu, gpu and memory setting as in the unmodded game." },
	texCompress = { "Compress textures on load", "Textures are compressed (BC3) in the background instead of on the drawing side. Only applies when the game's texture compression is on." },
	translucentTilesInChunkTexture = { "Bake fences and signs into chunk textures", "Fences, railings, signs and wall decorations are drawn into the chunk textures instead of every frame." },
	treesInChunkTexture = { "Bake trees into chunk textures", "Trees that are not fading or being cut away are drawn into the chunk textures instead of every frame." },
	uiFeatures = { "Windows and menus: on", "Untick to run every windows and menus setting as in the unmodded game." },
	uiRetained = { "Reuse unchanged UI windows", "A window that read nothing new since its last frame is drawn from its saved draw list." },
	vblankLock = { "Start frames just before vblank", "With vsync, frames start a measured time before the screen refresh. Tested on X11 with NVIDIA." },
	vsyncAdaptive = { "Adaptive vsync", "When a frame is late, it tears instead of waiting a full refresh." },
	vrrCap = { "Cap just under the refresh rate on VRR panels", "with VRR, uncapped or above the panel's max caps at refresh - refresh^2/3600." },
	luaBudgetFps = { "Frame rate target for the Lua skipping", "The frame rate the merged LuaBudget aims to keep (10 to 240). When the game thread's work per frame goes over 1000 divided by this, its rules start skipping handlers. 0 uses targetFps from LuaBudget.properties. A rule with its own fps keeps it. Applies within a second, no restart." },
	zombieStride = { "Tripping Zombies handler every 6th update", "with luaBudget on and the Tripping Zombies fix mod loaded, that mod's per-zombie handler runs once in 6 of a zombie's own updates; a zombie with a fall, knockdown or unstick pending runs every update. In tests (3 pairs): typical frame 6.2 % faster, slowest 1 % of frames 3.4 % slower." },
	glassTilesPerFrame = { "Keep glass tiles per frame", "with translucentTilesInChunkTexture, glass tiles stay per frame so characters behind them stay visible." },
	translucentCharacterGate = { "Redraw see-through tiles near characters", "Needs the chunk-picture option for see-through tiles. A see-through tile stays drawn each frame while a player or zombie stands behind it, so what it hides stays right; every other one is drawn into the chunk picture. Walking zombies make nearby pictures redraw, which costs speed." },
	luaBake = { "Compile used Lua functions after the world starts", "After the world starts, a background thread compiles the Lua functions the game used (most used first, up to a size cap) to Java for later launches. Costs CPU for a while on the first launch with a new mod list. Needs the option above; off by default until it is measured." },
	luaBakeMaxMb = { "Size cap of the Lua compile pass (MB)", "The compile pass after the world starts stops once its classes pass this many megabytes (most used functions first). Needs the compile pass." },
	luaJitCachedThreshold = { "Entries before a cached Lua class installs", "A Lua function whose compiled class is already cached installs it after this many entries instead of 1,000. 1 = at the first entry. Needs the compile option." },
	gcMode = { "Garbage collector for the next launch", "stock = the launcher's own, g1 = G1 in every launcher entry that selects ZGC (also stops Viewpoint's memory-manager window), auto = G1 only at 4 logical cores or fewer. Needs the launcher-file option. Applies on the next launch." },
	luaTickModsCapped = { "Lua tick: mods to slow down", "Mod ids (comma separated) whose handlers luaTickHz may run less often. Needs the Lua tick rate option." },
	luaTickModsEveryFrame = { "Lua tick: mods that always run", "Mod ids (comma separated) whose handlers always run every frame. Needs the Lua tick rate option." },
	uiSlackBudget = { "UI slack budget", "room = the plain frame-time room, ema = the room from the average base work of the game step. Needs the UI slack option." },
	luaJit = { "Compile busy Lua functions to Java", "Lua functions the game has run 1,000 times are compiled to Java code on a background thread. Results and errors stay the same. Needs a restart. Off by default: in tests Lua cost the same share of CPU with it on or off (no gain)." },
	persistentVbo = { "Persistently mapped sprite buffers", "the sprite and puddle ring buffers keep persistently mapped storage (OpenGL 4.4) instead of new storage and a map per 64 KB batch." },
	inputLatch = { "Fresh input poll at frame start", "Reads keyboard, mouse and controllers again when a frame starts, not right after the previous frame was shown, so input is newer when the frame uses it. Costs about 0.6 % of frame time in tests; the latency gain is not measured yet." },
	fileThreads = { "File thread pool width", "width of the file thread pool (0 = stock 2-4; -1 = Lugli's rule: 0 when cores < 6, else cores minus 2, 5-12; raised only, not reverted after the load)." },
	animFolderScope = { "Skip animation folder walks on roots without them", "the walk for each animation state folder runs only on roots that listed that state in the same load; roots without it are skipped for that load only (the listing itself verifies each checked folder)." },
	bootDirCache = { "Answer boot folder lookups from a listing", "during boot, worker threads list every active mod folder once and the game's folder, path and attribute questions are answered from that list." },
	bootCanonCache = { "Remember mod folder paths (Proton)", "under Proton, the full paths of mod folders are kept between boots and reused while the folders are unchanged; each one costs about 3 ms under Wine. No effect on Windows." },
	bootNativeList = { "List mod folders with Linux tools (Proton)", "under Proton, the boot folder listing comes from one Linux find run instead of thousands of Wine file calls; a folder it cannot list is listed the normal way. Needs the boot folder listing above. No effect on Windows." },
	zbPatchBatch = { "Prepare Java mod patches in one step", "ZombieBuddy prepares each Java mod's patch classes in one step instead of one per class; each step pauses the game, and the pause grows with the number of loaded classes. Same patches as without it." },
	aotCache = { "Java startup cache (AOT)", "A Java AOT cache of one whole session, recorded on one launch and used on the following ones (needs jvmJson)." },
	mipmapArrays = { "Texture mip levels on plain arrays", "texture mip levels and the alpha premultiply are computed on plain arrays instead of byte by byte on the native buffers." },
	texMipsGpu = { "Build texture mip levels on the graphics card", "with mipsOnLoader, a picture's smaller copies are built on the graphics card instead of the loading thread (OpenGL 4.3)." },
	lightingFlush = { "Refresh waiting lighting chunks before the next pass", "with lightingBudget, the chunks still waiting are refreshed just before the next lighting pass, so a fast drive does not leave dark patches; costs the spike back on those frames." },
	treeRebakeLazy = { "Redraw tree chunk textures lazily", "with treesInChunkTexture, a tree that turns see-through or fades only dirties its chunk texture when it leaves the bake; fade starts and ends that do not change whether the bake holds it are skipped, and a tree returning to the bake is drawn per frame until the next check, then the chunk is redrawn once." },
	treeCutawayReach = { "Longer tree cutaway reach", "with treeRebakeLazy and treesInChunkTexture, a tree the cutaway would make see-through stays in the chunk texture until its sprite box comes within 256 pixels of the cutaway mask's marked area; far trees are drawn as opaque ones." },
	uiSlack = { "Window redraws only within the frame-cap slack", "with a frame cap (slackWork), hover- and motion-driven window redraws are done only while their cost fits the time left before the cap; a held back window redraws once 1/60 s has passed." },
	reflexBoostAdaptive = { "Release max-performance GPU clock under light load", "with reflexBoost, hold prefer-maximum-performance only while the GPU frame time is above 70 % of the frame interval and release it after 2 s under 50 %, so a menu, a pause or a light scene does not pin the clock." },
	vblankLockFrame = { "Start the frame earlier before vblank", "with vblankLock, the delay moves earlier: the render thread waits before it takes the next game frame (which opens the game thread's slot) until the next vblank minus the time a frame needs from release to swap (p95 of the last 120, plus 1 ms), so the frame starts on fresher input and still makes the flip." },
	zombieAnimDistantChasing = { "Also skip distant chasing zombies", "distant zombies that are chasing or thumping may skip too; attacking, hit, highlighted and aimed-at ones never do." },
	texCompressLarge = { "Compress large textures too", "with texCompress, textures of at least 512x512 are also compressed when the game would upload them uncompressed (fonts, cursors, UI, icons, masks, noise and lookup tables are left alone)." },
	texCompressBc7 = { "Use BC7 instead of BC3 texture blocks", "with texCompress, blocks are BC7 instead of BC3: the same memory, finer colour, slower to encode." },
	workshopAutoInstall = { "Auto-confirm Workshop downloads when joining", "On a multiplayer join, presses the install button on the Workshop confirm screen once the items show their details. Only when no error showed and the downloads stay under 3 GB. Holding Esc keeps the screen open." },
	worldFeatures = { "World streaming and saves: on", "Untick to run every world streaming and saves setting as in the unmodded game." },
	shaderBinaryCache = { "Cache compiled shaders (first-start check pending)", "Keeps the compiled shader programs of the game and the mods in Zomboid/cache/pzbutter-shaders so the next start loads them instead of compiling. A new graphics driver or a changed shader compiles again." },
	vehicleSmooth = { "Smooth vehicle physics", "While frames come evenly (a cap or vsync that holds), the vehicle physics step rate is the smallest multiple of the frame rate that is at least 100 Hz, so driving does not judder. Uneven frames and multiplayer keep 100 Hz. Bumps from bodies under a moving car grow with the step rate." },
	wovenJar = { "Cache patched game code (read warning)", "!!! WARNING: before removing PZ Butter or ZombieBuddy, turn this off and start the game once, or delete Zomboid/pzbutter/woven/woven.jar." },
	xmlPathCase = { "Linux: fix wrong letter case in file paths", "Native Linux only. When an animation or other XML file names another file in the wrong letter case, PZ Butter looks for the one file that differs only in case. Does nothing under Proton or Windows." },
	zombieAnimDistantSkip = { "Animate distant zombies less often", "Zombies farther than zombieAnimDistantTiles from every player refill their bone matrices on one of every zombieAnimDistantEvery of their own updates (staggered); movement, events and the animation clock stay stock." },
	zombieBoneSkipOffscreen = { "Animate off-screen zombies less often", "With one local player (split screen: off), zombies off screen refill their bone matrices on one of every zombieBoneSkipOffscreenEvery of their own updates; rules as zombieAnimDistantSkip. Off until the in-game check." },
	zombieFovAwareness = { "Zombies need line of sight to notice you", "Zombies ignore targets outside a 90-degree cone in front of them. This changes which zombies notice you." },
	zombieLodFixed3d = { "Most zombies drawn as 3D models", "Changes the simulation. At most this many zombies are drawn as 3D models, the rest as flat sprites that update less often, as the game does past 510 (0 = the game's 510)." },
	zombieModelAddBudgetUs = { "Zombie Model Add Budget (µs)", "Changes the simulation for a few frames. Time in microseconds per frame for zombies getting their 3D model; past that limit they stay sprites a frame longer (0 = no limit, as the game)." },
	zombieSimLodTiles = { "Update zombies less beyond this distance", "Changes the simulation. Zombies and animals farther than this many tiles from every player update less often, one step more than the game's 30/60/80 steps (0 = off)." },
	zombieSpotFast = { "Stop early when a zombie cannot spot", "A zombie whose spot chance is already zero skips the rest of the modifier chain, the vehicle test and the random roll (one fewer draw from the shared generator)." },
	zoomEaseMs = { "Smooth zoom duration (ms)", "A mouse-wheel zoom takes this many milliseconds on a smooth curve at any frame rate (0 = the game's fixed step per frame)." },
	mipTailStreaming = { "Stream large world textures on demand", "Tracks large non-UI world and mod textures by last-bound frame, demoting cold textures under host memory pressure and reloading them asynchronously on next bind." },
	ghostChunk = { "Two-phase chunk streaming while driving", "While driving above 25 km/h, keeps the visual shell immediate and defers simulation hydration (stories, animals, grass, blood) for off-corridor chunks, discarding it if unloaded before approached." },
	kinematicCoast = { "Kinematic coasting for distant open-space zombies", "Smoothly dead-reckons distant calm open-space zombies across collision-free horizons (4-20 frames), skipping full state-machine ticks until the horizon ends or a player approaches." },
	bindlessMdi = { "GPU-driven bindless multi-draw batching", "Batches translucent tile draws using GL_ARB_bindless_texture and multi-draw indirect on OpenGL 4.4+ drivers (auto-disables cleanly on unsupported drivers)." },
}

-- Each tooltip: what it does, its default, then when the change applies.
local function tooltip(key, text, tail)
	local default = PZButter.settingDefault(key) and "on" or "off"
	return text .. " Default: " .. default .. ". " .. tail
end

local function split(csv)
	local out = {}
	for word in string.gmatch(csv, "[^,]+") do out[#out + 1] = word end
	return out
end

local MODE_NAME = { off = "Off", on = "On", auto = "Auto", report = "Report only" }

-- A number box takes digits (and a leading minus where the range goes below zero). The page makes the box after
-- addTextEntry and stores it in option.element, so that assignment is where the filter goes on.
local function numbersOnly(option, signed, lo)
	local box
	setmetatable(option, {
		__index = function(_, k) if k == "element" then return box end end,
		__newindex = function(t, k, v)
			if k ~= "element" then rawset(t, k, v) return end
			box = v
			if not v then return end
			if lo >= 0 and v.setOnlyNumbers then v:setOnlyNumbers(true) end
			v.onTextChangeFunction = function(_, entry)
				local text = entry:getInternalText() or ""
				local digits = string.gsub(text, "%D", "")
				local clean = ((signed and string.sub(text, 1, 1) == "-") and "-" or "") .. digits
				if clean ~= text then entry:setText(clean) end
			end
		end,
	})
end

-- keys the game reads again while it runs (no restart)
local LIVE = { luaBudgetFps = true }

-- The page's rows come from Java (Keys.pageRows), in page order: a section title per group, its switch, its trade-offs.
local rows = {}
for line in string.gmatch(PZButter.settingRows and PZButter.settingRows() or "", "[^\n]+") do
	local kind, key, rest = line:match("^(%w+)\t([^\t]+)\t(.*)$")
	if kind == "title" then
		rows[#rows + 1] = { kind = "title", label = rest }
	elseif kind == "flag" then
		local t = TEXT[key] or { key, key }   -- a key without a name shows its own id
		rows[#rows + 1] = { kind = "flag", key = key, label = t[1], tip = tooltip(key, t[2] or key, "Restart to apply.") }
	elseif kind == "num" and PZButter.settingRange then
		local lo, hi = PZButter.settingRange(key)
		if lo then
			local t = TEXT[key] or { key, key }
			rows[#rows + 1] = { kind = "num", key = key, label = t[1] .. string.format(" [%d to %d]", lo, hi), lo = lo, hi = hi,
				tip = t[2] .. " Default: " .. PZButter.settingDefaultText(key) .. (LIVE[key] and "" or ". Restart to apply.") }
		end
	elseif kind == "mode" and PZButter.settingChoices then
		local choices = PZButter.settingChoices(key)
		if choices then
			local t = TEXT[key] or { key, key }
			rows[#rows + 1] = { kind = "mode", key = key, label = t[1], choices = split(choices),
				tip = t[2] .. " Default: " .. PZButter.settingDefaultText(key) .. ". Restart to apply." }
		end
	end
end

-- the game runs option text through String.format: a bare % in a name or tip throws and the page is lost (found in the 2026-11-29 S4 run)
local function esc(s) return (s:gsub("%%", "%%%%")) end
local opts = PZAPI.ModOptions:create("PZButter", "Butter Smooth Frames")
-- first on the page, large and red (user, 2026-11-28); the text panel reads these tags
opts:addDescription(" <SIZE:large> <RGB:1,0.15,0.15> WARNING: READ BEFORE USING wovenJar OR aotUnsigned <LINE> "
	.. "1. Before you remove PZ Butter or ZombieBuddy with wovenJar on, turn wovenJar off and start the game once. "
	.. "Otherwise the game will not start. If that happens, delete Zomboid/pzbutter/woven/woven.jar or let Steam verify the game files. <LINE> "
	.. "2. aotUnsigned starts the game without the game's signature, and the game then reports its jar as unverified. "
	.. "To join servers with the stock game jar, write -aotUnsigned into the overrides line of Zomboid/PZButter.properties and restart the game. <LINE> <RGB:1,1,1> <SIZE:medium> ")
for _, row in ipairs(rows) do
	local key = row.key
	if row.kind == "title" then
		opts:addTitle(esc(row.label))
	elseif row.kind == "flag" then
		local option = opts:addTickBox(key, esc(row.label), PZButter.setting(key), esc(row.tip))
		option.onChangeApply = function(self, v)
			local applied = PZButter.setFromUi(key, v and "true" or "false")   -- a boolean back from Java
			if applied ~= v and self.element ~= nil then
				self.element:setSelected(1, applied)   -- rejected: the tickbox goes back to the stored value
			end
		end
	elseif row.kind == "num" then
		local option = opts:addTextEntry(key, esc(row.label), PZButter.settingValue(key), esc(row.tip))
		numbersOnly(option, row.lo < 0, row.lo)
		option.onChangeApply = function(self, text)
			local stored = PZButter.setValueFromUi(key, text)   -- Java clamps to the range and returns what it kept
			if stored ~= nil and self.element ~= nil then self.element:setText(stored) end
		end
	else
		local current = PZButter.settingValue(key)
		local option = opts:addComboBox(key, esc(row.label), esc(row.tip))
		for _, choice in ipairs(row.choices) do option:addItem(MODE_NAME[choice] or choice, choice == current) end
		option.onChangeApply = function(self, index)
			local stored = PZButter.setValueFromUi(key, row.choices[index])
			if stored ~= row.choices[index] and self.element ~= nil then
				for i, choice in ipairs(row.choices) do
					if choice == stored then self.element.selected = i end   -- rejected: back to the stored choice
				end
			end
		end
	end
end
