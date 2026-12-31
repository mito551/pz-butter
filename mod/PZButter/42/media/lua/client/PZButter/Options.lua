-- Options page (Plan 19 Task 6; Plan 38 T7: built from Java's row list): the general dropdowns, the crowd engine switch, then per group
-- its trade-offs. The values live in Zomboid/PZButter.properties: read from Java every time the page or the game asks (fromFile),
-- written through it on Accept. The game also saves them in ModOptions.ini and reads that back before it draws the page; those values
-- are ignored, or the page would show old ticks after the settings file changed. A write the key rejects keeps the old value and the
-- tick box goes back to it. Every change applies at the next game start.
local api = PZAPI and PZAPI.ModOptions
if not api or not PZButter or not PZButter.setting or not PZButter.setFromUi or not PZButter.settingDefault then return end

-- Per row: its name and what it does. The page adds the setting's own name to the first (the README and the Workshop page use it) and
-- the default to the second. Say what a player notices or pays, and name a loss we measured.
local TEXT = {
	-- general
	bootScreen = { "Start screen", "Which loading screen shows the progress of the game start: this mod's or the one of Lugli - Fast Loading. Shown only while that mod is installed." },
	preset = { "Machine preset", "Adjusts a few settings you have not changed yourself. Low: for a weak PC. Balanced: in between. Frame rate: for the most frames. Auto: picks low or balanced from your memory and processor." },
	modCompat = { "Conflicts with other Java mods", "What happens when another Java mod changes the same part of the game. Report only: the conflicts are listed in the log. Auto: this mod's part is also switched off, which cost about 20 % of the frame rate in our test with many mods. Off: nothing." },
	jitMode = { "Java compiler", "How Java speeds up the game's code while you play. Normal: the game's own way. Light: the heavy compiler stops after loading, which is steadier on 4 cores but costs about 7 % of the frame rate. Idle: it runs only while the processor is free (Linux only). Auto: Light on 4 cores or fewer." },
	luajitMode = { "Script engine", "Who runs the mods' scripts. Auto and on: the mod pz-luajit. Off: this mod's own script engine, from the next start. Shown only while pz-luajit is installed." },
	zbsKeyCacheHours = { "Remember mod signatures, hours", "At every start Steam is asked for the signing keys of each Java mod's author. This keeps the answers for up to 6 hours, so a restart waits less. Every mod is still checked at every start, but a key its author withdrew stays trusted that long." },
	horde = { "Crowd engine", "Another way to handle big crowds, adapted from pz-horde by holydrug (MIT licence): zombies share animation work, and far ones are drawn and updated in a simpler way. Still being tested. Its parts have their own settings in Zomboid/PZButter.properties." },
	-- frame delivery
	presentPacing = { "Even out frame delivery", "Shows the frames at steady intervals, so movement looks smoother at the same frame rate. Auto: only on a screen with variable refresh (G-Sync, FreeSync). Clock: no frame waits, the game's clock is evened out instead, which changes its timing slightly." },
	vsyncAdaptive = { "Adaptive vsync", "With vsync on, a late frame is shown at once, with a tear, instead of waiting for the next screen refresh." },
	reflexSleep = { "Less input delay", "Each frame starts a little later, by the time finished frames would only have waited. What you do shows up sooner." },
	reflexBoost = { "NVIDIA: full speed in a world", "NVIDIA cards only: asks the driver for its maximum performance mode while you are in a world. Uses more power." },
	vblankLock = { "Start frames just before the refresh", "With vsync on, each frame starts a measured time before the screen refreshes, so it shows newer input. Tested only on Linux (X11) with an NVIDIA card." },
	driveLookSmooth = { "Smooth camera while driving", "While you drive, aim or pan, the camera moves at the same speed at every frame rate. The ground still moves in whole pixels, so it can shift a little against cars and trees." },
	cameraScreenPixels = { "Finer camera steps when zoomed in", "Zoomed in, people, cars, trees and shadows follow the camera in whole screen pixels. The ground keeps its larger steps." },
	slackWork = { "Do postponed work in spare time", "Only with a frame cap: postponed jobs, such as adding new map pieces, run in the time left before the next frame." },
	-- system
	logFileBuffer = { "Write log files in batches", "Lines for the files in the Logs folder are written about 13 times a second instead of one by one. After a crash the last moment can be missing." },
	gcForced = { "Force memory cleanups", "Asks Java for a full memory cleanup at the main menu, after a world loads and when memory is short. Each one can freeze the game for a moment." },
	-- start and loading
	debugDumpSkip = { "Skip the game's debug lists", "The game no longer writes AllRecipes.txt and WorldDictionaryReadable.lua, so starting and saving get a little shorter. Leave this off if you make mods and read those files." },
	wovenJar = { "Cache patched game code", "WARNING: before you remove ZombieBuddy, turn this off and start the game once. Otherwise the game will not start until Steam has verified the game files. It saves the game's code as the mods change it, so later starts load it from one file. While it is used, the game reports its files as unverified. Needs jvmJson. The gain differed between our tests." },
	luaLoadPrefilter = { "Skip map scripts with nothing to do", "When a map square loads, a mod's script that did nothing on such a square before is not called for it. 1 in 64 is called anyway as a check. If a mod misses something on new map pieces, turn this off." },
	modClassReadAhead = { "Load Java mods' code early", "Right after the start a background thread loads the code of your Java mods, so the game does not stop for it while you play. No gain measured so far." },
	animFolderMissing = { "Skip missing animation folders", "Animation folders a mod does not have are skipped, and so is the error each of them wrote to the log. In an older test loading took a little longer with it." },
	animFolderScope = { "Search fewer animation folders", "While animations load, a folder is searched only in the mods that listed it." },
	workshopAutoInstall = { "Confirm Workshop downloads", "When you join a server that needs Workshop mods, the install button is pressed for you, if no error showed and the download is under 3 GB. Hold Escape to decide yourself." },
	bootDirCache = { "Remember mod folders at start", "At the start all mod folders are listed once and remembered. Does nothing on native Linux. In our tests the start took about 5 seconds longer with it." },
	jvmJson = { "Edit the launcher file", "From the next start the game may use more memory than its usual 3 GB, unless you set a limit yourself: half of your RAM, or up to 5 GB on a PC with 16 GB or less. With many mods 3 GB can run out, and the game closes. Adds this and other start options to ProjectZomboid64.json. wovenJar needs it. Unticking removes only what this mod added." },
	aotCache = { "Java startup cache", "One start saves the loaded Java code to a file and the next ones read it from there. It is meant to shorten loading, not to raise the frame rate, and is made again when the game or a mod changes. Needs jvmJson, and wovenJar or aotUnsigned to hold the game's own code." },
	aotUnsigned = { "Start from an unsigned copy", "WARNING: the game then reports its files as unverified. Only with aotCache: the game starts from a copy of its main file without the signature, because Java saves no code from a signed file. To go back to the game's own file, turn this and wovenJar off and restart." },
	noIntroWait = { "Skip logos and intro waits", "Skips the studio logos at the start. In a new game you can click to begin as soon as the world is loaded, not only after the intro." },
	noClickToStart = { "Enter the world without a click", "Single player: once loading is done, the game goes straight into the world. A new game still waits for the intro unless noIntroWait is on." },
	fastRejoin = { "Join a server without a click", "When you join a server, the game goes into the world by itself once loading is done. Hold Escape to keep the click." },
	noLoadingScreen = { "Plain black loading screen", "Single player: the screen stays black while the world loads, and the fade-in is skipped. It only changes the look: in our tests loading took a few seconds longer." },
	joinProgressBar = { "Say when a server stops sending", "While you join a server, a line appears when no map data has arrived for 5 seconds." },
	-- scripts
	errorBoxOff = { "Hide the red error counter", "The red error counter on the screen is not drawn. Errors are still written to the log." },
	luaJit = { "Compile busy scripts to Java", "Script functions that ran 1,000 times are turned into Java code in the background. In our tests the frame rate was 4 to 15 % lower with it." },
	luaCompactTables = { "Smaller script tables", "The tables of the game's and the mods' scripts take about a third of the memory." },
	fastDebugLua = { "Faster scripts in debug mode", "Only when the game runs with -debug: scripts run much faster. The pause and step buttons do nothing until you set a breakpoint." },
	luaMinuteSpread = { "Spread the mods' every-minute work", "What mods do every game minute, or every ten, runs over the next frames instead of all in one. Same order, a few frames later." },
	luaHeavyTicks = { "Hold heavy mod ticks while driving", "Learns slow mod OnTick handlers at runtime and holds them to an 80 to 100 ms cadence while driving with chunks arriving and slow frames. Vanilla scripts and vehicle mods are untouched." },
	-- windows
	invTooltipCache = { "Measure item tooltips less often", "The size of an item's tooltip is worked out at most four times a second. No gain measured." },
	-- picture
	weatherFxAuto = { "Half-size weather when the GPU is busy", "While the graphics card is the limit, rain, snow and fog are drawn at half size and stretched, with softer edges. Full size again after 3 calm seconds." },
	treesInChunkTexture = { "Bake trees and fences into the map", "Trees, fences, railings, signs and wall decorations are drawn into the saved map pictures instead of every frame. No clear gain in our tests." },
	driveTreeCutaway = { "See-through trees: the game's rule", "On: while you drive, every tree near the car turns see-through, as in this version of the game. Off: the rule of Build 42.20." },
	bakeScheduler = { "Spread map redraws over frames", "Saved map pictures are redrawn over several frames; until its turn a piece shows its last picture. New pieces and changed objects are drawn at once. In our tests there was no gain, and objects could flicker." },
	vpFloorBc = { "Viewpoint: smaller floor textures", "Only with the mod Viewpoint: its floor textures are kept compressed and take a quarter of the graphics memory." },
	vpServerExtraFrames = { "Viewpoint: extra frames on servers", "Only with the mod Viewpoint, in first and third person: on a server the game runs 30 steps a second and Viewpoint draws extra frames in between, as in single player. New and hardly tested. Switch it off if other players or zombies move oddly." },
	qualityMayLower = { "Lower the quality under load", "While the frame rate is under the target, blood, puddles, the sky and reflections are lowered in steps. Your own settings come back when it recovers. Off: they stay as you set them." },
	texCompressQualityGate = { "Check compressed textures", "A texture that would look clearly worse compressed stays uncompressed. After three of them nothing more is compressed until the next start." },
	mipmapArrays = { "Smaller texture copies: plain arrays", "Works out the smaller copies of each texture in plain memory instead of byte by byte. No gain in our tests." },
	-- sound
	corpseFliesCap = { "Limit the flies on corpse piles", "CHANGES THE GAME. Flies around a corpse pile are counted up to 12, so bigger piles also make you less sick." },
	audioLimiter = { "Soften very loud sounds", "Loud peaks are held under a ceiling. This changes what you hear. The ceiling is audioLimiterCeilingDb in Zomboid/PZButter.properties." },
	-- zombies
	zombieFovAwareness = { "Zombies see only what is in front", "CHANGES THE GAME. A zombie does not see you outside a 90 degree cone in front of it. No gain in speed measured." },
	zombieBoneSkipOffscreen = { "Animate unseen zombies less often", "Zombies outside the screen update their pose less often. Not in split screen. No gain measured." },
	entityUpdateParallel = { "Update zombies on several cores", "Zombies are updated on several processor cores at the same time. Players, animals, cars and corpses stay on the main one. After an error it switches itself off until the next start." },
	zombieSpawnSpread = { "Spread out arriving hordes", "Arriving zombies are created and dressed a few per frame, so a horde does not cause one long stutter. Zombies near you appear at once, the others up to 3 seconds later. Single player." },
	zombieLodDynamic = { "Less zombie detail when it is slow", "While frames are slow, fewer zombies get a full 3D model and smooth animation. Distant zombies always animate less often." },
	zombieSimLodDrive = { "Lower distant zombie updates while driving", "CHANGES THE GAME. While driving or in a horde with slow frames, updates distant zombies half or a quarter as often (16 and 32 tiles driving, 22 and 45 in a horde), respecting each zombie's minimum level." },
	kinematicCoast = { "Simpler walk for distant zombies", "Calm zombies more than 12 tiles away on open ground walk on for 4 to 20 frames without their full update. It ends when a player comes near." },
	vehicleChunkGuard = { "Do not freeze cars on trailing map edges", "While you drive above 5 km/h, your car only requires the map piece under it and the pieces ahead and beside it to stay active, instead of freezing on a piece unloading behind it. Also skips repeated chunk checks across multiple physics substeps in the same frame." },
	vehiclePartSpread = { "Spread parked cars' every-minute scripts", "Parked, empty cars with the engine off run their every-minute Lua part updates over 16 frames instead of all in one frame, keeping the exact elapsed time, and cache their Lua function lookups." },
	-- world
	sqliteWal = { "Faster vehicle and player saves", "Saves wait for the disk less often. What was saved still survives a crash. While a world is open there are extra files next to vehicles.db: always back up the whole save folder, not that file alone." },
	lootDefer = { "Fill far containers later", "CHANGES THE GAME. Containers far from you get their loot over the next frames instead of all at once, so the random loot comes out differently. Containers near you are filled at once. Does nothing when you play on a server." },
	squareDefer = { "Spread the mods' map loading work", "What other mods do with new map pieces is spread over the next frames, nearest first, so a fast drive stutters less." },
	driveStrength = { "Driving smoothing strength", "Scales driving map-load and tick-hold budgets together unless overridden in PZButter.properties: 1 smoothest, 2 balanced, 3 fast catch-up." },
	chunkHandoffOrder = { "Prioritize road chunks on handoff", "Single player: reorders ready map pieces so nearby urgent pieces and pieces ahead of the car finish first." },
	chunkHandoffRest = { "Rest one frame after heavy chunk joins", "Single player: skips chunk handoff for one frame after a heavy join or map scroll when no nearby chunk is urgent and the queue is small." },
	vpChunkPacer = { "Viewpoint: pace arriving map pieces", "Only with the mod Viewpoint: caps how long Viewpoint spends taking in new map pieces each step, stopping bursts of overdue pieces on slow driving steps. The first piece and the road right in front of the car still come in at once." },
	vpDriveAhead = { "Viewpoint: keep look-ahead locked at high speed", "Only with the mod Viewpoint: keeps Viewpoint's mesh look-ahead from resetting to zero on fast drives or hitches, and feeds it the car's actual movement velocity." },
	vpFarDrivePace = { "Viewpoint: throttle far horizon while driving", "Only with the mod Viewpoint: limits far-world updates to 0.5 ms per frame above 50 km/h while more than 12 nearby 3D map meshes are waiting to build." },
	vpBudgetHysteresis = { "Viewpoint: hold nearby meshes briefly when turning", "Only with the mod Viewpoint: keeps nearby 3D meshes (within 24 tiles or ahead of the car) and recently seen out-of-view meshes for 2 seconds instead of immediately evicting and rebuilding them when turning or looking around." },
	driveCorridorLead = { "Load the map along the car's travel direction", "While you drive, the loaded map area and its loading order look ahead along the car's movement instead of where your character faces, stay clamped so at least two map pieces remain loaded behind the car, and alternate north-south and east-west shifts on diagonal roads." },
	mpChunkPipeline = { "Multiplayer: deeper map download pipeline", "In multiplayer, keeps up to 64 map pieces requested at once (refilling below 48 instead of 40/20) and lets a fast car request map pieces further ahead along its travel direction." },
	vehicleSpawnPace = { "Pace parked car spawns while driving", "Above 30 km/h, when a newly loaded map piece holds several parked cars, the first appears at once and the rest appear one per frame to avoid a chunk-join hitch. Cars with people in them always appear at once, and everything flushes on save." },
	vehicleSmooth = { "Smooth car movement", "While the frame rate is steady (a frame cap or vsync), car physics run in step with the frames; while it is not, in finer steps. Driving judders less. Does nothing in multiplayer." },
	physicsStepHz = { "Car physics step rate (Hz)", "Fixed vehicle physics step rate in single player. Auto uses 400 Hz when frames are uneven with Smooth car movement on, or the game's 100 Hz otherwise. Lower rates (100 to 120) reduce substeps on slow frames." },
	physicsHitchClamp = { "Cap physics catch-up after hitches", "After a frame stutter, caps vehicle physics to at most 4 substeps per frame (40 ms) in both single player and multiplayer, draining up to 100 ms smoothly over the next frames instead of spiraling." },
	centerFirstLoad = { "Load the area around you first", "The map around you loads first, and you can play while the rest still loads. Single player." },
	vehicleSaveBatch = { "Save vehicles together", "The vehicles of one save are written in one go, which stutters less. If the game crashes during that moment, the changes to all of them are lost, not only to one." },
	ghostChunk = { "Load the map in two steps on a drive", "Above 25 km/h, map pieces beside your route get only their look at first. Stories, animals, grass and blood follow when you come near, and are left out when you drive past." },
	-- servers
	bloodRelevanceCull = { "Less network work", "For servers: blood goes only to players who can see it, unused statistics are gathered every 30 seconds, and map data is compressed faster but gets a little bigger. For players: packets are handled 5 ms sooner." },
	serverQuitFast = { "Stop the server faster", "A stopping server waits one second after telling the players to leave instead of five, and not at all when nobody is connected." },
	serverSaveNoPause = { "Do not freeze players during saves", "Players are no longer paused while the server saves for longer than 600 ms. What they do in that time may only be stored by the next save." },
	serverCellsAhead = { "Load the map ahead of fast cars", "For servers: the parts of the map a fast car reaches in the next four seconds are read early, so other players feel less of a hitch. A few parts are read for nothing when the car turns." },
	netSendNow = { "Send network packets at once", "In multiplayer your game sends its packets right away instead of with the next network tick. Slightly more traffic, slightly quicker answers." },
	outfitPreload = { "Load zombie clothes at server start", "The server reads all zombie clothing files while it starts, not when the first zombie wears them. The start takes longer, play stutters less." },
	playerDbBatch = { "Save all players in one go", "For servers: players saved together share one write to the disk. If the server crashes during that write, the last save of all of them is missing." },
	serverDownloadPriority = { "Send road chunks first to driving players", "For servers: accepts and prioritizes map requests ahead of a fast car, and prepares the next batch of map pieces while the previous batch is being compressed and sent." },
	serverParallelChunkLoad = { "Pre-read queued map cells in parallel", "For servers: reads raw chunk files of queued map areas from disk in parallel in the background so the server's map loader spends less time waiting on storage." },
	mpSpeedCheckerSmooth = { "Smooth vehicle speed anti-cheat over 3 seconds", "For servers: averages a driving player's speed over 3 seconds so a momentary client stutter and catch-up burst does not cause a false speed-cheat rollback. Sustained speeding still triggers the limit, and walking stays unchanged." },
	-- other mods
	modHookSafety = { "Catch errors of other Java mods", "When another Java mod's change to the game throws an error, it is logged once and skipped instead of reaching the game. In our test the game started about 24 seconds later with it." },
}

local MODE_NAME = { ["0"] = "Off", off = "Off", on = "On", auto = "Auto", report = "Report only", clock = "Clock", low = "Low", balanced = "Balanced", fps = "Frame rate",
	tiered = "Normal", c1play = "Light", c2idle = "Idle", butter = "Butter", lugli = "Lugli" }

-- the game runs option text through String.format: a bare % in a name or tip throws and the page is lost (found in the 2026-11-29 S4 run)
local function esc(s) return (s:gsub("%%", "%%%%")) end

-- The option's field (a tick box's value, a dropdown's selected) always reads from Java; what the game assigns to it (ModOptions.ini before
-- it draws the page, the box after Accept) is dropped. The game gives a mod's dropdown no tooltip, so it is set where the page stores the box.
local function fromFile(option, field, read, tip)
	option[field] = nil
	setmetatable(option, {
		__index = function(_, k) if k == field then return read() end end,
		__newindex = function(t, k, v)
			if k == field then return end
			rawset(t, k, v)
			if k == "element" and tip and v and v.setToolTipMap then v:setToolTipMap({ defaultTooltip = tip }) end
		end,
	})
end

local opts = PZAPI.ModOptions:create("PZButter", "Butter Smooth Frames")
-- first on the page, large and red (user, 2026-11-28); the text panel reads these tags
opts:addDescription(" <SIZE:large> <RGB:1,0.15,0.15> WARNING: READ BEFORE USING wovenJar OR aotUnsigned <LINE> "
	.. "1. Before you remove ZombieBuddy with wovenJar on, turn wovenJar off and start the game once. "
	.. "Otherwise the game will not start. If that happens, let Steam verify the game files; deleting woven.jar is not always enough. <LINE> "
	.. "2. With either of them the game starts from a copy without its signature and reports its jar as unverified. "
	.. "To run the game's own jar again, for example to join a server that wants it, turn both off and restart the game. <LINE> <RGB:1,1,1> <SIZE:medium> ")
local info = getModInfoByID and getModInfoByID("PZButter")   -- mod.info's modversion, stamped by the build
local version = info and info:getModVersion()
if version and version ~= "" then opts:addDescription(esc(" <SIZE:medium> <RGB:1,1,1> Version " .. version)) end
opts:addDescription(" <SIZE:medium> <RGB:1,1,1> The main speed-ups are already on. They are not on this page. <LINE> "
	.. "These are extras. Most are off because they change something, help only on some PCs, or gave no gain in our tests: ticking them all does not make the game faster. "
	.. "Point at a box to see what it does and what the setting is called in Zomboid/PZButter.properties, where the main speed-ups can be switched off. <LINE> ")

-- the Workshop page names these three, so their names stay in the label; every other name is in the tooltip only (user, 2026-12-26)
local NAMED = { wovenJar = true, aotUnsigned = true, modCompat = true }

-- The page's rows come from Java (Keys.pageRows), in page order: "title<TAB>group<TAB>text" or "flag|mode<TAB>key<TAB>group".
for line in string.gmatch(PZButter.settingRows and PZButter.settingRows() or "", "[^\n]+") do
	local kind, key, rest = line:match("^(%w+)\t([^\t]+)\t(.*)$")
	local text = TEXT[key]
	local label = esc(text and text[1] .. (NAMED[key] and " (" .. key .. ")" or "") or tostring(key))   -- a key without a text shows its own name
	local about = text and text[2] .. " " or ""
	if kind == "title" then
		opts:addTitle(esc(rest))
	elseif kind == "flag" then
		local read = function() return PZButter.setting(key) end
		local option = opts:addTickBox(key, label, read(), esc(about .. "Default: " .. (PZButter.settingDefault(key) and "on" or "off") .. ". Restart to apply. Setting: " .. key))
		option.onChangeApply = function(self, v)
			local applied = PZButter.setFromUi(key, v and "true" or "false")   -- a boolean back from Java
			if applied ~= v and self.element ~= nil then
				self.element:setSelected(1, applied)   -- rejected: the tickbox goes back to the stored value
			end
		end
		fromFile(option, "value", read)
	elseif kind == "mode" and PZButter.settingChoices and PZButter.settingChoices(key) then
		local choices = {}
		for word in string.gmatch(PZButter.settingChoices(key), "[^,]+") do choices[#choices + 1] = word end
		local function name(choice)
			if key == "physicsStepHz" and choice == "0" then return "Auto" end
			if key == "driveStrength" then return choice == "1" and "Smoothest" or choice == "2" and "Balanced" or choice == "3" and "Fast catch-up" or choice end
			return MODE_NAME[choice] or choice
		end
		local function indexOf(value)
			for i, choice in ipairs(choices) do if choice == value then return i end end
			return 1
		end
		local read = function() return indexOf(PZButter.settingValue(key)) end
		local tip = esc(about .. "Default: " .. name(PZButter.settingDefaultText(key)) .. ". Restart to apply. Setting: " .. key)
		local option = opts:addComboBox(key, label, tip)
		for i, choice in ipairs(choices) do option:addItem(name(choice), i == read()) end
		option.onChangeApply = function(self, index)
			local stored = PZButter.setValueFromUi(key, choices[index])
			if stored ~= choices[index] and self.element ~= nil then self.element.selected = indexOf(stored) end   -- rejected: back to the stored choice
		end
		fromFile(option, "selected", read, tip)
	end
end
