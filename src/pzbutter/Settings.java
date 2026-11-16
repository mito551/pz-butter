package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import java.util.Properties;

/** Zomboid/PZButter.properties. Read once at mod load; any failure leaves every feature off. */
public final class Settings {
    static final String VERSION = "0.2";

    private static final String DEFAULTS =
        "# PZ Butter. Read at game start.\n"
      + "#\n"
      + "# enabled: master switch. When false every feature below stays off and the game runs stock.\n"
      + "enabled=true\n"
      + "# defaultsRev: written by PZ Butter; do not edit.\n"
      + "defaultsRev=1\n"
      + "#\n"
      + "# frameLog: one line per frame in Zomboid/pzbutter/frames.out:\n"
      + "#   <epoch ms> <frame no> <ms since the last frame started> <ms in the frame step> <its main-thread CPU ms>\n"
      + "# and per presented frame in present.out, per second in threads.out.\n"
      + "frameLog=false\n"
      + "#\n"
      + "# Frame delivery. Modes take off, on or auto. limiterSleep, the three input keys, reflexSleep and\n"
      + "# vsyncAdaptive are on by default: they passed in-game checks. Everything else stays off until you switch it on.\n"
      + "# limiterSleep: the frame limiter sleeps until 0.2 ms before the frame instead of spinning.\n"
      + "limiterSleep=true\n"
      + "# lowerCpuMode: sleeps after each main, lighting and render pass while the window is behind or the game is\n"
      + "# paused: 1 = paused or window behind, 2 = only when paused and window behind, 3 = always (frame cap by\n"
      + "# sleeping 1000/fps - spent - 2 ms), 4 = never. 0 = stock, no sleeping.\n"
      + "lowerCpuMode=0\n"
      + "# renderIdleWait: the render thread waits for the next frame instead of spinning.\n"
      + "renderIdleWait=false\n"
      + "# presentPacing: each frame's swap is held to a steady time after the game moment it shows (auto: with VRR).\n"
      + "# Low-lag: the hold is the 95th percentile of how late frames are ready, so only unusually early frames wait.\n"
      + "presentPacing=off\n"
      + "# The longest hold in % of a frame, and a margin added to the percentile.\n"
      + "presentPacingMaxPct=100\n"
      + "presentPacingMarginPct=0\n"
      + "# vrr: variable refresh (auto: detected from the display driver).\n"
      + "vrr=off\n"
      + "# vrrCap: with VRR, uncapped or above the panel's max caps at refresh - refresh^2/3600.\n"
      + "vrrCap=false\n"
      + "# borderlessFullscreen: the borderless window becomes a fullscreen window at the desktop mode (auto: with VRR).\n"
      + "borderlessFullscreen=off\n"
      + "# vsyncAdaptive: swap interval -1, a late frame tears instead of waiting a refresh.\n"
      + "vsyncAdaptive=true\n"
      + "# gpuMaxFrames: at most this many frames queued for the GPU (0: off). Acts only when the GPU falls behind.\n"
      + "gpuMaxFrames=2\n"
      + "# reflexSleep: each frame measures its queue wait and the next starts that much later.\n"
      + "reflexSleep=false\n"
      + "# reflexBoost: NVIDIA's prefer-maximum-performance while in a world.\n"
      + "reflexBoost=false\n"
      + "# reflexCapFps: with vsync, the cap (0: auto, refresh - refresh^2/3600).\n"
      + "reflexCapFps=0\n"
      + "# vblankLock: with vsync, frames start a measured time before vblank (X11 + NVIDIA).\n"
      + "vblankLock=false\n"
      + "#\n"
      + "# luaBudget: the merged LuaBudget mod. Its rules stay in Zomboid/LuaBudget.properties; no rules, no effect.\n"
      + "luaBudget=true\n"
      + "# luaSkipEmpty: Lua functions with an empty body (function() end) are not called.\n"
      + "luaSkipEmpty=true\n"
      + "# luaTiming: once a minute, the ten slowest Lua event handlers to the console (and lua.out with frameLog).\n"
      + "luaTiming=false\n"
      + "# uiTiming: once a minute, the UI's time per frame and the 15 slowest windows go to the console and ui.out (diagnostic).\n"
      + "uiTiming=false\n"
      + "# uiCensus: diagnostic; with uiTiming on, also counts what each UI window reads per frame and how often it read the same values twice in a row (Plan 3c).\n"
      + "uiCensus=false\n"
      + "# uiRetained: a window that read nothing new since its last frame is drawn from its recorded draw list.\n"
      + "uiRetained=false\n"
      + "# uiRetainedChildren: panels inside a redrawn window are reused when nothing they read changed (works with uiRetained or uiRetainCheck).\n"
      + "uiRetainedChildren=false\n"
      + "# uiVerify: uiRetained checks everything a window read before reusing it; uiRetained needs it.\n"
      + "uiVerify=true\n"
      + "# uiRetainedMods: windows from mods are reused too (false: only the game's own windows). With modProfile=custom.\n"
      + "uiRetainedMods=true\n"
      + "# uiRetainExclude: windows that are always drawn live (Java class name or Lua Type), comma separated.\n"
      + "uiRetainExclude=ObjectTooltip,ISToolTip,ISToolTipInv\n"
      + "# uiRetainCheck: diagnostic; never reuses a window, but compares each draw list it would have reused with the live one and logs differences.\n"
      + "uiRetainCheck=false\n"
      + "# luaRawgetFast: Lua table reads do one hash lookup instead of two (measured slower than stock; off).\n"
      + "luaRawgetFast=false\n"
      + "# luaInternConstants: string constants of loaded Lua are interned, so table lookups match by identity first.\n"
      + "luaInternConstants=true\n"
      + "# luaWorkerGate: Lua reached from PZ Butter's frame workers waits its turn and runs as the game thread. Needed by the zombie and entity updates on workers (a later version); until then it changes nothing.\n"
      + "luaWorkerGate=false\n"
      + "# luaFileWriteThrottle: changes when mod files reach the disk. A heartbeat, pulse, ping or temp-log file opened again within 2 s, or any file rewritten within 0.5 s, is kept in memory and written once the time is up. The last content always reaches the disk, and a mod that reads the file back gets it first.\n"
      + "luaFileWriteThrottle=false\n"
      + "# quietLog: changes the log. Vanilla lines the game already worked around (font fallback, name sanitising, defaulted helper bone, skipped vehicle script part, a duplicate item id) are not printed; other lines print like before.\n"
      + "quietLog=false\n"
      + "# errorBoxOff: the red on-screen ERROR counter box is not drawn; errors still go to the log.\n"
      + "errorBoxOff=false\n"
      + "# logDedupe: changes the log. A line printed again within 3 s is dropped and counted; one summary line per repeated line every 3 s.\n"
      + "logDedupe=false\n"
      + "#\n"
      + "# Runtime.\n"
      + "# luaGcNoop: a mod's collectgarbage no longer forces a full collection. Off by default.\n"
      + "luaGcNoop=false\n"
      + "# lightingSyncPark: the lighting thread parks to its next update instead of yield-spinning. Off by default.\n"
      + "lightingSyncPark=false\n"
      + "# corePlacement: latency threads on performance cores on hybrid CPUs. Values: off | on. Off by default.\n"
      + "corePlacement=off\n"
      + "# gpuPstate: AMD on Linux: a steady GPU clock level from each frame's GPU time. Off by default.\n"
      + "gpuPstate=false\n"
      + "# workerQosMac: macOS QoS class for the frame workers. Off by default.\n"
      + "workerQosMac=off\n"
      + "#\n"
      + "# Mod compatibility.\n"
      + "# modProfile: custom uses modCompat and uiRetainedMods as written; performance = modCompat report and uiRetainedMods true; compatibility = modCompat auto and uiRetainedMods false.\n"
      + "modProfile=custom\n"
      + "# modCompat: other Java mods that patch a game method PZ Butter replaces, or replace one PZ Butter patches. off; report (list them at start); auto (also switch those PZ Butter features off).\n"
      + "modCompat=off\n"
      + "#\n"
      + "# UI.\n"
      + "# uiTickStagger: each window runs its 10-per-second Lua update in its own slot instead of all in one frame.\n"
      + "uiTickStagger=true\n"
      + "# uiLuaFast: the inventory item list skips its second drawing pass when nothing is dragged.\n"
      + "uiLuaFast=true\n"
      + "# modOptionsFast: during a Lua (re)load, PZAPI.ModOptions.load reads ModOptions.ini once instead of once per mod (about 2 s at boot); stock load() returns at the main menu.\n"
      + "modOptionsFast=false\n"
      + "# windSwayAutoTreeDetail: auto-tune WindSway tree detail from PZ Butter's GPU timer (PZButter_WindSway WS-2).\n"
      + "windSwayAutoTreeDetail=true\n"
      + "# ltpeVirtualInsertion: LTPE-3 core variant inserts oats into parsed distribution data instead of mutating the Lua tables. Off by default; mutually exclusive with the LTPE fix mods in practice.\n"
      + "ltpeVirtualInsertion=false\n"
      + "# textWidthCache: measured text widths are kept (context menus re-measure every option on every opening).\n"
      + "textWidthCache=true\n"
      + "#\n"
      + "# World map.\n"
      + "# mapStreetMemo: street lengths and names kept per view and language; one index map per label sort.\n"
      + "mapStreetMemo=true\n"
      + "# mapStreetCache: the street-label layout is reused while the map view is unchanged.\n"
      + "mapStreetCache=true\n"
      + "# mapVisitedFast: the explored-area texture is built a row at a time.\n"
      + "mapVisitedFast=true\n"
      + "#\n"
      + "# Sound.\n"
      + "# soundTickHz: ambience and zombie sound parameters refresh at this rate (0 = stock; 60 refreshes them at 60 Hz).\n"
      + "soundTickHz=0\n"
      + "# emitterIdleSkip: a silent zombie skips its sound parameters and emitter ticks.\n"
      + "emitterIdleSkip=false\n"
      + "# worldSoundCleanupFast: world sounds are cleaned up with fewer chunk scans per frame, and the same sounds are heard.\n"
      + "worldSoundCleanupFast=false\n"
      + "# hearingHoist: zombies pick the loudest sound they hear with less repeated work, and the same sound is picked.\n"
      + "hearingHoist=false\n"
      + "# worldSoundFast: fish scaring is worked out once per game minute for each sound position, so repeated sounds cost less.\n"
      + "worldSoundFast=false\n"
      + "# soundZoneCache: ambient zone sound levels are reused while you stay on one square, so the zone lookup costs less each frame.\n"
      + "soundZoneCache=false\n"
      + "# electricityLevelRange: the power check scans only the height range of loaded chunks, so the same result comes back with less work.\n"
      + "electricityLevelRange=false\n"
      + "# fliesToggleFix: moving between chunks next to an unchanged corpse pile no longer redraws that chunk, which removes a hitch.\n"
      + "fliesToggleFix=false\n"
      + "# fmodNullHandleFix: when FMOD is out of event slots, the emitter sound is dropped instead of crashing the game.\n"
      + "fmodNullHandleFix=false\n"
      + "# corpseFliesCap: flies around corpse piles are counted up to 12, which also lowers corpse sickness next to piles above 12.\n"
      + "corpseFliesCap=false\n"
      + "# audioLimiter: changes what you hear. Loud peaks are held under the ceiling below, using FMOD's own limiter on the master output.\n"
      + "audioLimiter=false\n"
      + "# audioLimiterCeilingDb: the highest level the limiter lets through, in dB (-12 to 0; -2 leaves some headroom).\n"
      + "audioLimiterCeilingDb=-2\n"
      + "# audioLimiterStereoFold: with a stereo output, the limiter works on the stereo mix. Only acts together with audioLimiter.\n"
      + "audioLimiterStereoFold=true\n"
      + "# occlusionSkipLightingOnly: the wall occlusion grid is rebuilt only when something other than light changed, so light updates cost less.\n"
      + "occlusionSkipLightingOnly=false\n"
      + "# lightInfoOncePerFrame: a clean square's light is read once per lighting update instead of on every query, so the light lookups cost less.\n"
      + "lightInfoOncePerFrame=false\n"
      + "# lightSwitchCheckFrames: a light switch reuses its power answer for this many frames (0 = stock; 15 = 0.25 s at 60 fps), so a power change shows that late.\n"
      + "lightSwitchCheckFrames=0\n"
      + "# lightingFps: the lighting thread's rate, 1 to 120 (0 = leave the game's value); it changes lighting smoothness, not main-frame time.\n"
      + "lightingFps=0\n"
      + "# gridStackInterval: the buildings-in-front scan runs every this many frames while you stay put (0 = stock; 8), so a hide may show a few frames late.\n"
      + "gridStackInterval=0\n"
      + "# roofHideDebounceFrames: a carport roof's hide or show must hold this many frames before it changes (0 = stock; 8), so it doesn't flicker.\n"
      + "roofHideDebounceFrames=0\n"
      + "# cutawayInvalidateChanged: only chunks where a wall's cutaway actually changed are redrawn, so fewer chunks are rebuilt.\n"
      + "cutawayInvalidateChanged=false\n"
      + "# cutawayVisitPrefilter: walls that cannot cut away are skipped before their squares are checked, so the cutaway pass costs less.\n"
      + "cutawayVisitPrefilter=false\n"
      + "# cutawayRadius: cutaway wall checks only reach chunks this close to you (0 = stock; 6); only far zoomed-out views change.\n"
      + "cutawayRadius=0\n"
      + "# cutawayFast: clean chunks reuse their stored cutaway occluder masks instead of testing every square again.\n"
      + "cutawayFast=false\n"
      + "# rainSplashesFast: rain splashes start by skipping idle squares with a local random generator; the same odds, with less work per frame.\n"
      + "rainSplashesFast=false\n"
      + "# weatherMaskIdleSkip: with no clouds, fog or precipitation active (and none fading out), the weather mask is not drawn.\n"
      + "weatherMaskIdleSkip=false\n"
      + "# puddleEarlyZ: puddles take their depth from the vertex, so hidden wet ground is rejected before the costly shader; the look is the same.\n"
      + "puddleEarlyZ=false\n"
      + "# fogEarlyZ: fog takes its depth from the vertex, so hidden fog is rejected before the costly shader; the look is the same.\n"
      + "fogEarlyZ=false\n"
      + "#\n"
      + "# Chunk textures (Plan 6). Every key is off or at the stock value until its in-game check.\n"
      + "# treesInChunkTexture: trees that are not fading or cut away are drawn into the chunk textures instead of every frame (the game's own tree bake, switched on).\n"
      + "treesInChunkTexture=false\n"
      + "# driveTreeCutaway: true is the game's rule (while driving every tree near the car turns see-through); false uses Build 42.20's rule while driving.\n"
      + "driveTreeCutaway=true\n"
      + "# treeBakeMaxChunksPerSec: with treesInChunkTexture, while more new chunk textures than this arrive a second their trees stay per frame (0 = off).\n"
      + "treeBakeMaxChunksPerSec=0\n"
      + "# edgeTestFast: the wall, window and door \"is the way blocked\" test is written out directly; the same answers with less work per zombie.\n"
      + "edgeTestFast=false\n"
      + "# translucentTilesInChunkTexture: fences, railings, signs and wall decorations are drawn into the chunk textures instead of every frame.\n"
      + "translucentTilesInChunkTexture=false\n"
      + "# glassTilesPerFrame: with translucentTilesInChunkTexture, glass tiles stay per frame so characters behind them stay visible.\n"
      + "glassTilesPerFrame=true\n"
      + "# translucentLightsPerFrame: with translucentTilesInChunkTexture, lit fixtures stay per frame (drawn in, they showed through floors).\n"
      + "translucentLightsPerFrame=true\n"
      + "# bloodFadeFix: blood pushed out of a chunk's 1,000 splats disappears at the next redraw instead of fading over hundreds of redraws.\n"
      + "bloodFadeFix=false\n"
      + "# bakeMipLevels: chunk textures keep only this many detail levels after a redraw (0 = all of them, the game's way; 3 keeps the full one and two smaller, enough for the widest zoom).\n"
      + "bakeMipLevels=0\n"
      + "# zoomEaseMs: a mouse-wheel zoom takes this long on a smooth curve at any frame rate (0 = the game's fixed step per frame).\n"
      + "zoomEaseMs=0\n"
      + "# zoomEase: the zoom curve as a cubic Bezier x1,y1,x2,y2 (CSS \"ease\"); only with zoomEaseMs.\n"
      + "zoomEase=0.25,0.1,0.25,1.0\n"
      + "# bakeScheduler: chunk texture redraws are spread over frames under the budgets below; a waiting texture keeps its last picture. New chunks and object changes never wait.\n"
      + "bakeScheduler=false\n"
      + "# bakeFrameBudget: with bakeScheduler, the most redraws that may wait their turn in one frame (overdue ones always go).\n"
      + "bakeFrameBudget=8\n"
      + "# bakeBudgetAdaptive: with bakeScheduler, the budget halves after a frame over 90 % of the frame cap's time and grows by one under 60 %.\n"
      + "bakeBudgetAdaptive=false\n"
      + "# occlusionGrantedOnly: with bakeScheduler, the hidden-behind-buildings check ignores textures that wait this frame.\n"
      + "occlusionGrantedOnly=false\n"
      + "# idleBakeBoost: while the player stands still and bakes wait, the frame's bake budget grows by a few pairs until the waits stop, the player acts, or 45 s pass (then a 30 s rest).\n"
      + "idleBakeBoost=false\n"
      + "# rebakeBudget: with bakeScheduler, cutaway, tree and redraw redraws a frame (0 = only bakeFrameBudget limits them).\n"
      + "rebakeBudget=4\n"
      + "# rebakeMaxFrames: with bakeScheduler, the longest a cutaway, tree or redraw redraw waits, in frames.\n"
      + "rebakeMaxFrames=3\n"
      + "# lightingRebakeBudget: with bakeScheduler, light-only redraws a frame (0 = only bakeFrameBudget limits them).\n"
      + "lightingRebakeBudget=8\n"
      + "# lightingRebakeMaxFrames: with bakeScheduler, the longest a light-only or blood redraw waits, in frames.\n"
      + "lightingRebakeMaxFrames=30\n"
      + "# lightingRebakeMs: with bakeScheduler, the shortest time between two light-only redraws of one texture (0 = no limit).\n"
      + "lightingRebakeMs=250\n"
      + "# lightingStrongDelta: with bakeScheduler, a texture where a square's light moved this much (0-255) since it was drawn goes first, like a torch beam (0 = every light change).\n"
      + "lightingStrongDelta=6\n"
      + "# lightingStrongBudget: with bakeScheduler, strong-light redraws a frame (0 = only bakeFrameBudget limits them).\n"
      + "lightingStrongBudget=8\n"
      + "# lightingStrongFrameMs: with bakeScheduler, a frame step longer than this halves the next frame's strong-light redraws.\n"
      + "lightingStrongFrameMs=9\n"
      + "# lightingGlobalDeltaPct: with bakeScheduler, a light change across most of the screen above this % (a flash, a fast dusk) is spread like a slow one (0 = off).\n"
      + "lightingGlobalDeltaPct=2\n"
      + "# bloodRebakeCoalesceMs: with bakeScheduler, a texture whose only change is new blood waits this long so several splats share one redraw (0 = at once).\n"
      + "bloodRebakeCoalesceMs=250\n"
      + "#\n"
      + "# Zombies (Plan 8). Every key is off or at the game's value until its in-game check.\n"
      + "# zeroFacingFix: a character asked to face a zero-length direction keeps its facing instead of the game stopping with \"Forward Direction cannot be zero length vector\".\n"
      + "zeroFacingFix=false\n"
      + "# numberZombiesBlended: how many of the most relevant zombies get blended animations (0 = the game's 20; 1 to 64). Fewer looks stiffer and costs less.\n"
      + "numberZombiesBlended=0\n"
      + "# zombieLodFixed3d: changes the simulation. At most this many zombies are drawn as 3D models, the rest as flat sprites that update less often, as the game does past 510 (0 = the game's 510; 50 to 510).\n"
      + "zombieLodFixed3d=0\n"
      + "# zombieModelAddBudgetUs: changes the simulation for a few frames. Microseconds a frame for zombies getting their 3D model; past it they stay sprites a frame longer (0 = no limit, as the game).\n"
      + "zombieModelAddBudgetUs=0\n"
      + "# zombieSimLodTiles: changes the simulation. Zombies and animals farther than this many tiles from every player update less often, one step more than the game's 30/60/80 (0 = off).\n"
      + "zombieSimLodTiles=0\n"
      + "# zombieSimLodSteps: with zombieSimLodTiles, how many extra steps, each at twice the previous distance (1 to 3).\n"
      + "zombieSimLodSteps=1\n"
      + "# playerLosFast: the player's sight pass checks \"seen this one before\" with a set instead of searching a list; the same answers.\n"
      + "playerLosFast=true\n"
      + "# zombieCullSortFast: the sort that picks which zombies get 3D models works each zombie's score out once; the same order.\n"
      + "zombieCullSortFast=true\n"
      + "# statsNoBox: character stat reads skip a throwaway object per read; the same values.\n"
      + "statsNoBox=false\n"
      + "# zombieFovAwareness: a zombie's sight test rejects targets outside a 90 degree cone around its facing. Changes which zombies notice the player, so it is off by default.\n"
      + "zombieFovAwareness=false\n"
      + "# zombieVocalSet: the vocal manager tracks its emitters in a working set and updates only those, not the whole list.\n"
      + "zombieVocalSet=true\n"
      + "# indexedHotLoops: the named hot loops (a state machine's update tier, meta-chunk zone lookups, stencil square tests) iterate arrays and lists with an index instead of a stream or iterator. The same answers, no throwaway objects.\n"
      + "indexedHotLoops=false\n"
      + "# modReadAhead: while the join scans the mods, spare daemon threads read (and discard) the four media subtrees the animation checksum and script load will read, so the OS file cache is warm when the game reads them for real. Stops at 1.5 GB read.\n"
      + "modReadAhead=false\n"
      + "# modFloorPackCompress: with the texture-compression option on, mod floor packs (.floor) keep their compression bit (they upload BC3, not raw RGBA; texCompress does the encoding). Boot time rises while the pages compress.\n"
      + "modFloorPackCompress=false\n"
      + "# windowPump: Windows only. While the game thread holds a frame for 300 ms during the join, a background thread pumps the window's message queue so the window does not turn 'Not Responding'; it ignores close requests during the hold and stops after 6 minutes. Windows untested. Linux and macOS do nothing.\n"
      + "windowPump=false\n"
      + "# entityTiming: diagnostic; once a minute, the time per frame of the zombie update phases goes to the console (and entity.out with frameLog).\n"
      + "entityTiming=false\n"
      + "# frameThreads: width of PZ Butter's frame worker pool for the zombie update on workers. Needs luaWorkerGate and one restart after it changes (0 or 1 = no pool, no class changes). Max 32.\n"
      + "frameThreads=0\n"
      + "# devCensus: diagnostic for the zombie-update work; counts, in play, which game calls a calm zombie's update reaches (Zomboid/pzbutter/census.out once a minute). Needs the preload (one restart). Off by default.\n"
      + "devCensus=false\n"
      + "# zombieAnimDistantSkip: zombies farther than zombieAnimDistantTiles from every player refill their bone matrices one frame in zombieAnimDistantEvery (staggered), so the time in between is not spent.\n"
      + "zombieAnimDistantSkip=true\n"
      + "zombieAnimDistantTiles=50\n"
      + "zombieAnimDistantEvery=4\n"
      + "zombieBoneSkipOffscreen=true\n"
      + "zombieBoneSkipOffscreenEvery=8\n"
      + "#\n"
      + "# Dev (analysis). Off by default.\n"
      + "# devMark: a key writes window marks to Zomboid/pzbutter/marks.out (next to frames.out).\n"
      + "devMark=false\n"
      + "# devMarkKey: the key name (resolved with org.lwjglx.input.Keyboard.getKeyIndex).\n"
      + "devMarkKey=F9\n"
      + "# spikeContext: diagnostic for the frame log. Each frame over spikeThresholdMs is classified by what the player was doing\n"
      + "# and appended to Zomboid/pzbutter/spikes.out; once a minute the counts go to the console.\n"
      + "spikeContext=false\n"
      + "# spikeThresholdMs: with spikeContext, a frame longer than this many ms is a spike (default 50).\n"
      + "spikeThresholdMs=50\n"
      + "# spikeContextWindowMs: with spikeContext, a chunk load or a context menu this many ms before a spike names it (default 750).\n"
      + "spikeContextWindowMs=750\n"
      + "# hitchSampler: diagnostic for the frame log. A watchdog outside the frame samples the game and render threads while a\n"
      + "# frame runs far past its recent median, and writes one line per hitch to Zomboid/pzbutter/hitches.out.\n"
      + "hitchSampler=false\n"
      + "# netStats: diagnostic. Per-packet-type counts and bytes once a second in Zomboid/pzbutter/net.out (client) or net-server.out (server).\n"
      + "netStats=false\n"
      + "# stallProbe: diagnostic. A sleeper outside the game threads writes Zomboid/pzbutter/stalls.out when a 2 ms sleep returns\n"
      + "# 50 ms or more late, with safepoint, GC and page-fault deltas.\n"
      + "stallProbe=false\n"
      + "#\n"
      + "# Dev scene driver. Off by default.\n"
      + "# devAutoContinue: on the main menu, press Continue once per process.\n"
      + "devAutoContinue=false\n"
      + "# devScene: off | stand | walk | drive. stand keeps the clock only.\n"
      + "devScene=off\n"
      + "# devSceneSettleSec: seconds after world ready before scene.start (needs devScene).\n"
      + "devSceneSettleSec=20\n"
      + "# devSceneSec: seconds from scene.start to scene.end (needs devScene).\n"
      + "devSceneSec=60\n"
      + "# devSceneQuit: quit to desktop 3 s after scene.end (needs devScene).\n"
      + "devSceneQuit=false\n"
      + "# devNewSave: with devAutoContinue, create a new Sandbox world with this name on the active mod list instead of\n"
      + "#   pressing Continue (default sandbox settings, unemployed, no traits). Used by tools/newsave.sh.\n"
      + "devNewSave=\n"
      + "# devNewSaveAt: where the new world's player starts, x,y,z in squares.\n"
      + "devNewSaveAt=13652,3136,0\n"
      + "# devJoin: with devAutoContinue, join a server (host:port:user:password) from the main menu instead of pressing Continue,\n"
      + "#   and create a character if the account has none. Used by tools/mp.sh.\n"
      + "devJoin=\n"
      + "# devPopulation: zombies spawned once at settle start (needs devScene).\n"
      + "devPopulation=0\n"
      + "# devRoute: square offsets for devScene=walk, \"dx,dy;dx,dy;...\" (default empty = stand) (needs devScene).\n"
      + "devRoute=\n"
      + "# devDriveCar: vehicle script name for devScene=drive.\n"
      + "devDriveCar=Base.CarNormal\n"
      + "# devDriveKmh: target speed for devScene=drive.\n"
      + "devDriveKmh=60\n"
      + "# devWeather: weather applied once at settle start (off = nothing; storm = the game's own debug storm trigger) (needs devScene).\n"
      + "devWeather=off\n"
      + "# devHour: hour of day set once at settle start (-1 = leave it; 0-23; anything else is ignored) (needs devScene).\n"
      + "devHour=-1\n"
      + "#\n"
      + "# Sprite buffers and GPU (Plan 9). Every key is off or at the game's value until its in-game check.\n"
      + "# persistentVbo: the sprite and puddle ring buffers keep persistently mapped storage (OpenGL 4.4) instead of new storage and a map per 64 KB batch.\n"
      + "persistentVbo=false\n"
      + "# persistentVboSlots: with persistentVbo, storages per buffer, used in turn (1 to 8; fewer when the rings would pass 64 MB).\n"
      + "persistentVboSlots=4\n"
      + "# persistentVboFrameSync: acts only with persistentVbo. One fence per frame decides when a storage can be written again (false: one fence per batch).\n"
      + "persistentVboFrameSync=true\n"
      + "# vboBatchKb: batch size in KB of the drawer for lines, shapes, the map, fog and rain (0 = the game's 4; 8 to 1792).\n"
      + "vboBatchKb=0\n"
      + "# vboSizeClasses: that drawer's uploads go into storage of a few fixed sizes, orphan or subdata, instead of new storage of the exact size each time (off = the game's way).\n"
      + "vboSizeClasses=off\n"
      + "# vboSizeClassMinKb: with vboSizeClasses, the smallest storage size in KB (4 to 4096, rounded down to a power of two).\n"
      + "vboSizeClassMinKb=64\n"
      + "# smartTextureRelease: a character's or item's old combined texture goes back to the pool when it is rebuilt, instead of staying in video memory until the model is removed.\n"
      + "smartTextureRelease=false\n"
      + "# bakeNoSync: texture and framebuffer names come from a pool; framebuffer checks, uniform locations and the current shader are answered without asking the driver.\n"
      + "bakeNoSync=false\n"
      + "# bakeNoSyncCheck: diagnostic for bakeNoSync; every 256th answer is checked against the driver and mismatches go to the console.\n"
      + "bakeNoSyncCheck=false\n"
      + "# spriteDrawReuse: the render state keeps the sprite draw objects it releases, so the next sprites reuse them instead of allocating. The reused objects carry their fields from the last use; watch the in-game checks before enabling.\n"
      + "spriteDrawReuse=false\n"
      + "# fboChunkMisc: contains checks on the square's object lists scan without a callback per element.\n"
      + "fboChunkMisc=false\n"
      + "# viewpointPartsSum: diagnostic for the Viewpoint mod; once a minute, its 12 main-thread render parts (average and worst ms per frame per part) go to the console, with the lights part split into its seven calls (lamps, floor plans, torches, headlights, flames, blood, daylight).\n"
      + "viewpointPartsSum=false\n"
      + "# lightVisionOnce: the lighting pass asks every square's line-of-sight answer once per chunk update instead of asking the same squares and directions again through each diagonal check.\n"
      + "lightVisionOnce=false\n"
      + "# bakeBudgetGpu: with bakeBudgetAdaptive, the bake budget also counts the GPU's time for the frame (GPU timestamps read three frames later, never waited for).\n"
      + "bakeBudgetGpu=false\n"
      + "# gpuStats: diagnostic; once a minute, what the Plan 9 keys did goes to the console (and gpu.out with frameLog).\n"
      + "gpuStats=false\n"
      + "#\n"
      + "# Input.\n"
      + "# inputLatch: a fresh input poll when the frame starts.\n"
      + "inputLatch=false\n"
      + "# keyboardFresh: the keyboard is read from the poll this frame swapped in.\n"
      + "keyboardFresh=true\n"
      + "# frameStartGate: wait for the render thread before reading input.\n"
      + "frameStartGate=true\n"
      + "# cursorLatch: the cursor is moved to the newest pointer position just before the frame is drawn.\n"
      + "cursorLatch=false\n"
      + "# aimHoldMs: right-button hold before aiming starts.\n"
      + "aimHoldMs=150\n"
      + "#\n"
      + "# World load (Plan 11).\n"
      + "# skipIdChecks: the building and room ID consistency walks on every continued save run only in debug (they only report mismatches to the debug log).\n"
      + "skipIdChecks=false\n"
      + "# noLoadFade: no 350 ms fade to black between the finished load and the first game frame (not on the first new game of a session).\n"
      + "noLoadFade=false\n"
      + "# shaderCache: a model whose shader is already built takes it without a render-thread round trip.\n"
      + "shaderCache=false\n"
      + "# nullModelGuard: a model slot whose model is not loaded yet (a freshly spawned NPC) is skipped for one pass instead of stopping the render loop and killing the character's 3D view for the session.\n"
      + "nullModelGuard=true\n"
      + "# doorToggleNpeGuard: a zombie toggling a door no longer throws in the music-intensity call that ends ToggleDoorActual; the toggle and its sync already happened.\n"
      + "doorToggleNpeGuard=true\n"
      + "# loaderCpuFixes: vehicle zones are de-duplicated in one pass (debug string built only when vehicle debug is on).\n"
      + "loaderCpuFixes=true\n"
      + "# scriptParserFast: script comments are stripped in one pass, with the same result.\n"
      + "scriptParserFast=true\n"
      + "# textureBufferMb: during the world load, decoded texture data that may wait for upload before decoders pause, in MB (0 = stock 50; -1 = 256 where fileThreads auto widens the pool, else stock).\n"
      + "textureBufferMb=-1\n"
      + "# fileThreads: during the world load, width of the file thread pool (0 = stock 2-4; -1 = cores minus 4, at most 8, never below stock).\n"
      + "fileThreads=-1\n"
      + "# fileInflight: during the world load, file tasks in flight at once (0 = stock 16; -1 = 64 where fileThreads auto widens the pool, else stock; needs the preload start).\n"
      + "fileInflight=-1\n"
      + "# modWatchAsync: mod media folders are watched from a background thread; the game thread no longer walks them at boot.\n"
      + "modWatchAsync=true\n"
      + "# texCompress: textures are BC3-encoded on the file pool instead of compressed on the render thread. Acts only with the game's texture compression on, where the driver compresses to S3TC itself. Needs one restart after a change.\n"
      + "texCompress=true\n"
      + "# ecsLookupFast: the component class lookup is remembered per class. Microbenchmark: only ~10 % faster; leave off. Needs a restart.\n"
      + "ecsLookupFast=false\n"
      + "# profilerThreadMemo: the game thread's profiler instance is remembered instead of looked up per call. Needs a restart.\n"
      + "profilerThreadMemo=false\n"
      + "# sleepCheckMemo: \"all players asleep\" is worked out once per frame. Needs a restart.\n"
      + "sleepCheckMemo=false\n"
      + "#\n"
      + "# Vehicles (Plan 10).\n"
      + "# gloveBoxFix: a vehicle whose GloveBox part has no item container no longer throws when adding a key.\n"
      + "gloveBoxFix=false\n"
      + "#\n"
      + "# vehicleAnimIdleSkip: parked car parts skip unchanged animation updates.\n"
      + "vehicleAnimIdleSkip=true\n"+ "#\n"
+ "# Chunk hand-off pacing (Plan 10a).\n"
+ "# chunkHandoffDivisor: joins per frame capped by 1 + queued/divisor (0 = off).\n"
+ "chunkHandoffDivisor=0\n"
+ "# chunkHandoffFrameBudgetUs: budget in microseconds for joins this frame (0 = off).\n"
+ "chunkHandoffFrameBudgetUs=0\n"
+ "#\n"
+ "# handoffRecalcFast: a joining chunk's squares recompute their properties once per join.\n"
+ "handoffRecalcFast=true\n"
+ "#\n"
+ "# driveLookSmooth: the camera look-ahead (driving, aiming, panning) moves by elapsed time above the frame cap the game assumes; models, trees, shadows and overlays follow it in fractional pixels, the ground keeps whole pixels.\n"
+ "driveLookSmooth=false\n"
+ "# cameraScreenPixels: zoomed in, the look-ahead that models, trees, shadows and overlays follow moves in whole screen pixels; the ground keeps whole offscreen pixels.\n"
+ "cameraScreenPixels=false\n"
+ "#\n"
+ "# Streamer wake (Plan 10b).\n"
+ "# wake: the chunk streamer wakes when a chunk job is queued instead of sleeping through it.\n"
+ "wake=true\n"
+ "# streamTiming: records chunk streamer add-to-pickup latency (diagnostic).\n"
+ "streamTiming=false\n"
+ "#\n"
+ "# driveTrace: diagnostic; writes a per-frame CSV of car, player and camera values while driving.\n"
+ "driveTrace=false\n"
+ "#\n"
+ "# Frame clock (Plan 10b).\n"
+ "# frameClockSmooth: each frame's simulated time is a whole number of frame periods; the remainder carries. Changes simulation timing.\n"
+ "frameClockSmooth=false\n"
+ "#\n"
+ "# Hot save (Plan 10a). Stock queues hot saves at most once a second.\n"
+ "# hotsaveIntervalSec: hot-save interval in seconds (0 = stock 1 s; 30 = 30 s). A crash can lose at least that many seconds of the world, and several times that when many chunks changed (the game writes at most about 10 chunks per hot save). Saving and quitting always write everything.\n"
+ "hotsaveIntervalSec=0\n"
+ "#\n"
+ "# Lua handlers (Plan 17).\n"
+ "# handlerCensus: record Events.<Name>.Add/.Remove for per-tick and per-frame events, name each handler's mod owner and print one overview line at the end of load. On by default; the list and route helper are always available to other mods.\n"
+ "handlerCensus=true\n"
+ "#\n"
+ "# Server and hosting (Plan 15). Server keys are inert in single player and on a multiplayer client.\n"
+ "# serverTickLog: one line per server tick in Zomboid/pzbutter/ticks.out (same columns as frames.out); a minute line gives p50/p99/max.\n"
+ "serverTickLog=false\n"
+ "# serverLuaSample: diagnostic; a watchdog samples the server main thread when a tick runs long and writes Zomboid/pzbutter/hitches.out.\n"
+ "serverLuaSample=false\n"
+ "# containerSendGuard: skip sendAddItemToContainer calls that have no character, parent object or world item to send to (stock returns without sending).\n"
+ "containerSendGuard=true\n"
+ "# processItemsMerge: batch adds to a cell's process items in one pass; only batches of 128 or more, never on a multiplayer client.\n"
+ "processItemsMerge=false\n"
+ "# serverPrewarm: first server tick loads the animation sets and action groups the first player, vehicle, zombie and every animal would load.\n"
+ "serverPrewarm=false\n"
+ "# serverClassPrewarm: first server tick loads the game classes our patches target, so ZombieBuddy weaving happens before the first join.\n"
+ "serverClassPrewarm=false\n"
+ "# hostZombieBuddy: carry the client's ZombieBuddy agent into a game hosted from the menu, only when its agent arguments allow no prompt.\n"
+ "hostZombieBuddy=false\n"
+ "# hostJvmArgs: pass a small jvm.args file (<=4 KB, ASCII, <=16 lines) to the hosted server after the game's -Xms/-Xmx.\n"
+ "hostJvmArgs=false\n"
+ "# vehicleEarlyParse (MP client): off, verify (keep the packet the game dropped and compare it with the server's answer), or on (also parse it early).\n"
+ "vehicleEarlyParse=off\n"
+ "# chunkRefill (MP client): request a dropped chunk slot again while the player stays in one chunk; at most 6 per pass, one pass every 3 s.\n"
+ "chunkRefill=false\n"
+ "# zombieDropItemsGuard: a zombie's dropHeavyItems no longer sends PlayerDropHeldItems, whose setData throws on a zombie and logs the send.\n"
+ "zombieDropItemsGuard=true\n"
+ "# kahluaPoolDoublePut: a failed Lua-to-Java call no longer returns its arguments to the game's\n"
+ "# method-argument pool twice, which made two nested calls share one object and fail far from the real error.\n"
+ "kahluaPoolDoublePut=true\n"
+ "# chatIconsRace (multiplayer): collecting the allowed chat icons reads an ordered snapshot of the\n"
+ "# game's shared texture table under a lock it shares with the table's writers, instead of scanning the live table.\n"
+ "chatIconsRace=true\n"
+ "# characterTexturePaths: the smart-texture overlay entry points build their mask path strings\n"
+ "# once per body part, not once per call.\n"
+ "characterTexturePaths=false\n"
+ "# characterMaskLookup: CharacterMask.Part count and fromInt answer from a table seeded once,\n"
+ "# instead of cloning the constants on every call.\n"
+ "characterMaskLookup=false\n"
+ "# modelPathCache: AnimatedModel/PopTemplateManager processModelFileName answers each normalised\n"
+ "# model path from a cache keyed by the input string.\n"
+ "modelPathCache=false\n"
+ "# animTransformPool: Matrix4f objects used for model and skin transform sizing come from a pool\n"
+ "# with an explicit owner, so a released transform is not allocated again.\n"
+ "animTransformPool=false\n"
+ "# bodyLocationOnce (Lua): getAllItemsForBodyLocation resolves the body-location string once per call\n"
+ "# instead of once per clothing item it checks.\n"
+ "bodyLocationOnce=false\n"
+ "# findItemOnce: ScriptManager.FindItem returns after the lookup it makes before its module loop;\n"
+ "# the loop only repeats that same lookup (its bug), so a missing item no longer costs one lookup per module.\n"
+ "findItemOnce=true\n"
+ "# findItemKept: keeps the item each FindItem name resolves to (an item, or nothing) until the\n"
+ "# game edits its script tables again (generation counter plus item/module counts).\n"
+ "findItemKept=false\n"
+ "# findItemMiss: a name that has no item is answered from a small memory cleared whenever the\n"
+ "# game reloads its scripts.\n"
+ "findItemMiss=false\n"
+ "# luaBreakpointSkip: the Lua debug-breakpoint checks answer at once while no breakpoint is set\n"
+ "# anywhere; the debugger keeps working once one is.\n"
+ "luaBreakpointSkip=false\n"
+ "# kahluaTableAlloc: Lua table constructors build tables whose backing store is pre-sized,\n"
+ "# so the usual first growth step is gone; iteration order is unchanged.\n"
+ "kahluaTableAlloc=false\n"
+ "# luaRequireIndex: the Lua require list answers contains from a name hash rebuilt when a\n"
+ "# change of the list shows up in its size.\n"
+ "luaRequireIndex=false\n"
+ "# luaCallInvoker: Java methods Lua has called 64 times run through a MethodHandle instead of\n"
+ "# reflection; the arguments, return values and the logged-throw behaviour stay the same.\n"
+ "luaCallInvoker=false\n"
+ "# translatorPlainText: translations with no percent sign and no arguments are returned as is;\n"
+ "# the formatter (and its allocation) only runs for texts that use it.\n"
+ "translatorPlainText=false\n"
+ "# uiElementUpdateSkip: an invisible UI element with no children runs no update tick of its own\n"
+ "# or of Lua (its children still update).\n"
+ "uiElementUpdateSkip=false\n"
+ "# glBufferBindCache: dead code, this setting is ignored. The bind cache made the stock renderer fault the GPU with\n"
+ "# persistentVbo on (2026-11-16) and measured about 12 % slower; see the TODO in GpuPatches.initBindCache.\n"
+ "glBufferBindCache=false\n"
+ "# skinnedUniformSkip: the skinned-model shader setters skip an upload whose value has not\n"
+ "# changed since the last one on that shader.\n"
+ "skinnedUniformSkip=false\n"
+ "# uniformCache: a 1f or 1i uniform that already holds the same value on the program skips its\n"
+ "# upload; binding a program clears the memory.\n"
+ "uniformCache=false\n"
+ "# texParamCache: texture filters and wrap modes are re-sent only when they change for that\n"
+ "# texture.\n"
+ "texParamCache=false\n"
+ "# chunkZExtentsFast: the chunk-map z-extents loop only visits the cells whose chunk lookup can\n"
+ "# answer, instead of all cells of the swap array, with the same result.\n"
+ "chunkZExtentsFast=true\n"
+ "# enumParseCache: StringUtils.tryParseEnum and the NetworkVariables fromString methods\n"
+ "# (ThumpType, WalkType, ZombieState) answer from a hash map of the enum names instead of a\n"
+ "# throw-caught valueOf or a linear scan; same answer for a name that exists and for one that does not.\n"
+ "enumParseCache=false\n"
+ "# animFolderMissing: the per-mod animation folder walk only runs when the folder exists; a missing\n"
+ "# AnimSets or actiongroups folder no longer logs a NoSuchFileException with a stack.\n"
+ "animFolderMissing=true\n"
+ "# animFolderScope: the walk for each animation state folder runs only on roots that listed that\n"
+ "# state in the same load; roots without it are skipped for that load only (the listing itself\n"
+ "# verifies each checked folder).\n"
+ "animFolderScope=false\n"
+ "# workshopAutoInstall (steam, multiplayer join): the server's workshop confirm screen presses its\n"
+ "# install button 1.2 s after every required item shows its details, no error showed and the items\n"
+ "# needing download stay under 3 GB; holding Esc keeps the screen open.\n"
+ "workshopAutoInstall=false\n"
+ "# rightDoubleTap: a quick right-click double tap opens the context menu instead of being\n"
+ "# swallowed; a held right press still aims.\n"
+ "rightDoubleTap=true\n"
+ "# invTooltipCache: the inventory tooltip's measure pass is answered from a 250 ms cache; the\n"
+ "# draw pass stays live. Off until the tooltip re-layout is needed.\n"
+ "invTooltipCache=false\n"
+ "# luaListWalk: media/lua folder lists are built with one walk instead of one OS canonical-path\n"
+ "# query per folder entry; junction-tainted trees keep the game's code. Same list and order.\n"
+ "luaListWalk=false\n"
+ "# modScanWalk: inside loadMod the file list and the relative paths come from one directory walk per\n"
+ "# root; a root with a link, junction, %, non-ASCII, trailing-dot/space or dot-segment name keeps the\n"
+ "# game's code. Same list, order and strings.\n"
+ "modScanWalk=false\n"
+ "# serverCellSpread (server): spread a cell's second-stage load over ticks inside a per-tick budget (at least one chunk per tick); keeps a 120 ms floor near a player.\n"
+ "serverCellSpread=false\n"
+ "# serverNioPool (server): oversized network packets (>2048 bytes) come back around in a small pool of direct buffers instead of one allocation per packet; the game's own pool covers the common sizes already.\n"
+ "serverNioPool=false\n"
+ "#\n"
+ "# Remote vehicles (Plan 15 Task 8, covers SmoothRide). vehicleSendMs: driver physics send period, 16-150, 150 = stock. vehicleRemoteSmooth: buffer and draw other players' cars smoothly.\n"
+ "vehicleSendMs=150\n"
+ "vehicleRemoteSmooth=false\n";

    public static volatile boolean enabled;
    public static volatile boolean frameLog;
    private static volatile Properties props = new Properties();
    private static volatile File file;   // the loaded file's path: the page's writes go back there (setFromUi)

    /** Keys modCompat=auto switched off (ModCompat.init, after load): they answer the stock value whatever the file says. Cleared by load. */
    private static final java.util.Set<String> forcedOff = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static boolean forced(String key) { return forcedOff.contains(key); }

    /** ModCompat's write: these keys answer stock until the next load. */
    static void force(java.util.Collection<String> keys) { forcedOff.addAll(keys); }

    /** Test seams. */
    static void unforce(String key) { forcedOff.remove(key); }
    static java.util.Set<String> forcedSnapshot() { return new java.util.HashSet<>(forcedOff); }

    private enum Gate { OFF, STOCK, LIVE }

    /** OFF when the side does not allow the key, STOCK when it is forced off, else LIVE. */
    private static Gate gate(String key) {
        if (!Side.allowed(key)) return Gate.OFF;
        return forcedOff.contains(key) ? Gate.STOCK : Gate.LIVE;
    }

    /** What modProfile sets, whatever the file says for these keys (SPEC 3.10). */
    static final java.util.Map<String, String> PERFORMANCE = java.util.Map.of("modCompat", "report", "uiRetainedMods", "true");
    static final java.util.Map<String, String> COMPATIBILITY = java.util.Map.of("modCompat", "auto", "uiRetainedMods", "false");

    /** Switches whose stock value is true (they only add a PZ Butter deviation when false): forced off means true. */
    static final java.util.Set<String> STOCK_ON = java.util.Set.of("driveTreeCutaway", "glassTilesPerFrame", "translucentLightsPerFrame");

    private Settings() {}

    /** The boolean keys: their template default is exactly true or false. The options page offers only these. */
    static final java.util.Set<String> BOOLEAN_KEYS;
    static final java.util.Map<String, String> BOOLEAN_DEFAULTS;
    static {
        java.util.Set<String> keys = new java.util.HashSet<>();
        java.util.Map<String, String> dflt = new java.util.HashMap<>();
        for (String line : DEFAULTS.split("\n")) {
            int eq = line.indexOf('=');
            if (!line.startsWith("#") && eq > 0) {
                String v = line.substring(eq + 1);
                if (v.equals("true") || v.equals("false")) {
                    String k = line.substring(0, eq);
                    keys.add(k);
                    dflt.put(k, v);
                }
            }
        }
        BOOLEAN_KEYS = java.util.Collections.unmodifiableSet(keys);
        BOOLEAN_DEFAULTS = java.util.Collections.unmodifiableMap(dflt);
    }

    public static void load() { load(Dirs.settings()); }

    /**
     * Parses the file once per distinct content: loading the same bytes again (premain, then Main) keeps the parsed
     * values and the lookup memo. forcedOff is cleared either way.
     */
    public static void load(File f) {
        enabled = frameLog = false;
        file = f;
        forcedOff.clear();
        try {
            if (!f.exists()) { f.getParentFile().mkdirs(); try (FileWriter w = new FileWriter(f)) { w.write(DEFAULTS); } }
            byte[] bytes = Files.readAllBytes(f.toPath());
            if (f.equals(loadedFile) && Arrays.equals(bytes, loadedBytes)) {
                enabled = bool(props, "enabled", true);
                frameLog = bool(props, "frameLog", false);
                return;
            }
            loadedFile = null;
            clearMemo();
            props = new Properties();
            Properties p = new Properties();
            int bom = bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF ? 3 : 0;
            p.load(new java.io.ByteArrayInputStream(bytes, bom, bytes.length - bom));   // a UTF-8 mark (Notepad) is not a key
            props = p;
            flagMemo.clear(); numMemo.clear(); textMemo.clear(); modeMemo.clear();
            applyDefaultResets(p);
            upgrade(f, p);
            enabled = bool(p, "enabled", true);
            frameLog = bool(p, "frameLog", false);
            loadedBytes = bytes;
            loadedFile = f;
        } catch (Throwable t) {
            enabled = frameLog = false;
            file = null;   // a failed load leaves nothing the page could write back to
            loadedFile = null;
            clearMemo();
            props = new Properties();
            loadedFile = null;
            Log.say("settings failed, all features off: " + t);
        }
    }

    /**
     * Brings the file up to the current template: every known key with its comment and the user's value (or the
     * default), then any keys this version doesn't know, as they were. A one-time .bak keeps the original.
     * Nothing is written when the file is already current. A failure here leaves the file and the loaded values alone.
     */
    /** Keys whose default changed in revision N: a file older than N loses its stored value once. */
    static final java.util.Map<Integer, java.util.List<String>> DEFAULT_RESETS = java.util.Map.of(1, java.util.List.of("reflexSleep"));

    static void applyDefaultResets(Properties p) {
        int have = 0, top = 0;
        try { have = Integer.parseInt(p.getProperty("defaultsRev", "0").trim()); } catch (NumberFormatException e) { }
        for (var e : DEFAULT_RESETS.entrySet()) {
            top = Math.max(top, e.getKey());
            if (e.getKey() > have) for (String k : e.getValue()) p.remove(k);
        }
        p.setProperty("defaultsRev", Integer.toString(Math.max(top, have)));
    }

    static void upgrade(File f, Properties p) {
        try {
            String text = render(p);
            String old = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
            if (text.equals(old)) return;
            File bak = new File(f.getPath() + ".bak");
            if (!bak.exists()) Files.copy(f.toPath(), bak.toPath());
            java.nio.file.Path tmp = f.toPath().resolveSibling(f.getName() + ".tmp");   // a failed write never truncates the file
            Files.write(tmp, text.getBytes(StandardCharsets.ISO_8859_1));
            Files.move(tmp, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable t) {
            Log.say("settings file not upgraded: " + t);
        }
    }

    /** The template with p's values in place, then p's unknown keys. */
    static String render(Properties p) {
        StringBuilder b = new StringBuilder();
        java.util.Set<String> known = new java.util.HashSet<>();
        for (String line : DEFAULTS.split("\n")) {
            int eq = line.indexOf('=');
            if (line.startsWith("#") || eq < 0) { b.append(line).append('\n'); continue; }
            String key = line.substring(0, eq);
            known.add(key);
            String v = p.getProperty(key);
            b.append(v != null ? entry(key, v) : line).append('\n');
        }
        java.util.List<String> unknown = new java.util.ArrayList<>();
        for (String k : p.stringPropertyNames()) if (!known.contains(k)) unknown.add(k);
        if (!unknown.isEmpty()) {
            java.util.Collections.sort(unknown);
            b.append("#\n# Keys this version of PZ Butter doesn't use (kept as they were):\n");
            for (String k : unknown) b.append(entry(k, p.getProperty(k))).append('\n');
        }
        return b.toString();
    }

    /** key=value escaped the way Properties.store writes it. Plain keys and values need no escaping and skip the store call. */
    static String entry(String key, String value) {
        if (plain(key) && plain(value)) return key + "=" + value;
        return entrySlow(key, value);
    }

    private static boolean plain(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == ',' || c == '-')) return false;
        }
        return true;
    }

    /** The general case: backslashes, line breaks, \\uXXXX past Latin-1, and the other characters Properties.store escapes. */
    static String entrySlow(String key, String value) {
        try {
            Properties one = new Properties();
            one.setProperty(key, value);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            one.store(out, null);
            String s = out.toString(StandardCharsets.ISO_8859_1);   // a date comment line, then the entry
            return s.substring(s.indexOf('\n') + 1, s.length() - System.lineSeparator().length());
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** A feature switch: never on without the master switch; a missing key takes its default. */
    /** Features that passed their in-game check and default to on (still only with the master switch). */
    static final java.util.Set<String> ON_BY_DEFAULT = java.util.Set.of("limiterSleep", "keyboardFresh", "frameStartGate",
        "vsyncAdaptive", "luaBudget", "nullModelGuard", "doorToggleNpeGuard", "zombieDropItemsGuard",
        "kahluaPoolDoublePut",
        "chatIconsRace",
        "findItemOnce",
        "chunkZExtentsFast",
        "animFolderMissing",
        "rightDoubleTap",
        "luaInternConstants", "luaSkipEmpty", "uiVerify", "uiRetainedMods", "uiTickStagger", "textWidthCache", "uiLuaFast", "mapStreetMemo", "mapStreetCache", "mapVisitedFast",   // these two only act with vsync on
        "audioLimiterStereoFold",
        "persistentVboFrameSync",   // acts only with persistentVbo (Plan 9)
        "driveTreeCutaway", "glassTilesPerFrame", "translucentLightsPerFrame",   // stock-equivalent values (Plan 6), not passed features
        "wake", "handoffRecalcFast",
        "loaderCpuFixes", "scriptParserFast", "modWatchAsync", "texCompress",   // Plans 10b, 11b, 11d, 11e: on after their in-game checks
        "containerSendGuard",   // Plan 15: stock drops these calls anyway
        "handlerCensus", "windSwayAutoTreeDetail",
        // S6 frame log, 4 runs per arm (vs the same set without them): p99 -0.8 ms, p99.9 -2.6 ms, 1% low +4.9 fps, load +0.8 s
        "playerLosFast", "zombieCullSortFast", "zombieVocalSet", "zombieAnimDistantSkip", "zombieBoneSkipOffscreen", "vehicleAnimIdleSkip");   // Plan 17

    /**
     * Lookup memo: each key's parsed value, filled on first read after a load and cleared by every load that parses and
     * by setFromUi. The master switch, the side gate and forcedOff (ModCompat sets it after load) are checked on every call.
     */
    private static final java.util.Map<String, Object> flagMemo = new java.util.concurrent.ConcurrentHashMap<>();   // Boolean
    private static final java.util.Map<String, Object> numMemo = new java.util.concurrent.ConcurrentHashMap<>();    // Integer, or ABSENT
    private static final java.util.Map<String, Object> textMemo = new java.util.concurrent.ConcurrentHashMap<>();   // String, or ABSENT
    private static final java.util.Map<String, Object> modeMemo = new java.util.concurrent.ConcurrentHashMap<>();   // String
    private static final Object ABSENT = new Object();
    private static volatile File loadedFile;
    private static volatile byte[] loadedBytes;

    private static void clearMemo() { flagMemo.clear(); numMemo.clear(); textMemo.clear(); modeMemo.clear(); }

    /** Body-replacement patches: only verified against the game revision they were built for. */
    private static final java.util.Set<String> REVISION_GATED = java.util.Set.of(
        "loaderCpuFixes", "scriptParserFast", "modWatchAsync", "texCompress", "luaSkipEmpty", "uiLuaFast",
        "worldSoundCleanupFast", "hearingHoist", "worldSoundFast",
        "cutawayInvalidateChanged", "cutawayVisitPrefilter", "cutawayRadius", "cutawayFast",
        "edgeTestFast");

    /** Verified revisions: both censuses ship in the jar, one per game build. */
    static volatile java.util.Set<String> VERIFIED_REVISIONS =
        java.util.Set.of("4a0e9546ec", "3d39148846");   // 42.21, 42.22

    private static boolean revisionVerified() {
        try { return VERIFIED_REVISIONS.contains(Preload.gameRevision()); }
        catch (Throwable t) { return false; }
    }

    public static boolean flag(String key) {
        if (!enabled) return false;
        Gate g = gate(key);   // side tags live in Side.SERVER / Side.BOTH
        if (g == Gate.OFF) return false;
        if (REVISION_GATED.contains(key) && !revisionVerified()) return false;
        if (g == Gate.STOCK) return STOCK_ON.contains(key);
        Object c = flagMemo.get(key);
        if (c == null) flagMemo.put(key, c = bool(raw(key), ON_BY_DEFAULT.contains(key)));
        return (Boolean) c;
    }

    /**
     * The value for a key: the one modProfile sets (performance, compatibility) for the two keys it owns, else the file's;
     * null when missing.
     */
    static String raw(String key) {
        Properties p = props;
        String profile = p.getProperty("modProfile");
        if (profile != null) {
            java.util.Map<String, String> m = switch (profile.trim().toLowerCase(Locale.ROOT)) {
                case "performance" -> PERFORMANCE;
                case "compatibility" -> COMPATIBILITY;
                default -> null;
            };
            if (m != null && m.containsKey(key)) return m.get(key);
        }
        return p.getProperty(key);
    }

    /** A number key, clamped to [min, max]; the default when missing or unreadable. */
    public static int num(String key, int dflt, int min, int max) {
        Gate g = gate(key);
        if (g == Gate.OFF) return dflt;
        if (REVISION_GATED.contains(key) && !revisionVerified()) return dflt;
        int n = dflt;
        if (g == Gate.LIVE) {
            Object c = numMemo.get(key);
            if (c == null) numMemo.put(key, c = parseNum(raw(key)));
            if (c != ABSENT) n = (Integer) c;
        }
        return Math.max(min, Math.min(max, n));
    }

    private static Object parseNum(String v) {
        if (v == null) return ABSENT;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return ABSENT; }
    }

    /** A text key; the default when missing. */
    public static String text(String key, String dflt) {
        if (gate(key) != Gate.LIVE) return dflt;
        if (REVISION_GATED.contains(key) && !revisionVerified()) return dflt;
        Object c = textMemo.get(key);
        if (c == null) textMemo.put(key, c = parseText(raw(key)));
        return c == ABSENT ? dflt : (String) c;
    }

    private static Object parseText(String v) { return v == null ? ABSENT : v.trim(); }

    /** "off", "on" or "auto"; "off" when the master switch is off or the value is unreadable. */
    public static String mode(String key) {
        if (!enabled || gate(key) != Gate.LIVE) return "off";
        if (REVISION_GATED.contains(key) && !revisionVerified()) return "off";
        Object c = modeMemo.get(key);
        if (c == null) modeMemo.put(key, c = parseMode(raw(key)));
        return (String) c;
    }

    private static String parseMode(String v) {
        if (v == null) return "off";
        switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "on": case "true": case "yes": case "1": return "on";
            case "auto": return "auto";
            default: return "off";
        }
    }

    static boolean bool(Properties p, String key, boolean dflt) { return bool(p.getProperty(key), dflt); }

    static boolean bool(String v, boolean dflt) {
        if (v == null) return dflt;
        switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "true": case "yes": case "on": case "1": return true;
            case "false": case "no": case "off": case "0": return false;
            default: return dflt;
        }
    }

    /** A boolean key's effective value as "true"/"false" (profile overrides and stock-on forced-offs included); null when the key is not boolean. */
    static String uiBoolean(String key) {
        if (key == null || !BOOLEAN_KEYS.contains(key)) return null;
        if (forced(key)) return Boolean.toString(STOCK_ON.contains(key));
        String raw = raw(key);
        return Boolean.toString(bool(raw, Boolean.parseBoolean(BOOLEAN_DEFAULTS.get(key))));
    }

    /**
     * setFromUi (Plan 19 Task 6): the options page's write. Only a boolean key with exactly "true"/"false" is
     * accepted: it is stored and the file is rewritten atomically (upgrade's .tmp + move), and the stored value
     * is returned. Anything else writes nothing; the old value is returned and the page shows it (Focus 4).
     * The in-memory switches (enabled, frameLog) are not touched: the change applies at the next start.
     */
    public static String setFromUi(String key, String value) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        File f = file;
        if (f != null && BOOLEAN_KEYS.contains(key) && (v.equals("true") || v.equals("false"))) {
            props.setProperty(key, v);
            clearMemo();   // a live key read after this must see the new value
            upgrade(f, props);
            return v;
        }
        Log.say("page: " + key + "=" + value + " rejected, keeping the old value");
        String old = uiBoolean(key);
        return old == null ? "false" : old;
    }
}
