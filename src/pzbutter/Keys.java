package pzbutter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static pzbutter.Keys.Type.*;
import static pzbutter.Keys.Where.*;

/** Every settings key, declared once. The first-run template, the default sets and the side sets are computed from LAYOUT. */
final class Keys {
    enum Type { FLAG, NUM, TEXT, MODE }

    enum Where { CLIENT, SERVER, BOTH }

    /** The subsystem a key belongs to: what a group switch turns off, what a report line and a budget are named after. */
    enum Group { TOP, FRAME, SYSTEM, BOOT, LUA, UI, RENDER, ENTITIES, SOUND, WORLD, ENGINE, SERVER, MODS, DIAG, DEV }

    /** SPEEDUP: only cost changes. TRADEOFF: the player could notice something besides speed. DIAG: logs and files only. DEV: dev* keys. */
    enum Kind { TOP, SPEEDUP, TRADEOFF, DIAG, DEV, MODPATCH }

    /** What a key is to its unit (Plan 39). PART: follows the unit. OPTION: own line (until Task 5). PARAM: constant. FIX: always on. COMPONENT: configures a shared component. TOP: everything else. */
    enum Role { PART, OPTION, PARAM, FIX, COMPONENT, TOP }

    /** doc: the comment lines above the key in the template, joined by newline, without the leading "# "; null: declared, not written. */
    record Key(String name, Type type, String dflt, Where side, boolean stockOn, String doc,
               Group group, Kind kind, int min, int max, String stock, List<String> needs, Unit unit, Role role) {
        /** The value at which this key changes nothing compared with the unmodded game. */
        String stockValue() { return type == Type.FLAG ? String.valueOf(stockOn) : stock != null ? stock : dflt; }

        /** Body-replacement patches only enabled on verified game revisions. */
        boolean revisionGated() { return REVISION_GATED.contains(name); }

        /** Keys forced off regardless of the file until their upstream/visual defect is resolved. */
        boolean knownUnsafe() { return KNOWN_UNSAFE.contains(name); }

        /** Dev harness and frameLog keys remain readable even when enabled=false (for stock baseline runs). */
        boolean allowWhenDisabled() { return kind == Kind.DEV || name.equals("frameLog"); }
    }

    /** Body-replacement patches: only verified against the game revision they were built for (META token `gated`). */
    static final Set<String> REVISION_GATED;

    /** Keys that stay off whatever the file says (META token `unsafe`; the row's comment says why). */
    static final Set<String> KNOWN_UNSAFE;

    /** Keys whose default changed in revision N: a file older than N loses its stored value once (META token `reset=N[,M]`). */
    static final Map<Integer, List<String>> DEFAULT_RESETS;

    /** What modProfile sets, whatever the file says for these keys (SPEC 3.10). */
    static final Map<String, String> PERFORMANCE = Map.of("modCompat", "report", "uiRetainedMods", "true");
    static final Map<String, String> COMPATIBILITY = Map.of("modCompat", "auto", "uiRetainedMods", "false");

    /** Every registered key assigned to the given JVM side. */
    static Set<String> keysOn(Where side) {
        Set<String> r = new java.util.HashSet<>();
        for (Key k : BY_NAME.values()) if (k.side() == side) r.add(k.name());
        return java.util.Collections.unmodifiableSet(r);
    }

    private record Meta(Group group, Kind kind, int min, int max, String stock, List<String> needs, Unit unit, Role role,
                        boolean gated, boolean unsafe, List<Integer> resets, List<String> choices) {}

    /** Every written key in declaration order (the template and the page group them; this order is kept within a group). */
    static final List<Object> LAYOUT;
    static final Map<String, Key> BY_NAME;

    /**
     * One row per key: id group kind [min max] [stock=v] [needs=a,b]. min max: the accepted range of a NUM key (what its
     * Settings.num read clamps to). stock=: the value at which the key changes nothing, when it is not the default.
     * needs=: keys this one only acts with. Seeded from docs/superpowers/plans/2026-12-01-pz-butter-plan-38-keys.tsv.
     */
    private static final String META = """
enabled TOP TOP
frameFeatures TOP TOP
systemFeatures TOP TOP
bootFeatures TOP TOP
luaFeatures TOP TOP
uiFeatures TOP TOP
renderFeatures TOP TOP
entitiesFeatures TOP TOP
soundFeatures TOP TOP
worldFeatures TOP TOP
engineFeatures TOP TOP
serverFeatures TOP TOP
modsFeatures TOP TOP
overrides TOP TOP
defaultsRev TOP TOP
present FRAME TRADEOFF
lighting RENDER TRADEOFF
bakes RENDER TRADEOFF
cutaway RENDER TRADEOFF
weather RENDER TRADEOFF
gpu RENDER TRADEOFF
characters ENTITIES TRADEOFF
visibility RENDER TRADEOFF
entity ENTITIES TRADEOFF
lookups ENGINE TRADEOFF
streaming WORLD TRADEOFF
sound SOUND TRADEOFF
luaEngine LUA TRADEOFF
logs SYSTEM TRADEOFF
ui UI TRADEOFF
launch BOOT TRADEOFF
loadCache BOOT TRADEOFF
loadParallel BOOT TRADEOFF
parsers BOOT TRADEOFF
bootScreens BOOT TRADEOFF
power SYSTEM TRADEOFF
memory SYSTEM TRADEOFF
server SERVER TRADEOFF
frameLog DIAG DIAG
limiterSleep FRAME SPEEDUP unit=present role=part
lowerCpuMode FRAME TRADEOFF 0 4 stock=0 unit=present role=option
renderIdleWait FRAME SPEEDUP unit=present role=part
presentPacing FRAME TRADEOFF stock=off unit=present role=option choices=off|on|auto|clock
vrr FRAME TRADEOFF needs=present role=component
vrrCap FRAME TRADEOFF needs=vrr unit=present role=option
borderlessFullscreen FRAME TRADEOFF needs=present role=component
vsyncAdaptive FRAME TRADEOFF unit=present role=option reset=5
gpuWaitAfterSwap FRAME SPEEDUP needs=gpuMaxFrames unit=present role=part
gpuMaxFrames FRAME SPEEDUP 0 8 stock=0 unit=present role=param
reflexSleep FRAME TRADEOFF unit=present role=option reset=1
reflexBoost FRAME TRADEOFF unit=present role=option
reflexCapFps FRAME TRADEOFF 0 1000 unit=present role=option
vblankLock FRAME TRADEOFF unit=present role=option
luaBudget LUA TRADEOFF
zombieStride ENTITIES TRADEOFF needs=luaBudget unit=luabudget role=option
luaBudgetFps LUA TRADEOFF 0 240 needs=luaBudget unit=luabudget role=option
chunkDispatch MODS TRADEOFF unit=streaming role=part
luaSkipEmpty LUA SPEEDUP unit=luaengine role=part gated
luaTiming DIAG DIAG
luaTimingTop DIAG DIAG 1 2000 needs=luaTiming
luaAdvise DIAG DIAG
luaBudgetAuto LUA TRADEOFF needs=luaBudget unit=luabudget role=part
luaBoundary DIAG DIAG
uiTiming DIAG DIAG
uiCensus DIAG DIAG
uiRetained UI TRADEOFF unit=ui role=option
uiWriteCounter UI SPEEDUP unit=ui role=option
uiRetainHandles UI SPEEDUP needs=uiRetained unit=ui role=part
uiQuietEpoch UI SPEEDUP needs=uiWriteCounter,uiRetained unit=ui role=option
uiOpaqueBackoff UI SPEEDUP needs=uiRetained unit=ui role=part
uiRetainedChildren UI SPEEDUP unit=ui role=option
uiRetainedChildCheapUs UI SPEEDUP 0 1000 needs=uiRetainedChildren unit=ui role=param
uiRetainedChildLearned UI SPEEDUP needs=uiRetainedChildren unit=ui role=part
uiVerify UI SPEEDUP unit=ui role=part
uiRetainedMods UI SPEEDUP unit=ui role=part
uiRetainExclude UI SPEEDUP unit=ui role=param
uiRetainCheck DIAG DIAG
luaInternConstants LUA SPEEDUP unit=luaengine role=part
luaWorkerGate LUA SPEEDUP unit=luaengine role=part
luaFileWriteThrottle LUA TRADEOFF unit=logs role=part
quietLog ENGINE TRADEOFF unit=logs role=part
errorBoxOff LUA TRADEOFF unit=logs role=option
luaErrorThrottle LUA TRADEOFF unit=logs role=part
luaJit LUA TRADEOFF unit=luaengine role=option
luaBake LUA TRADEOFF needs=luaJit unit=luaengine role=option
luaBakeMaxMb LUA TRADEOFF 1 512 stock=16 needs=luaBake unit=luaengine role=option
luaJitCachedThreshold LUA TRADEOFF 1 1000 stock=1000 needs=luaJit unit=luaengine role=option
mapObjectsFast BOOT SPEEDUP unit=parsers role=part
hotsaveWarmup WORLD SPEEDUP unit=streaming role=part
animalLosFast ENTITIES SPEEDUP unit=visibility role=part
scriptParserParallel BOOT SPEEDUP needs=scriptParserFast unit=loadparallel role=part
demandPrio BOOT SPEEDUP unit=loadparallel role=part
vehicleWarm BOOT SPEEDUP needs=demandPrio unit=loadparallel role=part
queryCache UI SPEEDUP unit=gpu role=part
nativeShaderLeakFix SYSTEM SPEEDUP unit=memory role=fix
regionJobLeakFix WORLD SPEEDUP unit=streaming role=fix
worldExitCleanupFix SYSTEM SPEEDUP unit=memory role=fix
serverDisconnectLeakFix SERVER SPEEDUP unit=server role=fix
fboPoolTrimFix RENDER SPEEDUP unit=bakes role=option
renderPoolLeakFix RENDER SPEEDUP unit=gpu role=fix
processItemsFast ENTITIES SPEEDUP unit=entity role=option
cutawayNoRegex WORLD SPEEDUP unit=parsers role=option
natureFindFast WORLD SPEEDUP unit=parsers role=option
scriptHeaderFast BOOT SPEEDUP unit=parsers role=option
xmlShareFast BOOT SPEEDUP unit=parsers role=option
translatorFast BOOT SPEEDUP unit=parsers role=option
worldMapFast BOOT SPEEDUP unit=parsers role=option
worldGenRegexCache WORLD SPEEDUP unit=parsers role=option
mpZombieParseFast SERVER SPEEDUP unit=server role=option
serverTickFast SERVER SPEEDUP unit=server role=option
emptyActionTick SERVER SPEEDUP unit=server role=option
chunkChecksumFast SERVER SPEEDUP unit=server role=option
bloodRelevanceCull SERVER TRADEOFF unit=server role=option
statIdleGate SERVER TRADEOFF unit=server role=option
vehicleParkedSyncSec SERVER TRADEOFF 0 60 stock=0 unit=server role=option
mpStreamWakeFast WORLD SPEEDUP unit=streaming role=option
mpZeroDebugPing SERVER TRADEOFF unit=server role=option
playerSaveBuf SERVER SPEEDUP unit=server role=option
mapVisitedPartial UI SPEEDUP unit=ui role=option
worldGenGlobCache BOOT SPEEDUP unit=parsers role=option
worldGenAttachFast BOOT SPEEDUP unit=parsers role=option
blendAttribCache ENTITIES SPEEDUP unit=gpu role=option
enumValuesCache SERVER SPEEDUP unit=server role=option
whitelistIndex SERVER SPEEDUP unit=server role=option
glRestoreBatch ENTITIES SPEEDUP unit=gpu role=option
downloadDeflateFast SERVER TRADEOFF unit=server role=option
deadBodyFast ENTITIES SPEEDUP unit=entity role=option
metaEntitySaveSec SERVER TRADEOFF 0 60 stock=0 unit=server role=option
fontReuse BOOT SPEEDUP unit=loadcache role=option
missingFileFast BOOT SPEEDUP unit=loadcache role=option
debugDumpSkip BOOT TRADEOFF unit=loadcache role=option
sqliteWal WORLD TRADEOFF unit=streaming role=option
pathSlashNoRegex BOOT SPEEDUP unit=parsers role=option
regionWorkerFast WORLD SPEEDUP unit=streaming role=option
luaStringPool LUA SPEEDUP unit=luaengine role=part
wovenJar BOOT TRADEOFF unit=launch role=option
wovenJarMods BOOT TRADEOFF needs=wovenJar unit=launch role=part
modHookSafety MODS TRADEOFF
aotTraining BOOT TRADEOFF needs=aotCache unit=launch role=part
devWovenCheck DEV DEV
logDedupe LUA TRADEOFF unit=logs role=part
luaGcNoop SYSTEM SPEEDUP unit=luaengine role=part
lightingSyncPark SYSTEM SPEEDUP unit=power role=part
corePlacement SYSTEM SPEEDUP unit=power role=part
coreIsolate SYSTEM SPEEDUP unit=power role=part
coreIsolateCores SYSTEM SPEEDUP 1 8 needs=coreIsolate unit=power role=param
coreIsolateClamp SYSTEM SPEEDUP needs=coreIsolate unit=power role=part
coreIsolateL3 SYSTEM SPEEDUP needs=coreIsolate unit=power role=part
gpuPstate SYSTEM SPEEDUP unit=power role=part
gpuPstateCtx SYSTEM TRADEOFF unit=power role=part
workerQosMac SYSTEM SPEEDUP unit=power role=param
modProfile MODS TRADEOFF
modCompat MODS TRADEOFF stock=off choices=off|report|auto
lugliCoord MODS MODPATCH role=top
devLugliSide DEV DEV
chadCoord MODS MODPATCH role=top
devChadSide DEV DEV
luajitCoord MODS MODPATCH role=top
luajitMode MODS TRADEOFF stock=off
devLuajitSide DEV DEV
bootScreen BOOT TRADEOFF stock=off choices=butter|lugli
uiTickStagger UI SPEEDUP unit=ui role=part
luaFastGlobals LUA SPEEDUP unit=luaengine role=part
uiLuaFast UI SPEEDUP unit=ui role=part gated
modOptionsFast BOOT SPEEDUP unit=ui role=part
windSwayAutoTreeDetail MODS SPEEDUP unit=cutaway role=part
ltpeVirtualInsertion MODS SPEEDUP
textWidthCache UI SPEEDUP unit=ui role=part
mapStreetMemo UI SPEEDUP unit=ui role=part
mapStreetCache UI SPEEDUP unit=ui role=part
mapVisitedFast UI SPEEDUP unit=ui role=part
soundTickHz SOUND TRADEOFF 0 240 stock=0 unit=sound role=option
emitterIdleSkip SOUND SPEEDUP unit=sound role=part
emitterLazyPosition SOUND SPEEDUP needs=emitterIdleSkip unit=sound role=part
worldSoundCleanupFast SOUND SPEEDUP unit=sound role=part gated
hearingHoist SOUND SPEEDUP unit=sound role=part gated
worldSoundFast SOUND SPEEDUP unit=sound role=part gated
soundZoneCache SOUND SPEEDUP unit=sound role=part
electricityLevelRange SOUND SPEEDUP unit=fixes role=fix
fliesToggleFix SOUND SPEEDUP unit=fixes role=fix
clientLuaUnlisted SERVER SPEEDUP unit=fixes role=fix
fmodNullHandleFix SOUND SPEEDUP unit=sound role=part
corpseFliesCap SOUND TRADEOFF unit=sound role=option
audioLimiter SOUND TRADEOFF unit=sound role=option
audioLimiterCeilingDb SOUND TRADEOFF -12 0 needs=audioLimiter unit=sound role=param
audioLimiterStereoFold SOUND SPEEDUP unit=sound role=part
occlusionSkipLightingOnly RENDER SPEEDUP unit=lighting role=part
lightInfoOncePerFrame RENDER SPEEDUP unit=lighting role=part
lightCheckFast RENDER SPEEDUP unit=lighting role=option
visPolyOrphan RENDER SPEEDUP unit=gpu role=option
lightSwitchCheckMs RENDER TRADEOFF 0 2000 stock=0 unit=lighting role=option
gridStackInterval RENDER TRADEOFF 0 600 stock=0 unit=cutaway role=option
roofHideDebounceFrames RENDER TRADEOFF 0 600 stock=0 unit=cutaway role=option
roofHideSpatial RENDER SPEEDUP needs=roofHideDebounceFrames unit=cutaway role=part
cutawayInvalidateChanged RENDER SPEEDUP unit=cutaway role=part gated
cutawayVisitPrefilter RENDER SPEEDUP unit=cutaway role=part gated
cutawayRadius RENDER TRADEOFF 0 64 stock=0 unit=cutaway role=option gated
cutawayFast RENDER SPEEDUP unit=cutaway role=part gated reset=3
rainSplashesFast RENDER TRADEOFF unit=weather role=part
rainTiles RENDER SPEEDUP unit=weather role=part
weatherMaskIdleSkip RENDER SPEEDUP unit=weather role=part
weatherFxAuto RENDER TRADEOFF unit=weather role=option
puddleEarlyZ RENDER SPEEDUP unit=weather role=part
fogEarlyZ RENDER SPEEDUP unit=weather role=part
treesInChunkTexture RENDER TRADEOFF unit=cutaway role=option
driveTreeCutaway RENDER TRADEOFF unit=cutaway role=option
treeBakeMaxChunksPerSec RENDER SPEEDUP 0 1000 needs=treesInChunkTexture unit=cutaway role=param
edgeTestFast RENDER SPEEDUP unit=cutaway role=part gated
translucentTilesInChunkTexture RENDER TRADEOFF unit=bakes role=option
glassTilesPerFrame RENDER TRADEOFF needs=translucentTilesInChunkTexture unit=bakes role=option
translucentCharacterGate RENDER TRADEOFF needs=translucentTilesInChunkTexture unit=bakes role=option
translucentLightsPerFrame RENDER SPEEDUP needs=translucentTilesInChunkTexture unit=bakes role=part
bloodFadeFix RENDER TRADEOFF unit=fixes role=fix
bakeMipLevels RENDER TRADEOFF 0 12 stock=0 unit=bakes role=option
zoomEaseMs FRAME TRADEOFF 0 2000 stock=0 unit=present role=option
zoomEase FRAME SPEEDUP needs=zoomEaseMs unit=present role=param
bakeScheduler RENDER TRADEOFF unit=bakes role=option reset=6,8
bakeFrameBudget RENDER TRADEOFF 1 256 needs=bakeScheduler unit=bakes role=param
bakeBudgetAdaptive RENDER TRADEOFF needs=bakeScheduler unit=bakes role=part
bakeArrivalQuota RENDER TRADEOFF 0 256 needs=bakeScheduler unit=bakes role=param
bakeDeadlinePct RENDER TRADEOFF 0 100 needs=bakeScheduler unit=bakes role=param
bakeBudgetPriced RENDER TRADEOFF needs=bakeScheduler unit=bakes role=part
bakeBudgetFence RENDER TRADEOFF needs=bakeBudgetAdaptive unit=bakes role=part
occlusionGrantedOnly RENDER TRADEOFF needs=bakeScheduler unit=bakes role=part unsafe  # C-376: held pairs out of the occlusion recount left stale zero counts
idleBakeBoost RENDER TRADEOFF needs=bakeScheduler unit=bakes role=part
rebakeBudget RENDER SPEEDUP 0 256 needs=bakeScheduler unit=bakes role=param
rebakeMaxFrames RENDER TRADEOFF 1 600 needs=bakeScheduler unit=bakes role=param
lightingRebakeBudget RENDER SPEEDUP 0 256 needs=bakeScheduler unit=lighting role=param
lightingRebakeMaxFrames RENDER TRADEOFF 1 600 needs=bakeScheduler unit=lighting role=param
lightingRebakeMs RENDER SPEEDUP 0 10000 needs=bakeScheduler unit=lighting role=param
lightingStrongDelta RENDER SPEEDUP 0 255 needs=bakeScheduler unit=lighting role=param
lightingStrongBudget RENDER SPEEDUP 0 256 needs=bakeScheduler unit=lighting role=param
lightingStrongFrameMs RENDER SPEEDUP 0 1000 needs=bakeScheduler unit=lighting role=param
lightingGlobalDeltaPct RENDER SPEEDUP 0 100 needs=bakeScheduler unit=lighting role=param
bloodRebakeCoalesceMs RENDER TRADEOFF 0 10000 needs=bakeScheduler unit=bakes role=param
zeroFacingFix ENTITIES SPEEDUP unit=fixes role=fix
zombieSight ENTITIES TRADEOFF unit=fixes role=fix
numberZombiesBlended ENTITIES TRADEOFF 0 64 stock=0 unit=characters role=option
zombieLodFixed3d ENTITIES TRADEOFF 0 510 stock=0 unit=characters role=option
zombieModelAddBudgetUs ENTITIES TRADEOFF 0 100000 stock=0 unit=characters role=option
zombieSimLodTiles ENTITIES TRADEOFF 0 200 stock=0 unit=entity role=option
zombieSimLodSteps ENTITIES TRADEOFF 1 3 needs=zombieSimLodTiles unit=entity role=param
playerLosFast ENTITIES SPEEDUP unit=visibility role=part
zombieCullSortFast ENTITIES SPEEDUP unit=characters role=part
stateMachineNoIter ENTITIES SPEEDUP unit=lookups role=part
luaListenerGate LUA SPEEDUP unit=luaengine role=part
luaFrameKeep LUA SPEEDUP unit=luaengine role=part
luaLoadPrefilter BOOT TRADEOFF unit=luaengine role=option
devLuaLoadCheck DEV DEV needs=luaLoadPrefilter
statsNoBox ENTITIES SPEEDUP unit=lookups role=part
zombieFovAwareness ENTITIES TRADEOFF unit=visibility role=option
zombieVocalSet ENTITIES SPEEDUP unit=sound role=part
indexedHotLoops ENTITIES SPEEDUP unit=lookups role=part
modReadAhead BOOT SPEEDUP unit=loadparallel role=part
modFloorPackCompress BOOT SPEEDUP unit=loadparallel role=part
windowPump FRAME SPEEDUP unit=present role=option
entityTiming DIAG DIAG
frameThreads FRAME SPEEDUP 0 32 stock=0 role=component reset=6
animBonesParallel ENTITIES SPEEDUP unit=characters role=part
devCensus DEV DEV
zombieAnimDistantSkip ENTITIES TRADEOFF unit=characters role=option reset=2
zombieAnimDistantTiles ENTITIES SPEEDUP 1 10000 unit=characters role=param
zombieAnimDistantEvery ENTITIES SPEEDUP 1 1000 unit=characters role=param
zombieBoneSkipOffscreen ENTITIES TRADEOFF unit=characters role=part reset=2
zombieBoneSkipOffscreenEvery ENTITIES TRADEOFF 1 1000 needs=zombieBoneSkipOffscreen unit=characters role=param
devMark DEV DEV
devMarkKey DEV DEV
spikeContext DIAG DIAG
spikeThresholdMs DIAG DIAG 1 10000 needs=spikeContext
spikeContextWindowMs DIAG DIAG 0 60000 needs=spikeContext
spikeSpans DIAG DIAG
stallCapture DIAG DIAG
hitchSampler DIAG DIAG
bootSampler DIAG DIAG
zbScanCache BOOT SPEEDUP unit=loadcache role=part unsafe 	 # ZB defect, Plan 30 (a comment never parses: needs=x gated reset=99 choices=a|b role=fix)
zbsFetchParallel BOOT SPEEDUP
zbRetransformBatch BOOT SPEEDUP unit=loadcache role=option reset=6
zbsKeyCacheHours BOOT SPEEDUP 0 6 unit=loadcache role=param
netStats DIAG DIAG
stallProbe DIAG DIAG
devAutoContinue DEV DEV
devBakeRecordCheck DEV DEV
devTileStartCount DEV DEV
devScene DEV DEV
devSceneSettle DEV DEV
devSceneSettleSec DEV DEV 0 86400
devSceneSec DEV DEV 0 86400
devSceneShot DEV DEV
devSceneShotName DEV DEV
devSceneShotFrame DEV DEV 0 100000
devShaderCompileTime DEV DEV
devLootTiming DEV DEV
devRunCount DEV DEV
devSpriteNullGuard DEV DEV
devHordeInstanceDump DEV DEV
devInvokeQueueStats DEV DEV
devVisCount DEV DEV
devLuaZombieSplit DEV DEV
devLuaTickSplit DEV DEV
devImmersiveProbe DEV DEV
devVisCache DEV DEV
devZoom DEV DEV
devSceneQuit DEV DEV
devNewSave DEV DEV needs=devAutoContinue
devNewSaveAt DEV DEV
devJoin DEV DEV needs=devAutoContinue
devPopulation DEV DEV 0 1000000
devRoute DEV DEV
devDriveCar DEV DEV
devDriveKmh DEV DEV 0 10000
devWeather DEV DEV
devHour DEV DEV
vboBatchKb RENDER SPEEDUP 0 1792 unit=gpu role=param
vboSizeClasses RENDER SPEEDUP stock=off unit=gpu role=param
vboSizeClassMinKb RENDER SPEEDUP 4 4096 needs=vboSizeClasses unit=gpu role=param
smartTextureRelease RENDER SPEEDUP unit=gpu role=part
bakeNoSync RENDER SPEEDUP unit=bakes role=part
bakeNoSyncCheck DIAG DIAG
bakeNoSyncState RENDER SPEEDUP unit=bakes role=part
spriteDrawReuse RENDER SPEEDUP unit=bakes role=part
fboChunkMisc RENDER SPEEDUP unit=bakes role=part
lightVisionOnce RENDER SPEEDUP unit=lighting role=part
bakeBudgetGpu RENDER TRADEOFF needs=bakeBudgetAdaptive unit=bakes role=part
gpuStats DIAG DIAG
glCounters DIAG DIAG
patchTable DIAG DIAG
gcPauseStream DIAG DIAG
telemetryLevel DIAG DIAG
inputLatch FRAME TRADEOFF unit=present role=option reset=10
keyboardFresh FRAME SPEEDUP unit=present role=part
frameStartGate FRAME SPEEDUP unit=present role=option reset=6
cursorLatch FRAME SPEEDUP unit=present role=part
aimHoldMs FRAME SPEEDUP 0 5000 unit=present role=param
skipIdChecks BOOT SPEEDUP unit=parsers role=part
vboQuadFast RENDER SPEEDUP unit=gpu role=part
noLoadFade BOOT SPEEDUP unit=bootscreens role=part
shaderCache BOOT SPEEDUP unit=loadcache role=part
metaGridBounds BOOT SPEEDUP unit=loadcache role=option
basementsFast BOOT SPEEDUP unit=loadcache role=option
shaderBinaryCache BOOT TRADEOFF unit=loadcache role=option
lotReadFast BOOT SPEEDUP unit=parsers role=part
qualityGovernor RENDER TRADEOFF unit=present role=part
pressureLadder FRAME TRADEOFF needs=qualityGovernor unit=present role=part
qualityMayLower RENDER TRADEOFF unit=present role=option
modDamnlib MODS MODPATCH role=top
modKi5 MODS MODPATCH role=top
modTsarslib MODS MODPATCH role=top
modSizeMatter MODS MODPATCH role=top
modViewpoint MODS MODPATCH role=top
modShelfContents3D MODS MODPATCH role=top
modKJEveryWall3D MODS MODPATCH role=top
modXensEnhancedGUIViewpoint MODS MODPATCH role=top
modViewpointAtmospherics MODS MODPATCH role=top
modViewpointVehicleHandling MODS MODPATCH role=top
modViewpointPhysicsProps MODS MODPATCH role=top
modGradualStress MODS MODPATCH role=top
modRevival MODS MODPATCH role=top
modProjectReflectionsRefresh MODS MODPATCH role=top
modProjectReflectionsBack MODS MODPATCH role=top
modVFE MODS MODPATCH role=top
modProjectViewpointQOL MODS MODPATCH role=top
modProjectFullHD MODS MODPATCH role=top
modNeatUIGameOptions MODS MODPATCH role=top
modMoodleQuarters MODS MODPATCH role=top
modConvenienceStructureHealth MODS MODPATCH role=top
modSMBSteps MODS MODPATCH role=top
modRepairableWindows MODS MODPATCH role=top
modLegendaryUtilityLoot MODS MODPATCH role=top
modHorseMod MODS MODPATCH role=top
modFletcher MODS MODPATCH role=top
modFittedBarricades MODS MODPATCH role=top
modViewpointVisibleLoot MODS MODPATCH role=top
modLiveWater MODS MODPATCH role=top
modConvenienceLargeGates MODS MODPATCH role=top
modBetterGeneratorInfo MODS MODPATCH role=top
modConvenienceDoorLocks MODS MODPATCH role=top
modSMBQOL MODS MODPATCH role=top
modHNB MODS MODPATCH role=top
qualityTargetFps RENDER TRADEOFF 30 144 needs=qualityGovernor role=component
qualityScaleBlood RENDER SPEEDUP role=component
nullModelGuard RENDER TRADEOFF needs=renderFeatures unit=fixes role=fix
doorToggleNpeGuard WORLD SPEEDUP unit=fixes role=fix
loaderCpuFixes BOOT SPEEDUP unit=fixes role=fix gated
scriptParserFast BOOT SPEEDUP unit=parsers role=part gated
textureBufferMb BOOT SPEEDUP -1 2048 stock=0 unit=parsers role=param
fileThreads BOOT TRADEOFF -1 32 stock=0 role=component
fileInflight BOOT SPEEDUP -1 256 stock=0 role=component
modWatchAsync BOOT SPEEDUP unit=loadparallel role=part gated
texCompress BOOT TRADEOFF unit=parsers role=part gated
ecsLookupFast ENTITIES SPEEDUP unit=lookups role=part
profilerThreadMemo ENGINE SPEEDUP unit=lookups role=part
puddleDepthFast RENDER SPEEDUP unit=weather role=part
squareDefer WORLD TRADEOFF unit=streaming role=option reset=6
squareDeferOnFoot WORLD SPEEDUP unit=streaming role=part
squareDeferTiming DIAG DIAG
sleepCheckMemo ENGINE SPEEDUP unit=present role=part
gloveBoxFix WORLD SPEEDUP unit=fixes role=fix
vehicleAnimIdleSkip WORLD SPEEDUP unit=entity role=part
chunkHandoffDivisor WORLD TRADEOFF 0 100 stock=0 unit=streaming role=option reset=6
chunkHandoffFrameBudgetUs WORLD SPEEDUP 0 100000 stock=0 unit=streaming role=param reset=6
handoffRecalcFast WORLD SPEEDUP unit=streaming role=part
driveLookSmooth FRAME TRADEOFF unit=present role=option
cameraScreenPixels FRAME TRADEOFF unit=present role=option
wake WORLD SPEEDUP unit=streaming role=part
streamTiming DIAG DIAG
driveTrace DIAG DIAG
frameClockSmooth FRAME TRADEOFF unit=present role=part
hotsaveIntervalSec WORLD TRADEOFF 0 600 stock=0 unit=streaming role=option reset=6
hotsaveFlagIntervalSec WORLD SPEEDUP 0 600 unit=streaming role=param
hotsaveStaged WORLD SPEEDUP unit=streaming role=part
hotsaveSlack WORLD TRADEOFF needs=slackWork unit=streaming role=part
vehicleSmooth WORLD TRADEOFF unit=entity role=option
physicsStepHz WORLD SPEEDUP 0 1000 unit=entity role=param
shadowPrep RENDER SPEEDUP needs=animBonesParallel unit=lighting role=part
lazyPose ENTITIES SPEEDUP unit=characters role=part
poolStatsBatched ENGINE SPEEDUP unit=memory role=part
devLightingReadCheck DEV DEV
lightingReadParallel RENDER SPEEDUP unit=lighting role=part
handlerCensus DIAG DIAG
serverTickLog DIAG DIAG
serverLuaSample DIAG DIAG
containerSendGuard SERVER SPEEDUP needs=serverFeatures unit=fixes role=fix
processItemsMerge SERVER SPEEDUP unit=server role=part
serverPrewarm SERVER SPEEDUP unit=server role=part
serverClassPrewarm SERVER SPEEDUP unit=server role=part
hostZombieBuddy SERVER SPEEDUP unit=launch role=part
hostJvmArgs SERVER TRADEOFF unit=launch role=part
vehicleEarlyParse WORLD SPEEDUP unit=streaming role=param
chunkRefill WORLD SPEEDUP unit=streaming role=part
zombieDropItemsGuard ENTITIES TRADEOFF needs=entitiesFeatures unit=fixes role=fix
kahluaPoolDoublePut LUA TRADEOFF needs=luaFeatures unit=fixes role=fix
chatIconsRace UI SPEEDUP unit=fixes role=fix
characterTexturePaths BOOT SPEEDUP unit=loadcache role=part
characterMaskLookup ENTITIES SPEEDUP unit=characters role=part
modelPathCache BOOT SPEEDUP unit=loadcache role=part
animTransformPool BOOT SPEEDUP unit=characters role=part
bodyLocationOnce ENTITIES SPEEDUP unit=lookups role=part
findItemOnce ENTITIES SPEEDUP needs=entitiesFeatures unit=lookups role=part
findItemKept ENTITIES SPEEDUP unit=lookups role=part
findItemMiss ENTITIES SPEEDUP unit=lookups role=part
luaBreakpointSkip LUA SPEEDUP unit=luaengine role=part
fastDebugLua LUA TRADEOFF unit=luaengine role=option
modClassReadAhead BOOT TRADEOFF unit=loadparallel role=option
kahluaTableAlloc LUA SPEEDUP unit=luaengine role=part
luaRequireIndex LUA SPEEDUP unit=luaengine role=part reset=4
luaCallInvoker LUA SPEEDUP unit=luaengine role=part
luaJavaFast LUA SPEEDUP unit=luaengine role=part
luaJavaFastNumbers LUA SPEEDUP needs=luaJavaFast unit=luaengine role=part
translatorPlainText UI SPEEDUP unit=ui role=part
uiElementUpdateSkip UI SPEEDUP unit=ui role=part
skinnedUniformSkip RENDER SPEEDUP unit=characters role=part
uniformCache RENDER SPEEDUP unit=gpu role=part
texParamCache RENDER SPEEDUP unit=gpu role=part
chunkZExtentsFast RENDER SPEEDUP unit=bakes role=part
enumParseCache BOOT SPEEDUP unit=lookups role=part
animFolderMissing BOOT TRADEOFF unit=fixes role=option
animFolderScope BOOT TRADEOFF unit=fixes role=option
workshopAutoInstall BOOT TRADEOFF unit=bootscreens role=option
rightDoubleTap FRAME SPEEDUP unit=present role=part
invTooltipCache UI SPEEDUP unit=ui role=part
luaListWalk LUA SPEEDUP unit=luaengine role=part
modScanWalk BOOT SPEEDUP unit=loadparallel role=part
bootDirCache BOOT TRADEOFF unit=loadcache role=option reset=6,9
bootCanonCache BOOT TRADEOFF unit=loadcache role=option
bootNativeList BOOT TRADEOFF unit=loadcache role=option
zbPatchBatch BOOT SPEEDUP unit=loadcache role=option reset=7
serverCellSpread SERVER SPEEDUP unit=server role=part
serverNioPool SERVER SPEEDUP unit=server role=part
vehicleSendMs SERVER TRADEOFF 16 150 unit=server role=option
vehicleRemoteSmooth WORLD SPEEDUP unit=server role=part
vehicleRemoteMode WORLD TRADEOFF needs=vehicleRemoteSmooth unit=server role=option
slackWork FRAME TRADEOFF role=component
frameBudgetShared FRAME TRADEOFF needs=slackWork unit=present role=part
luaTickHz LUA TRADEOFF 0 240 stock=0 unit=luabudget role=option
luaTickMaxStaleMs LUA TRADEOFF 16 10000 needs=luaTickHz unit=luabudget role=param
luaTickModsCapped LUA TRADEOFF needs=luaTickHz unit=luabudget role=option
luaTickModsEveryFrame LUA TRADEOFF needs=luaTickHz unit=luabudget role=option
jvmJson BOOT TRADEOFF unit=launch role=option
gcMode BOOT TRADEOFF needs=jvmJson unit=launch role=option choices=stock|g1|auto
gcG1Tuned BOOT TRADEOFF needs=gcMode unit=launch role=part
gcPauseMs BOOT TRADEOFF 0 1000 needs=gcMode unit=launch role=param
jitSteady BOOT TRADEOFF needs=jvmJson unit=launch role=part
aotCache BOOT TRADEOFF needs=jvmJson unit=launch role=option
aotUnsigned BOOT TRADEOFF needs=aotCache unit=launch role=part
aotNoIndy BOOT TRADEOFF needs=aotCache unit=launch role=part
aotTwoStep BOOT TRADEOFF needs=aotCache unit=launch role=part
jitMode BOOT TRADEOFF stock=tiered unit=launch role=option choices=tiered|c1play|c2idle|auto
tileJit BOOT SPEEDUP unit=launch role=part
tileGeoPrefetch BOOT SPEEDUP needs=scriptParserFast unit=loadparallel role=part
actionGroupCache ENTITIES SPEEDUP unit=lookups role=part
isLocalFast ENGINE SPEEDUP unit=lookups role=part
emitterParamSkip SOUND SPEEDUP unit=sound role=part
renderLastFast RENDER SPEEDUP unit=gpu role=part
stateParamMemo ENTITIES SPEEDUP unit=lookups role=part
luaStringFast LUA SPEEDUP unit=luaengine role=part
ragdollGate ENTITIES SPEEDUP unit=entity role=part
boneIndexCache ENTITIES SPEEDUP unit=lookups role=part
propIdCache ENGINE SPEEDUP unit=lookups role=part
zombieSpotFast ENTITIES TRADEOFF unit=visibility role=part
zombieStatsFold ENTITIES SPEEDUP unit=lookups role=part
nearVehicleGrid WORLD SPEEDUP unit=streaming role=part
vehicleCull WORLD SPEEDUP unit=streaming role=part
lookupMemo ENGINE SPEEDUP unit=lookups role=part
ecsValuesCache ENTITIES SPEEDUP unit=lookups role=part
propertySurfaceNoAlloc ENGINE SPEEDUP unit=lookups role=part
chunkMapFast WORLD SPEEDUP unit=streaming role=part
actionConditionFast ENTITIES SPEEDUP unit=lookups role=part
separateEdgeCache ENTITIES SPEEDUP unit=lookups role=part
separateEdgeBits ENTITIES SPEEDUP needs=separateEdgeCache unit=lookups role=option
devEdgeBitsCheck DEV DEV
luaPatternFast LUA SPEEDUP unit=luaengine role=part
luaPatternNoPool LUA SPEEDUP needs=luaPatternFast unit=luaengine role=part
luaPatternSingle LUA SPEEDUP needs=luaPatternFast unit=luaengine role=part
luaEventDispatchFast LUA SPEEDUP unit=luaengine role=part
luaJavaConvertCache LUA SPEEDUP unit=luaengine role=part
luaTickStagger LUA SPEEDUP unit=luabudget role=part
luaTickCostAware LUA SPEEDUP needs=luaTickStagger unit=luabudget role=part
luaTickScan LUA SPEEDUP needs=luaTickHz unit=luabudget role=part
luaTickInputWake LUA SPEEDUP needs=luaTickScan unit=luabudget role=part
luaZombieLod LUA TRADEOFF needs=luaBudget unit=luabudget role=param
luaZombieCostShare LUA SPEEDUP needs=luaZombieLod unit=luabudget role=part
luaZombieExempt LUA SPEEDUP needs=luaZombieLod unit=luabudget role=param
luaZombieWriters LUA SPEEDUP needs=luaZombieLod unit=luabudget role=param
luaZombieReadSkip LUA SPEEDUP needs=luaZombieLod unit=luabudget role=part
worldgenPatternCache BOOT SPEEDUP unit=loadcache role=part
zoneEdgePrefilter BOOT SPEEDUP unit=loadcache role=part
kidsRoomMemo BOOT SPEEDUP unit=loadcache role=part
voronoiFast BOOT SPEEDUP unit=parsers role=part
chunkGridWidth WORLD TRADEOFF unit=streaming role=option
chunkGridFollowView WORLD SPEEDUP unit=streaming role=part
chunkHandoffSlackWork WORLD TRADEOFF needs=slackWork unit=streaming role=part
chunkHandoffSlackMaxWait WORLD TRADEOFF 1 600 needs=chunkHandoffSlackWork unit=streaming role=param
chunkHandoffForceAnyFrame WORLD SPEEDUP needs=chunkHandoffSlackWork unit=streaming role=part
depthMapFast BOOT SPEEDUP unit=parsers role=part
pngPaethFast BOOT SPEEDUP unit=parsers role=part
packIndex BOOT SPEEDUP unit=loadcache role=part
noIntroWait BOOT TRADEOFF unit=bootscreens role=option
noClickToStart BOOT TRADEOFF unit=bootscreens role=option
fastRejoin BOOT TRADEOFF unit=bootscreens role=option
bootFileThreads BOOT SPEEDUP -1 64 needs=bootPump role=component
bootPump BOOT SPEEDUP unit=loadparallel role=part
earlyModels BOOT SPEEDUP unit=loadparallel role=part
preloadAnimSets BOOT SPEEDUP unit=loadparallel role=part
parallelDepthMaps BOOT SPEEDUP unit=loadparallel role=part
earlyTilePacks BOOT SPEEDUP unit=loadparallel role=part
bodyAtlasPrewarm BOOT SPEEDUP unit=loadparallel role=part
fmodAsync SOUND SPEEDUP unit=sound role=part
shaderWarmup RENDER SPEEDUP unit=gpu role=part
noLoadingScreen BOOT TRADEOFF unit=bootscreens role=option
itemParamSwitch BOOT SPEEDUP unit=lookups role=part
mipmapArrays RENDER TRADEOFF unit=gpu role=option
luaPrecompile BOOT SPEEDUP unit=luaengine role=option
animClipCache BOOT SPEEDUP unit=loadcache role=part
parallel ENGINE SPEEDUP role=component
workers FRAME SPEEDUP 0 15 needs=parallel role=component
loadWorkers BOOT SPEEDUP 0 15 needs=parallel role=component
texCompressDiskCache BOOT SPEEDUP unit=loadcache role=part
texCompressDiskCacheMb BOOT SPEEDUP 64 65536 needs=texCompressDiskCache unit=loadcache role=param
texCompressSkipDecode BOOT SPEEDUP needs=texCompressDiskCache unit=parsers role=part
mipsOnLoader BOOT SPEEDUP unit=parsers role=part
texMipsGpu RENDER TRADEOFF needs=mipsOnLoader unit=gpu role=option
devTexMipsGpuCheck DEV DEV needs=texMipsGpu
meshBufferFree BOOT SPEEDUP unit=parsers role=part
xmlPathCase BOOT TRADEOFF unit=loadcache role=part
squareFlagsHelper WORLD SPEEDUP unit=streaming role=part
chunkSaveBulkWrite BOOT SPEEDUP unit=streaming role=part
lootDefer WORLD TRADEOFF unit=streaming role=option
lootDeferNear WORLD TRADEOFF 1 400 stock=40 needs=lootDefer unit=streaming role=option
tileDefPreload BOOT SPEEDUP unit=loadcache role=part
centerFirstLoad WORLD TRADEOFF unit=streaming role=option reset=6
luaLoadStream BOOT TRADEOFF unit=luaengine role=part
luaLoadBudgetUs BOOT SPEEDUP 0 100000 needs=luaLoadStream unit=luaengine role=param
luaLoadEdgeFirst BOOT TRADEOFF needs=luaLoadStream unit=luaengine role=part
devPhysicsStepLog DEV DEV
devChunkDump DEV DEV
lightingBudget RENDER TRADEOFF 0 1000 stock=0 unit=lighting role=option
lightingFlush RENDER TRADEOFF needs=lightingBudget unit=lighting role=option
lightInfoChunkGate RENDER SPEEDUP unit=lighting role=part
lightingNewChunkBudget RENDER TRADEOFF 0 1000 stock=0 unit=lighting role=option
renderChunkTopUp RENDER SPEEDUP 0 100000 unit=bakes role=param
zoomRetain FRAME SPEEDUP unit=present role=part
translucentOrderCache RENDER SPEEDUP unit=bakes role=part
handoffLinkDefer WORLD SPEEDUP unit=streaming role=part
devRecalcDeferCheck DEV DEV
handoffPairMemo WORLD SPEEDUP unit=streaming role=part
devPairMemoCheck DEV DEV
devWriterCensus DEV DEV
handoffBorderBits WORLD SPEEDUP unit=streaming role=option
devBorderBitsCheck DEV DEV
devTlOrderCheck DEV DEV
devLuaOpCensus DEV DEV
treeRebakeLazy RENDER TRADEOFF needs=treesInChunkTexture unit=cutaway role=option
treeCutawayReach RENDER TRADEOFF needs=treeRebakeLazy,treesInChunkTexture unit=cutaway role=option
treeBakeDirect RENDER SPEEDUP needs=treesInChunkTexture unit=cutaway role=part
stencilMaskProgram RENDER SPEEDUP unit=gpu role=part
weatherNoGlGet RENDER SPEEDUP unit=weather role=part
devGlStateCheck DEV DEV
puddleCache RENDER SPEEDUP unit=weather role=part
puddleCacheFrames RENDER SPEEDUP 1 600 needs=puddleCache unit=weather role=param
puddleVbo RENDER SPEEDUP needs=puddleCache unit=weather role=part
fogPass RENDER SPEEDUP unit=weather role=option
visPolyAsync RENDER SPEEDUP unit=visibility role=part
occlusionCountParallel RENDER SPEEDUP unit=visibility role=part
devOcclusionCountCheck DEV DEV
devRagdollGateCheck DEV DEV
devLookupMemoCheck DEV DEV
devEntityUpdateCheck DEV DEV
devEntityUpdateTime DEV DEV
devEntityBE DEV DEV
devEntityEvents DEV DEV
devEntityWait DEV DEV
devEntityReasons DEV DEV
charDrawPrep RENDER SPEEDUP unit=characters role=part
zombieAtlasFast ENTITIES SPEEDUP unit=characters role=part
hordeBatch RENDER SPEEDUP unit=characters role=part unsafe  # C-376: HordeBatch still reads this key; the game's debug instanced shader drew characters' blood black
atlasBatch RENDER SPEEDUP unit=gpu role=part
atlasBatchFlush RENDER SPEEDUP needs=atlasBatch unit=gpu role=part
renderPrewarm RENDER SPEEDUP unit=characters role=part
renderPrewarmOutlines RENDER SPEEDUP needs=renderPrewarm unit=characters role=part
uiDepsKeyIndex UI SPEEDUP needs=uiRetained unit=ui role=part
uiAnimate UI SPEEDUP needs=uiRetained unit=ui role=part
uiSlack UI TRADEOFF needs=slackWork unit=ui role=option
uiSlackBudget UI TRADEOFF needs=uiSlack unit=ui role=option
uiMoveReplay UI SPEEDUP needs=uiRetained unit=ui role=part
modelLockPerInstance ENTITIES SPEEDUP unit=characters role=part
entityUpdateParallel ENTITIES TRADEOFF unit=entity role=option
entityUpdatePipeline ENTITIES SPEEDUP needs=entityUpdateParallel unit=entity role=part
entityUpdateSafeStates ENTITIES TRADEOFF needs=entityUpdateParallel unit=entity role=option
emitterDefer SOUND TRADEOFF needs=entityUpdateParallel unit=entity role=part
schedulerClassifyParallel ENTITIES SPEEDUP unit=entity role=part
schedulerFillParallel ENTITIES SPEEDUP needs=schedulerClassifyParallel unit=entity role=part
devSchedCheck DEV DEV
devSchedFillCheck DEV DEV
playerLosParallel ENTITIES TRADEOFF unit=visibility role=part
devLosCheck DEV DEV
skinTransformsPrecompute RENDER SPEEDUP needs=animBonesParallel unit=characters role=part
separateParallel ENTITIES TRADEOFF unit=entity role=part
devSepCheck DEV DEV
postupdateParallel ENTITIES SPEEDUP unit=entity role=part
devPostupdateCheck DEV DEV
actionEvalParallel ENTITIES TRADEOFF unit=entity role=part
devActionEvalCheck DEV DEV
animatorParallel ENTITIES TRADEOFF needs=actionEvalParallel unit=characters role=part
windGate BOOT SPEEDUP unit=cutaway role=part
devWind DEV DEV
devViewpoint DEV DEV
devStates DEV DEV
devTeleport DEV DEV
devWounds DEV DEV
modInfoPrefetch BOOT SPEEDUP unit=loadparallel role=part
roomSquareIndex BOOT SPEEDUP unit=loadcache role=part
logoSkip BOOT TRADEOFF unit=bootscreens role=option
textureCap BOOT SPEEDUP 0 8192 unit=parsers role=param
gpuPstateFeed SYSTEM TRADEOFF needs=gpuPstateCtx unit=power role=part
reflexBoostAdaptive FRAME TRADEOFF needs=reflexBoost unit=present role=option
luaJavaFastStubs LUA SPEEDUP needs=luaJavaFastNumbers unit=luaengine role=part
vblankLockFrame FRAME TRADEOFF needs=vblankLock unit=present role=option
texCompressGpu BOOT SPEEDUP needs=texCompress unit=parsers role=part
devTexCompressGpuCheck DEV DEV needs=texCompressGpu
rainTilesInstanced RENDER SPEEDUP needs=rainTiles unit=weather role=option
borderlessBypass FRAME SPEEDUP needs=borderlessFullscreen unit=present role=part
luaIndexCache LUA SPEEDUP unit=luaengine role=part
luaTickSlack LUA TRADEOFF needs=luaTickHz unit=luabudget role=part
zombieSpawnSpread ENTITIES TRADEOFF unit=entity role=option
zombieSpawnShells ENTITIES SPEEDUP 0 64 needs=zombieSpawnSpread,slackWork unit=entity role=param
burstGovernor FRAME TRADEOFF needs=zombieSpawnSpread unit=present role=part
zombieLodDynamic ENTITIES TRADEOFF unit=entity role=option
zombieLodUncappedFps ENTITIES TRADEOFF 0 240 needs=zombieLodDynamic unit=entity role=param
zombieLodBand ENTITIES TRADEOFF 0 64 needs=zombieLodDynamic unit=entity role=param
zombieLodPriced ENTITIES TRADEOFF needs=zombieLodDynamic unit=entity role=part
animatorPipeline ENTITIES SPEEDUP needs=animatorParallel unit=characters role=part
zombieFirstSightSprite ENTITIES TRADEOFF unit=characters role=option
devCompositeCensus DEV DEV
compositeReuse RENDER SPEEDUP unit=bakes role=part
bodyModelCache RENDER SPEEDUP unit=characters role=part
animBatchAsync ENTITIES TRADEOFF needs=animBonesParallel unit=characters role=part
skinPalettePrecompute RENDER SPEEDUP needs=skinTransformsPrecompute unit=characters role=part
fogDepthInPlace RENDER SPEEDUP needs=fogPass unit=weather role=part
fogMaskCache RENDER TRADEOFF unit=weather role=part
fogMaskFrames RENDER TRADEOFF 1 600 needs=fogMaskCache unit=weather role=param
zombieAnimDistantFarTiles ENTITIES TRADEOFF 0 10000 needs=zombieAnimDistantSkip unit=characters role=param
zombieAnimDistantFarEvery ENTITIES TRADEOFF 1 1000 needs=zombieAnimDistantSkip unit=characters role=param
zombieAnimDistantUnderLoad ENTITIES TRADEOFF needs=zombieAnimDistantSkip unit=characters role=part
zombieAnimDistantChasing ENTITIES TRADEOFF needs=zombieAnimDistantSkip unit=characters role=option
qualityVerifySteps RENDER TRADEOFF needs=qualityGovernor role=component
softHeapAdaptive SYSTEM TRADEOFF unit=memory role=part
hostMemGovernor SYSTEM SPEEDUP unit=memory role=part
directBufFast BOOT SPEEDUP unit=parsers role=part
fileQueueFast BOOT SPEEDUP unit=loadparallel role=part
asyncChunkSave WORLD SPEEDUP unit=streaming role=part
chunkPreRead WORLD SPEEDUP unit=streaming role=part
drivingJoinFast WORLD SPEEDUP unit=streaming role=part
bootSnapshot BOOT SPEEDUP unit=loadcache role=part
wovenSkipRedone BOOT SPEEDUP unit=launch role=part
modMegapack BOOT SPEEDUP unit=loadcache role=part
mipTailStreaming RENDER TRADEOFF unit=gpu role=option
ghostChunk WORLD TRADEOFF unit=streaming role=option
kinematicCoast ENTITIES TRADEOFF unit=entity role=option
zeroAllocArena SYSTEM SPEEDUP unit=memory role=part
bindlessMdi RENDER TRADEOFF unit=gpu role=option
texCompressLarge BOOT TRADEOFF needs=texCompress unit=parsers role=option
texCompressBc7 BOOT TRADEOFF needs=texCompress unit=parsers role=option
gcForced SYSTEM TRADEOFF unit=launch role=option
serverPathfinding SERVER SPEEDUP
serverSqliteAsyncSave SERVER SPEEDUP
serverUdpBuffers SERVER SPEEDUP
vehicleZoneKey SERVER SPEEDUP
horde TOP TOP
hordeSched ENTITIES TRADEOFF role=option
hordeAnim ENTITIES TRADEOFF role=option
hordeRender RENDER TRADEOFF role=option
hordePerf LUA TRADEOFF role=option
hordeTune ENTITIES TRADEOFF role=option
hordePanels LUA TRADEOFF needs=hordePerf role=option
hordeCars ENTITIES TRADEOFF needs=hordePerf role=option
hordeMask RENDER TRADEOFF needs=hordePerf role=option
hordeTab UI TRADEOFF needs=hordePerf role=option
hordeBlood RENDER TRADEOFF needs=hordePerf role=option
hordeDolls RENDER TRADEOFF needs=hordePerf role=option
hordeMips BOOT TRADEOFF needs=hordePerf role=option
hordeBeasts ENTITIES TRADEOFF needs=hordePerf role=option
hordeEarly RENDER TRADEOFF needs=hordePerf role=option
hordeAtlas RENDER TRADEOFF needs=hordeRender role=option
hordeNear ENTITIES TRADEOFF needs=hordeSched role=option
hordeFar ENTITIES TRADEOFF needs=hordeSched role=option
hordeGibs ENTITIES TRADEOFF needs=hordeSched role=option
hordeMdl RENDER TRADEOFF needs=hordeRender role=option
hordeHzLow ENTITIES TRADEOFF needs=hordeSched role=option
hordeOpen TOP TRADEOFF needs=horde role=option
hordeZState TOP TRADEOFF needs=horde role=option
hordePose ENTITIES TRADEOFF needs=hordeSched role=option
hordeGlide ENTITIES TRADEOFF needs=hordeSched role=option
hordeFast ENTITIES TRADEOFF needs=hordeSched role=option
hordeSee ENTITIES TRADEOFF needs=hordeSched role=option
hordeTouch ENTITIES TRADEOFF needs=hordeSched role=option
hordePush ENTITIES TRADEOFF needs=hordeSched role=option
hordeTurn RENDER TRADEOFF needs=hordeRender role=option
hordeThin RENDER TRADEOFF needs=hordeRender role=option
hordeFirst RENDER TRADEOFF needs=hordeRender role=option
hordePack RENDER TRADEOFF needs=hordeBlood role=option
""";
    private static final Map<String, Meta> METAS = new LinkedHashMap<>();
    /** The accepted range of each NUM key that has one (defaultsRev excepted), from META. */
    static final Map<String, int[]> RANGE = new LinkedHashMap<>();
    static {
        Set<String> gated = new java.util.LinkedHashSet<>(), unsafe = new java.util.LinkedHashSet<>();
        Map<Integer, List<String>> resetMap = new java.util.TreeMap<>();
        for (String raw : META.split("\n")) {
            String line = raw.split("#", 2)[0].trim();
            if (line.isEmpty()) continue;
            String[] p = line.split("\\s+");
            int i = 3, min = Integer.MIN_VALUE, max = Integer.MAX_VALUE;
            String stock = null;
            List<String> needs = List.of();
            Unit unit = null;
            Role role = Role.TOP;
            boolean g = false, u = false;
            List<Integer> resets = List.of();
            List<String> choices = List.of();
            if (p.length > 4 && p[3].matches("-?\\d+") && p[4].matches("-?\\d+")) {
                min = Integer.parseInt(p[3]); max = Integer.parseInt(p[4]); i = 5;
                RANGE.put(p[0], new int[] { min, max });
            }
            for (; i < p.length; i++) {
                if (p[i].startsWith("stock=")) stock = p[i].substring(6);
                else if (p[i].startsWith("needs=")) needs = List.of(p[i].substring(6).split(","));
                else if (p[i].startsWith("unit=")) { unit = Unit.fromSeed(p[i].substring(5)); if (unit == null && !p[i].equals("unit=fixes")) throw new IllegalStateException("META " + p[0] + ": " + p[i]); }
                else if (p[i].startsWith("role=")) role = Role.valueOf(p[i].substring(5).toUpperCase());
                else if (p[i].equals("gated")) g = true;
                else if (p[i].equals("unsafe")) u = true;
                else if (p[i].startsWith("reset=")) resets = java.util.Arrays.stream(p[i].substring(6).split(",")).map(Integer::valueOf).toList();
                else if (p[i].startsWith("choices=")) { choices = List.of(p[i].substring(8).split("\\|")); if (choices.stream().anyMatch(String::isEmpty)) throw new IllegalStateException("META " + p[0] + ": " + p[i]); }
                else throw new IllegalStateException("META " + p[0] + ": " + p[i]);
            }
            METAS.put(p[0], new Meta(Group.valueOf(p[1]), Kind.valueOf(p[2]), min, max, stock, needs, unit, role, g, u, resets, choices));
            if (g) gated.add(p[0]);
            if (u) unsafe.add(p[0]);
            for (int rev : resets) resetMap.computeIfAbsent(rev, k -> new ArrayList<>()).add(p[0]);
        }
        REVISION_GATED = Set.copyOf(gated);
        KNOWN_UNSAFE = Set.copyOf(unsafe);
        resetMap.replaceAll((k, v) -> List.copyOf(v));
        DEFAULT_RESETS = Map.copyOf(resetMap);
    }

    /** Plan 39: a part, param or fix has no setting of its own any more (the unit decides, or the constant); a line for it in an old file is dropped. */
    static boolean retired(Key k) { return k.role() == Role.PART || k.role() == Role.PARAM || k.role() == Role.FIX; }

    private static Key make(String n, Type t, String d, Where w, boolean stock, String doc) {
        Meta x = METAS.get(n);
        if (x == null) throw new IllegalStateException("no META row for key " + n);
        if (!x.choices().isEmpty() && t != Type.MODE) throw new IllegalStateException("META " + n + ": choices= on a non-MODE key");
        if (t == Type.MODE && !choices(n).contains(d)) throw new IllegalStateException("META " + n + ": default " + d + " is not in choices");
        return new Key(n, t, d, w, stock, doc, x.group(), x.kind(), x.min(), x.max(), x.stock(), x.needs(), x.unit(), x.role());
    }

    /** What a MODE key accepts, in the order a dropdown lists it: its META `choices=`, else off, on or auto. */
    static List<String> choices(String key) {
        Meta x = METAS.get(key);
        return x != null && !x.choices().isEmpty() ? x.choices() : List.of("off", "on", "auto");
    }

    static {
        List<Object> l = new ArrayList<>();
        Map<String, Key> m = new LinkedHashMap<>();
        Reg r = new Reg(l, m);
        r.key("enabled", FLAG, "true", BOTH, false, "enabled: master switch. When false every feature below stays off and the game runs stock.");
        r.key("defaultsRev", NUM, "10", CLIENT, false, "defaultsRev: written by PZ Butter; do not edit.");
        r.key("overrides", TEXT, "", BOTH, false, "overrides: every other setting, as +id (on), -id (off) or id=value, separated by spaces.\nExample: overrides=+cutawayFast -limiterSleep bakeFrameBudget=4\nThe ids and what they do are listed in SETTINGS.md. A group switch set to false beats this line.");
        for (Group g : Group.values()) {
            String sw = Overrides.groupSwitch(g);
            if (sw != null) r.key(sw, FLAG, "true", BOTH, false, sw + ": " + groupTitle(g) + ". false: every setting of this group acts as in the unmodded game.");
        }
        for (Unit u : Unit.values()) {
            if (u == Unit.LUABUDGET) continue;   // declared below as before; its role changes from part to unit key
            r.key(u.key(), FLAG, "true", BOTH, false, u.key() + ": unit switch for " + u.title() + ". false: every part of this unit acts as in the unmodded game.");
        }
        r.key("frameLog", FLAG, "false", BOTH, false, "frameLog: one line per frame in Zomboid/pzbutter/frames.out:\n  <epoch ms> <frame no> <ms since the last frame started> <ms in the frame step> <its main-thread CPU ms>\nand per presented frame in present.out, per second in threads.out.");
        r.key("limiterSleep", FLAG, "true", CLIENT, false, "limiterSleep: the frame limiter sleeps until 0.2 ms before the frame instead of spinning.");
        r.key("lowerCpuMode", NUM, "1", CLIENT, false, "lowerCpuMode: sleeps after each main, lighting and render pass while the window is behind or the game is\npaused: 1 = paused or window behind, 2 = only when paused and window behind, 3 = always (frame cap by\nsleeping 1000/fps - spent - 2 ms), 4 = never. 0 = stock, no sleeping.");
        r.key("renderIdleWait", FLAG, "false", CLIENT, false, "renderIdleWait: the render thread waits for the next frame instead of spinning.");
        r.key("presentPacing", MODE, "auto", CLIENT, false, "presentPacing: each frame's swap is held to a steady time after the game moment it shows (auto: with VRR).\nLow-lag: the hold is the 95th percentile of how late frames are ready, so only unusually early frames wait.\nclock: no frame waits; the simulation steps the predicted time between presents instead (changes simulation timing).");
        r.key("vrr", MODE, "off", CLIENT, false, "vrr: variable refresh (auto: detected from the display driver).");
        r.key("vrrCap", FLAG, "false", CLIENT, false, "vrrCap: with VRR, uncapped or above the panel's max caps at refresh - refresh^2/3600.");
        r.key("borderlessFullscreen", MODE, "off", CLIENT, false, "borderlessFullscreen: the borderless window becomes a fullscreen window at the desktop mode (auto: with VRR).");
        r.key("vsyncAdaptive", FLAG, "false", CLIENT, false, "vsyncAdaptive: swap interval -1, a late frame tears instead of waiting a refresh.");
        r.key("gpuWaitAfterSwap", FLAG, "false", CLIENT, false, "gpuWaitAfterSwap: with gpuMaxFrames, the render thread waits for the GPU right after a swap instead of before the next one, in short slices, serving the game's input requests meanwhile.");
        r.key("gpuMaxFrames", NUM, "2", CLIENT, false, "gpuMaxFrames: at most this many frames queued for the GPU (0: off). Acts only when the GPU falls behind.");
        r.key("reflexSleep", FLAG, "false", CLIENT, false, "reflexSleep: each frame starts later by the time finished frames would only have waited, never more than the game's own idle time.");
        r.key("reflexBoost", FLAG, "false", CLIENT, false, "reflexBoost: NVIDIA's prefer-maximum-performance while in a world.");
        r.key("reflexCapFps", NUM, "0", CLIENT, false, "reflexCapFps: with vsync, the cap (0: auto, refresh - refresh^2/3600).");
        r.key("vblankLock", FLAG, "false", CLIENT, false, "vblankLock: with vsync, frames start a measured time before vblank (X11 + NVIDIA).");
        r.key("luaBudget", FLAG, "true", CLIENT, false, "luaBudget: the merged LuaBudget mod. Its rules stay in Zomboid/LuaBudget.properties; no rules, no effect.");
        r.key("luaBudgetFps", NUM, "0", CLIENT, false, "luaBudgetFps: the frame rate luaBudget aims to keep, 10 to 240; 0 uses targetFps from Zomboid/LuaBudget.properties. A rule with an fps of its own keeps it. Applies within a second, no restart. Higher aims higher: rules start skipping handlers sooner.");
        r.key("zombieStride", FLAG, "false", CLIENT, false, "zombieStride: with luaBudget on and the Tripping Zombies fix mod loaded, that mod's per-zombie handler runs once in 6 of a zombie's own updates; a zombie with a fall, knockdown or unstick pending runs every update.");
        r.key("chunkDispatch", FLAG, "false", CLIENT, false, "chunkDispatch: fix mods that share the square filter get their square handlers once per loaded chunk (one Lua entry per chunk, only the squares a handler wants) instead of once per square. A handler sees a square after its whole chunk has loaded.");
        r.key("luaSkipEmpty", FLAG, "true", CLIENT, false, "luaSkipEmpty: Lua functions with an empty body (function() end) are not called.");
        r.key("luaTiming", FLAG, "false", CLIENT, false, "luaTiming: once a minute, the ten slowest Lua event handlers to the console (and lua.out with frameLog).");
        r.key("luaTimingTop", NUM, "10", CLIENT, false, "luaTimingTop: how many Lua event handlers luaTiming lists each minute (the slowest first). Raise it (200) to size every mod's handlers, not just the top ten.");
        r.key("luaAdvise", FLAG, "false", CLIENT, false, "luaAdvise: once a minute, name each Lua handler that costs more than 5 ms per second of Lua time, once per session (advice only).");
        r.key("luaBudgetAuto", FLAG, "false", CLIENT, false, "luaBudgetAuto: each mod handler luaAdvise names becomes a rule in LuaBudget.properties (N from its cost), kept current; edited or deleted rules are left alone.");
        r.key("luaBoundary", FLAG, "false", CLIENT, false, "luaBoundary: diagnostic at telemetryLevel=deep. Counts every Java method called from Lua, and how often the same one is called twice in a frame, once a minute. Off by default.");
        r.key("uiTiming", FLAG, "false", CLIENT, false, "uiTiming: once a minute, the UI's time per frame and the 15 slowest windows go to the console and ui.out (diagnostic).");
        r.key("uiCensus", FLAG, "false", CLIENT, false, "uiCensus: diagnostic; with uiTiming on, also counts what each UI window reads per frame and how often it read the same values twice in a row.");
        r.key("uiRetained", FLAG, "false", CLIENT, false, "uiRetained: alias of hordePanels (the crowd engine's retained HUD panels). Set true to arm hordePanels instead of its default. Was: a window that read nothing new since its last frame is drawn from its recorded draw list.");
        r.key("uiWriteCounter", FLAG, "false", CLIENT, false, "uiWriteCounter: Lua tables count their value-changing writes (a field added to KahluaTableImpl, needs a restart); with uiRetained, a retained window's replay check skips re-reading the tables whose count has not changed. Off by default.");
        r.key("uiRetainHandles", FLAG, "false", CLIENT, false, "uiRetainHandles: with uiRetained, a retained window's recorded Java getters are called again through a MethodHandle built once per method instead of Method.invoke (same answers, same failure handling). Off by default.");
        r.key("uiQuietEpoch", FLAG, "false", CLIENT, false, "uiQuietEpoch: with uiWriteCounter and uiRetained, every value-changing write to a table a retained window read moves one global counter, and a window whose reads were all verified at the current count is not verified again until it moves. Off by default.");
        r.key("uiOpaqueBackoff", FLAG, "false", CLIENT, false, "uiOpaqueBackoff: with uiRetained, a window whose render has side effects (it writes tables, reads the clock or draws from Java) is not recorded again for 1, 2, 4 ... 60 frames after each such render, instead of every frame. Off by default.");
        r.key("uiRetainedChildren", FLAG, "false", CLIENT, false, "uiRetainedChildren: panels inside a redrawn window are reused when nothing they read changed (works with uiRetained or uiRetainCheck).");
        r.key("uiRetainedChildCheapUs", NUM, "2", CLIENT, false, "uiRetainedChildCheapUs: with uiRetainedChildren, a nested element whose drawing averages under this many microseconds is drawn every time instead of recorded and checked (0 = record every one; up to 1000).");
        r.key("uiRetainedChildLearned", FLAG, "false", CLIENT, false, "uiRetainedChildLearned: with uiRetainedChildren, once checking a nested element's record has been timed, the element is recorded only if drawing it takes longer than checking it, in place of the fixed uiRetainedChildCheapUs limit.");
        r.key("uiVerify", FLAG, "true", CLIENT, false, "uiVerify: uiRetained checks everything a window read before reusing it; uiRetained needs it.");
        r.key("uiRetainedMods", FLAG, "true", CLIENT, false, "uiRetainedMods: windows from mods are reused too (false: only the game's own windows). With modProfile=custom.");
        r.key("uiRetainExclude", TEXT, "ObjectTooltip,ISToolTip,ISToolTipInv", CLIENT, false, "uiRetainExclude: windows that are always drawn live (Java class name or Lua Type), comma separated.");
        r.key("uiRetainCheck", FLAG, "false", CLIENT, false, "uiRetainCheck: diagnostic; never reuses a window, but compares each draw list it would have reused with the live one and logs differences.");
        r.key("luaInternConstants", FLAG, "true", CLIENT, false, "luaInternConstants: string constants of loaded Lua are interned, so table lookups match by identity first.");
        r.key("luaWorkerGate", FLAG, "false", CLIENT, false, "luaWorkerGate: Lua reached from PZ Butter's frame workers waits its turn and runs as the game thread. Needed by the zombie and entity updates on workers (a later version); until then it changes nothing.");
        r.key("luaFileWriteThrottle", FLAG, "false", CLIENT, false, "luaFileWriteThrottle: changes when mod files reach the disk. A heartbeat, pulse, ping or temp-log file opened again within 2 s, or any file rewritten within 0.5 s, is kept in memory and written once the time is up. The last content always reaches the disk, and a mod that reads the file back gets it first.");
        r.key("quietLog", FLAG, "false", CLIENT, false, "quietLog: changes the log. Vanilla lines the game already worked around (font fallback, name sanitising, defaulted helper bone, skipped vehicle script part, a duplicate item id) are not printed; other lines print like before.");
        r.key("errorBoxOff", FLAG, "false", CLIENT, false, "errorBoxOff: the red on-screen ERROR counter box is not drawn; errors still go to the log.");
        r.key("luaErrorThrottle", FLAG, "false", CLIENT, false, "luaErrorThrottle: changes the log. An error from the same Lua instruction is formatted and printed the first 3 times, then counted with one line every 100; the in-game error counter, popup and error list still get every one. Off in debug mode.");
        r.key("luaBake", FLAG, "false", CLIENT, false, "luaBake: after the world starts, a low-priority thread compiles every Lua function the luaJit compiler accepts (not only the ones entered 1,000 times) and adds the classes to the luaJit cache, so later launches find them there. Costs CPU for a while after the first launch with a new mod list. Only functions the game entered, most entered first, up to luaBakeMaxMb. Needs luaJit. Off while pz-luajit runs.");
        r.key("luaBakeMaxMb", NUM, "16", CLIENT, false, "luaBakeMaxMb: luaBake stops once the classes it compiled this session pass this many megabytes (most entered functions first; a function the game never entered is left alone). Later sessions add more. Needs luaBake.");
        r.key("luaJitCachedThreshold", NUM, "1000", CLIENT, false, "luaJitCachedThreshold: a Lua function whose compiled class is already in the luaJit cache installs it at this many entries instead of 1,000 (1 = at the first entry; costs one hash of the function). Lower values start fast code sooner and load more classes. Needs luaJit.");
        r.key("luaJit", FLAG, "false", CLIENT, false, "luaJit: Lua functions the interpreter has entered 1,000 times are compiled to Java bytecode on a background thread; results, errors, error lines and coroutines stay the game's. Debug mode and luaLoadPrefilter tracing take the interpreter. Off while devLuaOpCensus counts. Off by default.");
        r.key("mapObjectsFast", FLAG, "false", CLIENT, false, "mapObjectsFast: a joining square with no object whose sprite name has an OnNewWithSprite or OnLoadWithSprite callback skips the game's walk over its objects.");
        r.key("hotsaveWarmup", FLAG, "false", CLIENT, false, "hotsaveWarmup: single player; right after the world loads, the map metadata, zone and animal zone serialisers run three times into a throwaway buffer, so the first hot save of the session does not run them cold.");
        r.key("animalLosFast", FLAG, "false", CLIENT, false, "animalLosFast: an animal's sight pass counts the zombies that cannot affect it (it does not flee zombies, or they are more than 10 squares away) and applies them in one step, in order, instead of one call each.");
        r.key("scriptParserParallel", FLAG, "false", CLIENT, false, "scriptParserParallel: with scriptParserFast, a few threads read the script files and strip and tokenize them ahead of the game's loading loop; a result is used only for text equal to what the game read.");

        r.key("demandPrio", FLAG, "true", CLIENT, false, "demandPrio: the engine queues every texture at priority 7 and inserts on a strict greater-than, so a menu request lands behind the whole boot backlog; at the menu band 7 becomes 9 (demand) and bulk slices mark it 3; other bands untouched.");
        r.key("vehicleWarm", FLAG, "true", CLIENT, false, "vehicleWarm: warms car textures at the menu a few cars at a time (32 scripts per 100 ms), so loading the world does not decode them behind the loading bar. It steps aside when the texture budget fills, when a menu click is waiting, and in the first seconds of the menu; cars it did not reach load the old way during the world load.");
        r.key("queryCache", FLAG, "true", CLIENT, false, "queryCache: the texture-compression capability question is answered once instead of one blocking render-thread trip per ask (the options screen asks several times per open), and an unchanged display-mode request is skipped the same way.");
        r.key("nativeShaderLeakFix", FLAG, "true", CLIENT, false, "nativeShaderLeakFix: a model shader property block keeps the buffer the allocator returns when it grows (the stock code drops it and uses freed memory), allocates instead of resizing nothing, and frees its native buffer when collected. Fixes a native leak and a possible crash; nothing changes in play.");
        r.key("regionJobLeakFix", FLAG, "true", CLIENT, false, "regionJobLeakFix: single player; the region worker hands each saved chunk-update job back to the engine's pool instead of dropping it, which stock leaks a 64 KB buffer per region update. Servers are untouched.");
        r.key("worldExitCleanupFix", FLAG, "true", CLIENT, false, "worldExitCleanupFix: leaving a world empties the static lists and maps the game fills while playing (floor and shadow squares, bodies, fishing and trading state, zones, vehicle cache) so their contents can be freed; a second world starts from the same empty state a fresh launch has.");
        r.key("serverDisconnectLeakFix", FLAG, "true", SERVER, false, "serverDisconnectLeakFix (server): a player who disconnects is removed from the zombie ownership, request and send tables, the animal extra-update table and the trading data, and finished trades are dropped; stock keeps them, and everything they point to, until the server stops.");
        r.key("fboPoolTrimFix", FLAG, "false", CLIENT, false, "fboPoolTrimFix: the chunk framebuffer pool no longer stays at its peak size; chunks unused for ten seconds of frames are freed, two per second, keeping two per height, so video memory drops after a busy area and the next request builds a fresh one like an empty pool does.");
        r.key("renderPoolLeakFix", FLAG, "true", CLIENT, false, "renderPoolLeakFix: the model render pool lets go of the last frame's model data when you leave a world, and the throwaway body description built for each corpse draw gives its bone transforms back to the pool instead of dropping them; saves allocation churn and a little memory, nothing changes on screen.");
        r.key("metaGridBounds", FLAG, "false", CLIENT, false, "metaGridBounds: while the world map loads, the 8 loader threads skip every cell outside the area the map folders cover instead of looking up a header name for each of the 250,000 cells of the widened grid; the same cells load.");
        r.key("basementsFast", FLAG, "false", CLIENT, false, "basementsFast: basement placement at world load checks each building against an index instead of the whole building list, the basement file is read and written through a buffer, and each streamed-in chunk checks only the basements that overlap it instead of all of them; same basements appear.");
        r.key("processItemsFast", FLAG, "false", CLIENT, false, "processItemsFast: the cell's item-removal step, which runs twice a frame, is skipped when no item is waiting to be removed; stock walks every item in the world each time just to remove nothing.");
        r.key("sqliteWal", FLAG, "false", CLIENT, false, "sqliteWal: the vehicle and player databases keep a write-ahead log instead of a journal that is truncated at every commit, so saving many vehicles syncs the disk less often; a committed vehicle still survives a crash. While a world is open there are two extra files (vehicles.db-wal and vehicles.db-shm) beside the database: back up the whole folder, not the .db file alone.");
        r.key("visPolyOrphan", FLAG, "false", CLIENT, false, "visPolyOrphan: the visibility polygon rewrites one vertex buffer every frame while the graphics card may still be reading last frame's copy, which makes the driver wait; the buffer is replaced by a fresh store of the same size first, the picture is the same.");
        r.key("lightCheckFast", FLAG, "false", CLIENT, false, "lightCheckFast: the lighting update checks every light the lighting library knows against the list of lamp posts with a locked list scan each, which is slow in towns with many lights; the list is looked up through an identity set instead, with the same result.");
        r.key("missingFileFast", FLAG, "false", CLIENT, false, "missingFileFast: the boot reads optional files (fileGuidTable.xml, clothing decals, hair, beard and voice styles) once per mod and most mods have none, so hundreds of file-not-found errors were thrown and dropped; a missing file now raises the same error without the stack trace.");
        r.key("fontReuse", FLAG, "false", CLIENT, false, "fontReuse: the game loads all its fonts a second time after the mods are loaded; that second load is skipped when the language, the font options and the font files (including any a mod adds or replaces) are the same as in the first, so the fonts load once.");
        r.key("mpZombieParseFast", FLAG, "false", BOTH, false, "mpZombieParseFast: a multiplayer server and client no longer search the whole zombie list for every zombie of every packet: a zombie remembers where it sits in the list, and the real search runs only when that is stale. Same answers as stock.");
        r.key("serverTickFast", FLAG, "false", SERVER, false, "serverTickFast (server): the server's list of cells near players is asked 'is this cell in it' without walking the list: a cell remembers where it sits and the real search runs only when that is stale. Same answers as stock.");
        r.key("emptyActionTick", FLAG, "false", BOTH, false, "emptyActionTick: the per-tick update of player actions and transactions is skipped while none is queued, instead of building empty lists and streams every tick. The same result, less garbage.");
        r.key("chunkChecksumFast", FLAG, "false", SERVER, false, "chunkChecksumFast (server): the checksum of a chunk file that a joining player is sent is read in 64 KB pieces instead of 1 KB, so the server makes a sixty-fourth of the read calls. The same checksum.");
        r.key("bloodRelevanceCull", FLAG, "false", SERVER, false, "bloodRelevanceCull (server): a blood splatter is sent only to players whose view covers the spot, not to every player on the server. A player far away does not see a splatter they could not see anyway.");
        r.key("statIdleGate", FLAG, "false", SERVER, false, "statIdleGate (server): while Prometheus is off and no admin has asked for statistics, the server gathers its network statistics every 30 seconds instead of every second. The statistics console command then shows values up to 30 seconds old.");
        r.key("vehicleParkedSyncSec", NUM, "0", BOTH, false, "vehicleParkedSyncSec: seconds between passenger updates of an empty, unchanged parked vehicle, on a server and on its clients; 0 is stock (every vehicle every second). A vehicle with somebody in it, or whose occupants just changed, still updates every second, so entering and leaving a car is not delayed.");
        r.key("mpStreamWakeFast", FLAG, "false", CLIENT, false, "mpStreamWakeFast: on a multiplayer client, chunk data that arrives from the server wakes the world streamer thread at once instead of waiting out its 20-140 ms sleep, and a received chunk is inflated through a 32 KB buffer instead of 1 KB.");
        r.key("mpZeroDebugPing", FLAG, "false", CLIENT, false, "mpZeroDebugPing: a multiplayer client no longer holds each received packet for 5 ms before processing it, so server answers (item moves, vehicle and zombie updates) show up a few milliseconds earlier. Packets are still handled in the order they arrived.");
        r.key("playerSaveBuf", FLAG, "false", SERVER, false, "playerSaveBuf (server): a player save starts with a buffer as large as the biggest save seen so far instead of 32 KB, so a heavily geared player is serialized once instead of up to eight times. The saved bytes are identical.");
        r.key("downloadDeflateFast", FLAG, "false", SERVER, false, "downloadDeflateFast (server): map chunks sent to players are compressed at the fastest zlib level instead of the default one: less server CPU per chunk, somewhat more network traffic. Players receive the same data.");
        r.key("mapVisitedPartial", FLAG, "false", CLIENT, false, "mapVisitedPartial: when new parts of the map are uncovered, only the changed rows of the map's fog texture are uploaded to the graphics card instead of the whole texture.");
        r.key("glRestoreBatch", FLAG, "false", CLIENT, false, "glRestoreBatch: while a character is drawn, the graphics state is restored once at the end instead of after every piece of clothing and every attachment.");
        r.key("blendAttribCache", FLAG, "false", CLIENT, false, "blendAttribCache: the two bone attribute positions of a model's vertex format are remembered instead of searched after every skinned draw.");
        r.key("enumValuesCache", FLAG, "false", SERVER, false, "enumValuesCache (server): two lists the server copied for every connection and every pair of players each tick are kept and reused.");
        r.key("whitelistIndex", FLAG, "false", SERVER, false, "whitelistIndex (server): adds a database index so a login looks up the player's name without reading the whole whitelist. The index stays in the server's database.");
        r.key("worldGenGlobCache", FLAG, "false", BOTH, false, "worldGenGlobCache: while generating new map areas the game prepares each tile-name pattern once instead of again for every square.");
        r.key("debugDumpSkip", FLAG, "false", BOTH, false, "debugDumpSkip: outside debug mode the game no longer writes its two text listings (AllRecipes.txt at boot, WorldDictionaryReadable.lua at world load and save); nothing reads them back, so they just stop updating; boot and saving are a little shorter.");
        r.key("worldGenAttachFast", FLAG, "false", BOTH, false, "worldGenAttachFast: while generating new map areas the floor materials around each square are collected with a plain loop instead of temporary streams; the same edge tiles are placed.");
        r.key("deadBodyFast", FLAG, "false", BOTH, false, "deadBodyFast: rot stages and corpse removal are checked once per game minute instead of every frame, and every frame while a playing-dead zombie exists, so it still gets up on time.");
        r.key("metaEntitySaveSec", NUM, "0", SERVER, false, "metaEntitySaveSec (server): seconds between saves of the entity data file while chunks are being written; 0 is stock (once a second, on the game thread). A longer wait means fewer hitches on a busy server and up to that many seconds of entity changes lost in a crash; world saves and shutdown still save at once.");
        r.key("worldGenRegexCache", FLAG, "false", CLIENT, false, "worldGenRegexCache: generating a new chunk in a generated world (worldgen) reuses the compiled name patterns for protected and cleaned tiles instead of compiling them again for every tile; the same tiles are kept and removed.");
        r.key("worldMapFast", FLAG, "false", CLIENT, false, "worldMapFast: loading the world map file looks up each feature's shared properties in a hash map instead of comparing against every distinct set, reads the map file through an unlocked buffer, and buffers the map image files; the same map is loaded.");
        r.key("translatorFast", FLAG, "false", CLIENT, false, "translatorFast: loading the translation files skips the disk lookup for every mod that has no folder for the language, and skips the text-pattern pass over every translation line that has no percent sign, reads plain translation files in one pass, and copies the English recorded-media text instead of reading it twice when the game is in English; same text is shown, boot is a little shorter.");
        r.key("xmlShareFast", FLAG, "false", CLIENT, false, "xmlShareFast: the game's XML loader builds the class description for each data type once instead of once per loader thread, and each thread reuses its XML reader instead of building a new one for every file; the same data is read, boot is a little shorter.");
        r.key("pathSlashNoRegex", FLAG, "false", CLIENT, false, "pathSlashNoRegex: turning backslashes in file and texture names into slashes is a plain character swap instead of a text pattern compiled every time; same names come out.");
        r.key("scriptHeaderFast", FLAG, "false", CLIENT, false, "scriptHeaderFast: while the game reads its script files, the part of each block in front of the first brace is cut out with a plain character search instead of a text pattern that is compiled for every block; same text comes out, boot is a little shorter.");
        r.key("natureFindFast", FLAG, "false", CLIENT, false, "natureFindFast: finding the grass or tile type of a square while a chunk loads is a plain loop instead of building a stream, a closure and an Optional for every grass tile; same type is found.");
        r.key("cutawayNoRegex", FLAG, "false", CLIENT, false, "cutawayNoRegex: the cutaway drawing of medical and roof tiles reads the number at the end of a tile name with a plain string search instead of compiling a text pattern every time; same number comes out.");
        r.key("regionWorkerFast", FLAG, "false", CLIENT, false, "regionWorkerFast: the region worker reads and writes its header file through a buffer (one system call instead of one per byte), and stopping it waits for the thread to end instead of spinning a core.");
        r.key("luaStringPool", FLAG, "true", CLIENT, false, "luaStringPool: Lua pattern matching (string.find/match/gmatch/gsub) clones its string pointers as plain objects instead of passing them through the engine's synchronized pool, until the game reaches play; loading only.");
        r.key("wovenJar", FLAG, "false", CLIENT, false, "wovenJar: !!! WARNING: before removing PZ Butter or ZombieBuddy, turn this off and start the game once, or delete Zomboid/pzbutter/woven/woven.jar. Otherwise the game does not start !!! One launch saves the game classes as ZombieBuddy and PZ Butter change them into Zomboid/pzbutter/woven/woven.jar; with jvmJson, aotCache and aotUnsigned the launcher then loads them from it, so the AOT cache can hold them. A changed game, mod or setting gives a normal start and a new jar.");
        r.key("wovenJarMods", FLAG, "false", CLIENT, false, "wovenJarMods: with wovenJar, the jars of installed Java mods that ZombieBuddy accepted last session also go on the launcher class path (after the game), so the startup cache can hold their classes too. At every start each jar is checked again (the same file, the mod still active, ZombieBuddy's approval still given); one that fails is left out and is gone from the class path at the next launch. Off by default.");
        r.key("modHookSafety", FLAG, "false", CLIENT, false, "modHookSafety: a hook of another installed Java mod that throws an error no longer reaches the game code it runs in: the error is logged once per hook class and that call of the hook does nothing, as if the mod had caught it. Changes what happens when another mod fails, so it is off by default. PZ Butter's own hooks are not touched.");
        r.key("aotTraining", FLAG, "false", CLIENT, false, "aotTraining: once, with jvmJson and aotCache. The next launch that records the AOT cache creates a new world (PZButterTraining-...), walks, drops an item so the game saves, crafts, drives a spawned car and meets a horde in it for about 4 minutes, then quits; the cache then holds profiles of play. It opens none of your saves, acts in no other world and puts Continue back; the new world stays in your load list. Do not press anything during the run. The key turns itself off when the run starts.");
        r.key("devWovenCheck", FLAG, "false", CLIENT, false, "devWovenCheck: in a launch served from woven.jar, compares the hook calls of every served class with the jar's copy at the first frame. It redefines those classes, so such a launch caches none of them.");
        r.key("logDedupe", FLAG, "false", CLIENT, false, "logDedupe: changes the log. A line printed again within 3 s is dropped and counted; one summary line per repeated line every 3 s.");
        r.key("luaGcNoop", FLAG, "false", CLIENT, false, "luaGcNoop: a mod's collectgarbage no longer forces a full collection. Off by default.");
        r.key("lightingSyncPark", FLAG, "false", CLIENT, false, "lightingSyncPark: the lighting thread parks to its next update instead of yield-spinning. Off by default.");
        r.key("corePlacement", FLAG, "false", CLIENT, false, "corePlacement: latency threads on performance cores on hybrid CPUs. Off by default.");
        r.key("coreIsolate", FLAG, "false", CLIENT, false, "coreIsolate: with an SMT CPU on Linux, the game and render threads keep coreIsolateCores physical cores (one logical CPU each) and every other thread is kept off both logical CPUs of those cores. Off by default.");
        r.key("coreIsolateCores", NUM, "2", CLIENT, false, "coreIsolateCores: with coreIsolate, how many of the best physical cores are kept for the game and render threads.");
        r.key("coreIsolateClamp", FLAG, "false", CLIENT, false, "coreIsolateClamp: with coreIsolate, utilization clamps instead of core masks (Linux sched_setattr): game and render threads at least 80 %, other threads at most 30 %. Works with or without SMT. Off by default.");
        r.key("coreIsolateL3", FLAG, "false", CLIENT, false, "coreIsolateL3: with coreIsolate, the reserved cores are taken from the best core's L3 cache domain only (a CPU with several core complexes). Off by default.");
        r.key("gpuPstate", FLAG, "false", CLIENT, false, "gpuPstate: AMD on Linux: a steady GPU clock level from each frame's GPU time. Off by default.");
        r.key("gpuPstateCtx", FLAG, "false", CLIENT, false, "gpuPstateCtx: AMD on Linux, no root: a stable GPU clock level for this process's own context (the amdgpu context ioctl on the render node), chosen from the p90 of the last second's GPU frame times: up at once above 85 % of the frame interval, down after three calm seconds when the slowdown measured there still fits, a failed step down waits 6, 12 ... 64 seconds. Auto while uncapped, loading or with VRR. The card returns to the driver when the game exits. Off by default.");
        r.key("workerQosMac", TEXT, "off", CLIENT, false, "workerQosMac: macOS QoS class for the frame workers. Off by default.");
        r.key("modProfile", TEXT, "custom", CLIENT, false, "modProfile: custom uses modCompat and uiRetainedMods as written; performance = modCompat report and uiRetainedMods true; compatibility = modCompat auto and uiRetainedMods false.");
        r.key("modCompat", MODE, "report", BOTH, false, "modCompat: other Java mods that patch a game method PZ Butter replaces, or replace one PZ Butter patches. off; report (list them at start); auto (also switch those PZ Butter features off).");
        r.key("uiTickStagger", FLAG, "true", CLIENT, false, "uiTickStagger: each window runs its 10-per-second Lua update in its own slot instead of all in one frame.");
        r.key("luaFastGlobals", FLAG, "false", BOTH, false, "luaFastGlobals: getGameTime(), getPlayer(), getCore() and the other singleton getters (and GameTime.getInstance()) called from Lua skip the reflective invoker. Same objects as stock.");
        r.key("uiLuaFast", FLAG, "true", CLIENT, false, "uiLuaFast: the inventory item list skips its second drawing pass when nothing is dragged.");
        r.key("modOptionsFast", FLAG, "false", CLIENT, false, "modOptionsFast: during a Lua (re)load, PZAPI.ModOptions.load reads ModOptions.ini once instead of once per mod (about 2 s at boot); stock load() returns at the main menu.");
        r.key("windSwayAutoTreeDetail", FLAG, "true", CLIENT, false, "windSwayAutoTreeDetail: auto-tune WindSway tree detail from PZ Butter's GPU timer (PZButter_WindSway WS-2).");
        r.key("ltpeVirtualInsertion", FLAG, "false", CLIENT, false, "ltpeVirtualInsertion: LTPE-3 core variant inserts oats into parsed distribution data instead of mutating the Lua tables. Off by default; mutually exclusive with the LTPE fix mods in practice.");
        r.key("textWidthCache", FLAG, "true", CLIENT, false, "textWidthCache: measured text widths are kept (context menus re-measure every option on every opening).");
        r.key("mapStreetMemo", FLAG, "true", CLIENT, false, "mapStreetMemo: street lengths and names kept per view and language; one index map per label sort.");
        r.key("mapStreetCache", FLAG, "true", CLIENT, false, "mapStreetCache: the street-label layout is reused while the map view is unchanged.");
        r.key("mapVisitedFast", FLAG, "true", CLIENT, false, "mapVisitedFast: the explored-area texture is built a row at a time.");
        r.key("soundTickHz", NUM, "0", CLIENT, false, "soundTickHz: ambience and zombie sound parameters refresh at this rate (0 = stock; 60 refreshes them at 60 Hz).");
        r.key("emitterIdleSkip", FLAG, "false", CLIENT, false, "emitterIdleSkip: a silent zombie skips its sound parameters and emitter ticks.");
        r.key("emitterLazyPosition", FLAG, "false", CLIENT, false, "emitterLazyPosition: with emitterIdleSkip, a silent zombie's sound source is moved to the zombie when a sound starts instead of on every update.");
        r.key("worldSoundCleanupFast", FLAG, "false", CLIENT, false, "worldSoundCleanupFast: world sounds are cleaned up by visiting only the chunks whose sounds expire now, and the same sounds are heard.");
        r.key("hearingHoist", FLAG, "false", CLIENT, false, "hearingHoist: zombies pick the loudest sound they hear with less repeated work, and the same sound is picked.");
        r.key("worldSoundFast", FLAG, "false", CLIENT, false, "worldSoundFast: fish scaring is worked out once per game minute for each sound position, so repeated sounds cost less, and the fish data (expired scares, chum, idle zones) is refreshed once per game minute instead of every frame.");
        r.key("soundZoneCache", FLAG, "false", CLIENT, false, "soundZoneCache: ambient zone sound levels are reused while you stay on one square, so the zone lookup costs less each frame.");
        r.key("electricityLevelRange", FLAG, "false", CLIENT, false, "electricityLevelRange: the power check scans only the height range of loaded chunks, so the same result comes back with less work.");
        r.key("fliesToggleFix", FLAG, "false", CLIENT, false, "fliesToggleFix: moving between chunks next to an unchanged corpse pile no longer redraws that chunk, which removes a hitch.");
        r.key("clientLuaUnlisted", FLAG, "false", CLIENT, false, "clientLuaUnlisted: on a multiplayer server whose mod list does not include PZ Butter, the game would leave out all of PZ Butter's Lua (options page, mod patches); this loads its folder for the client anyway, after the mods it patches.");
        r.key("fmodNullHandleFix", FLAG, "false", CLIENT, false, "fmodNullHandleFix: when FMOD is out of event slots, the emitter sound is dropped instead of crashing the game.");
        r.key("corpseFliesCap", FLAG, "false", CLIENT, false, "corpseFliesCap: flies around corpse piles are counted up to 12, which also lowers corpse sickness next to piles above 12.");
        r.key("audioLimiter", FLAG, "false", CLIENT, false, "audioLimiter: changes what you hear. Loud peaks are held under the ceiling below, using FMOD's own limiter on the master output.");
        r.key("audioLimiterCeilingDb", NUM, "-2", CLIENT, false, "audioLimiterCeilingDb: the highest level the limiter lets through, in dB (-12 to 0; -2 leaves some headroom).");
        r.key("audioLimiterStereoFold", FLAG, "true", CLIENT, false, "audioLimiterStereoFold: with a stereo output, the limiter works on the stereo mix. Only acts together with audioLimiter.");
        r.key("occlusionSkipLightingOnly", FLAG, "false", CLIENT, false, "occlusionSkipLightingOnly: the wall occlusion grid is rebuilt only when something other than light changed, so light updates cost less.");
        r.key("lightInfoOncePerFrame", FLAG, "false", CLIENT, false, "lightInfoOncePerFrame: a clean square's light is read once per lighting update instead of on every query, so the light lookups cost less.");
        r.key("lightSwitchCheckMs", NUM, "0", CLIENT, false, "lightSwitchCheckMs: a light switch reuses its power answer for this many milliseconds of real time (0 = stock; 250 = a quarter second at any frame rate), so a power change shows that late.");
        r.key("gridStackInterval", NUM, "0", CLIENT, false, "gridStackInterval: the buildings-in-front scans run every this many frames while you stay put and are not aiming or climbing (0 = stock; 8), so a hide may show a few frames late.");
        r.key("roofHideDebounceFrames", NUM, "0", CLIENT, false, "roofHideDebounceFrames: a carport roof's hide or show must hold this many frames before it changes (0 = stock; 8), so it doesn't flicker.");
        r.key("roofHideSpatial", FLAG, "false", CLIENT, false, "roofHideSpatial: with roofHideDebounceFrames, a carport roof changes as soon as you have moved 0.6 tiles past the point where it last agreed, so only jitter at a doorway waits for the frames.");
        r.key("cutawayInvalidateChanged", FLAG, "false", CLIENT, false, "cutawayInvalidateChanged: only chunks where a wall's cutaway actually changed are redrawn, so fewer chunks are rebuilt.");
        r.key("cutawayVisitPrefilter", FLAG, "false", CLIENT, false, "cutawayVisitPrefilter: walls that cannot cut away are skipped before their squares are checked, so the cutaway pass costs less.");
        r.key("cutawayRadius", NUM, "0", CLIENT, false, "cutawayRadius: cutaway wall checks only reach chunks this close to you (0 = stock; 6); only far zoomed-out views change.");
        r.key("cutawayFast", FLAG, "true", CLIENT, false, "cutawayFast: clean chunks reuse their stored cutaway occluder masks instead of testing every square again.");
        r.key("rainSplashesFast", FLAG, "false", CLIENT, false, "rainSplashesFast: rain splashes start by skipping idle squares with a local random generator; the same odds, with less work per frame.");
        r.key("rainTiles", FLAG, "false", CLIENT, false, "rainTiles: rain and snow particles are packed once per frame; the copies for the other screen cells are made on the render thread.");
        r.key("weatherMaskIdleSkip", FLAG, "false", CLIENT, false, "weatherMaskIdleSkip: with no clouds, fog or precipitation active (and none fading out), the weather mask is not drawn.");
        r.key("weatherFxAuto", FLAG, "false", CLIENT, false, "weatherFxAuto: while frames are limited by the graphics card, rain, snow and fog effects are drawn at half the screen size and stretched back (softer edges); full size again after 3 calm seconds. Off by default: it changes the picture.");
        r.key("puddleEarlyZ", FLAG, "false", CLIENT, false, "puddleEarlyZ: puddles take their depth from the vertex, so hidden wet ground is rejected before the costly shader; the look is the same.");
        r.key("fogEarlyZ", FLAG, "false", CLIENT, false, "fogEarlyZ: fog takes its depth from the vertex, so hidden fog is rejected before the costly shader; the look is the same.");
        r.key("treesInChunkTexture", FLAG, "false", CLIENT, false, "treesInChunkTexture: trees that are not fading or cut away are drawn into the chunk textures instead of every frame (the game's own tree bake, switched on).");
        r.key("driveTreeCutaway", FLAG, "true", CLIENT, true, "driveTreeCutaway: true is the game's rule (while driving every tree near the car turns see-through); false uses Build 42.20's rule while driving.");
        r.key("treeBakeMaxChunksPerSec", NUM, "0", CLIENT, false, "treeBakeMaxChunksPerSec: with treesInChunkTexture, while more new chunk textures than this arrive a second their trees stay per frame (0 = off).");
        r.key("edgeTestFast", FLAG, "false", CLIENT, false, "edgeTestFast: the wall, window and door \"is the way blocked\" test is written out directly; the same answers with less work per zombie.");
        r.key("translucentTilesInChunkTexture", FLAG, "false", CLIENT, false, "translucentTilesInChunkTexture: fences, railings, signs and wall decorations are drawn into the chunk textures instead of every frame.");
        r.key("glassTilesPerFrame", FLAG, "true", CLIENT, true, "glassTilesPerFrame: with translucentTilesInChunkTexture, glass tiles stay per frame so characters behind them stay visible.");
        r.key("translucentCharacterGate", FLAG, "false", CLIENT, false, "translucentCharacterGate: needs translucentTilesInChunkTexture. A see-through tile stays drawn each frame, as in the stock game, while a player or zombie stands behind it (on its square or up to two squares away from the camera), so what it hides stays right; every other see-through tile is drawn into the chunk picture. A walking zombie makes the pictures around it redraw, so this costs speed where many zombies stand near glass or curtains.");
        r.key("translucentLightsPerFrame", FLAG, "true", CLIENT, true, "translucentLightsPerFrame: with translucentTilesInChunkTexture, lit fixtures stay per frame (drawn in, they showed through floors).");
        r.key("bloodFadeFix", FLAG, "false", CLIENT, false, "bloodFadeFix: blood pushed out of a chunk's 1,000 splats disappears at the next redraw instead of fading over hundreds of redraws.");
        r.key("bakeMipLevels", NUM, "0", CLIENT, false, "bakeMipLevels: chunk textures keep only this many detail levels after a redraw (0 = all of them, the game's way; 3 keeps the full one and two smaller, enough for the widest zoom).");
        r.key("zoomEaseMs", NUM, "150", CLIENT, false, "zoomEaseMs: a mouse-wheel zoom takes this long on a smooth curve at any frame rate (0 = the game's fixed step per frame).");
        r.key("zoomEase", TEXT, "0.25,0.1,0.25,1.0", CLIENT, false, "zoomEase: the zoom curve as a cubic Bezier x1,y1,x2,y2 (CSS \"ease\"); only with zoomEaseMs.");
        r.key("bakeScheduler", FLAG, "false", CLIENT, false, "bakeScheduler: chunk texture redraws are spread over frames under the budgets below; a waiting texture keeps its last picture. New chunks and object changes never wait.");
        r.key("bakeFrameBudget", NUM, "8", CLIENT, false, "bakeFrameBudget: with bakeScheduler, the most redraws that may wait their turn in one frame (overdue ones always go).");
        r.key("bakeBudgetAdaptive", FLAG, "false", CLIENT, false, "bakeBudgetAdaptive: with bakeScheduler, the budget halves after a frame over 90 % of the frame cap's time and grows by one after four frames in a row under 60 %. The frame's time is the longer of the game thread's and the render thread's.");
        r.key("bakeArrivalQuota", NUM, "0", CLIENT, false, "bakeArrivalQuota: with bakeScheduler, how many never-drawn map levels are drawn for the first time per frame, lowest floor first (0 = no limit; 1 to 256). A waiting level is not shown yet, so new areas can appear a few frames late. All levels of a floor you move to are drawn at once.");
        r.key("bakeDeadlinePct", NUM, "0", CLIENT, false, "bakeDeadlinePct: with bakeScheduler and a frame cap, when the frame's work before the redraws already took more than this percent of the frame's time, only redraws that cannot wait are done (0 = off; 1 to 100).");
        r.key("bakeBudgetPriced", FLAG, "false", CLIENT, false, "bakeBudgetPriced: with bakeScheduler, once the graphics card's speed is measured, the redraws that can wait share a time budget (2 ms of graphics-card time a frame) priced by each map level's size, instead of a fixed number of redraws.");
        r.key("bakeBudgetFence", FLAG, "false", CLIENT, false, "bakeBudgetFence: with bakeBudgetAdaptive, the budget follows whether the graphics card finished the last frame's bakes before the next frame was shown, instead of frame times, so a slow game step does not lower it.");
        r.key("occlusionGrantedOnly", FLAG, "false", CLIENT, false, "occlusionGrantedOnly: with bakeScheduler, the hidden-behind-buildings check ignores textures that wait this frame. Forced off:\nit made chunks draw empty and flicker.");
        r.key("idleBakeBoost", FLAG, "false", CLIENT, false, "idleBakeBoost: while the player stands still and bakes wait, the frame's bake budget grows by a few pairs until the waits stop, the player acts, or 45 s pass (then a 30 s rest).");
        r.key("rebakeBudget", NUM, "4", CLIENT, false, "rebakeBudget: with bakeScheduler, cutaway, tree and redraw redraws a frame (0 = only bakeFrameBudget limits them).");
        r.key("rebakeMaxFrames", NUM, "3", CLIENT, false, "rebakeMaxFrames: with bakeScheduler, the longest a cutaway, tree or redraw redraw waits, in frames.");
        r.key("lightingRebakeBudget", NUM, "8", CLIENT, false, "lightingRebakeBudget: with bakeScheduler, light-only redraws a frame (0 = only bakeFrameBudget limits them).");
        r.key("lightingRebakeMaxFrames", NUM, "30", CLIENT, false, "lightingRebakeMaxFrames: with bakeScheduler, the longest a light-only or blood redraw waits, in frames.");
        r.key("lightingRebakeMs", NUM, "250", CLIENT, false, "lightingRebakeMs: with bakeScheduler, the shortest time between two light-only redraws of one texture (0 = no limit).");
        r.key("lightingStrongDelta", NUM, "6", CLIENT, false, "lightingStrongDelta: with bakeScheduler, a texture where a square's light moved this much (0-255) since it was drawn goes first, like a torch beam (0 = every light change).");
        r.key("lightingStrongBudget", NUM, "8", CLIENT, false, "lightingStrongBudget: with bakeScheduler, strong-light redraws a frame (0 = only bakeFrameBudget limits them).");
        r.key("lightingStrongFrameMs", NUM, "9", CLIENT, false, "lightingStrongFrameMs: with bakeScheduler, a frame step longer than this halves the next frame's strong-light redraws.");
        r.key("lightingGlobalDeltaPct", NUM, "2", CLIENT, false, "lightingGlobalDeltaPct: with bakeScheduler, a light change across most of the screen above this % (a flash, a fast dusk) is spread like a slow one (0 = off).");
        r.key("bloodRebakeCoalesceMs", NUM, "250", CLIENT, false, "bloodRebakeCoalesceMs: alias of hordeBlood (the crowd engine's blood batching). Set explicitly to arm or disarm hordeBlood instead of its default. Was: with bakeScheduler, a texture whose only change is new blood waits this long so several splats share one redraw (0 = at once).");
        r.key("zeroFacingFix", FLAG, "false", CLIENT, false, "zeroFacingFix: a character asked to face a zero-length direction keeps its facing instead of the game stopping with \"Forward Direction cannot be zero length vector\".");
        r.key("zombieSight", FLAG, "false", CLIENT, false, "zombieSight: a zombie that stands in the open on a tile the game marks unseen, beside a tile you see, is still shown.");
        r.key("numberZombiesBlended", NUM, "0", CLIENT, false, "numberZombiesBlended: how many of the most relevant zombies get blended animations (0 = the game's 20; 1 to 64). Fewer looks stiffer and costs less.");
        r.key("zombieLodFixed3d", NUM, "0", CLIENT, false, "zombieLodFixed3d: changes the simulation. At most this many zombies are drawn as 3D models, the rest as flat sprites that update less often, as the game does past 510 (0 = the game's 510; 50 to 510).");
        r.key("zombieModelAddBudgetUs", NUM, "0", CLIENT, false, "zombieModelAddBudgetUs: changes the simulation for a few frames. Microseconds a frame for zombies getting their 3D model; past it they stay sprites a frame longer (0 = no limit, as the game).");
        r.key("zombieSimLodTiles", NUM, "0", CLIENT, false, "zombieSimLodTiles: changes the simulation. Zombies and animals farther than this many tiles from every player update less often, one step more than the game's 30/60/80 (0 = off).");
        r.key("zombieSimLodSteps", NUM, "1", CLIENT, false, "zombieSimLodSteps: with zombieSimLodTiles, how many extra steps, each at twice the previous distance (1 to 3).");
        r.key("playerLosFast", FLAG, "true", CLIENT, false, "playerLosFast: the player's sight pass checks \"seen this one before\" with a set instead of searching a list; the same answers.");
        r.key("zombieCullSortFast", FLAG, "true", CLIENT, false, "zombieCullSortFast: the sort that picks which zombies get 3D models works each zombie's score out once and orders only the 510 that can get one; the same 510 in the same order.");
        r.key("stateMachineNoIter", FLAG, "false", CLIENT, false, "stateMachineNoIter: the lowest update level a zombie\'s states allow is found by walking them by index, without an iterator object for every zombie every frame. Needs a restart.");
        r.key("luaListenerGate", FLAG, "false", CLIENT, false, "luaListenerGate: a Lua event with no listener returns before its arguments are packed, and during parallel entity updates before it is recorded. Needs a restart.");
        r.key("luaFrameKeep", FLAG, "false", CLIENT, false, "luaFrameKeep: when a Lua function returns, the interpreter no longer clears the finished call's slot; the slot is overwritten on the next call anyway. About 15 % less time per Lua-to-Lua call in the offline benchmark. Needs a restart.");
        r.key("luaLoadPrefilter", FLAG, "false", CLIENT, false, "luaLoadPrefilter: an event handler that takes a map square is not called on a square like one it was seen to do nothing on, while everything it read is unchanged. 1 skip in 64 runs anyway. Needs a restart.");
        r.key("devLuaLoadCheck", FLAG, "false", CLIENT, false, "devLuaLoadCheck: with luaLoadPrefilter, every handler still runs; a call that would have been skipped and had an effect is logged. Needs a restart.");
        r.key("statsNoBox", FLAG, "false", CLIENT, false, "statsNoBox: character stat reads skip a throwaway object per read; the same values.");
        r.key("zombieFovAwareness", FLAG, "false", CLIENT, false, "zombieFovAwareness: a zombie's sight test rejects targets outside a 90 degree cone around its facing. Changes which zombies notice the player, so it is off by default.");
        r.key("zombieVocalSet", FLAG, "true", CLIENT, false, "zombieVocalSet: the vocal manager tracks its emitters in a working set and updates only those, not the whole list.");
        r.key("indexedHotLoops", FLAG, "false", CLIENT, false, "indexedHotLoops: the named hot loops (a state machine's update tier, meta-chunk zone lookups, stencil square tests) iterate arrays and lists with an index instead of a stream or iterator. The same answers, no throwaway objects.");
        r.key("modReadAhead", FLAG, "false", CLIENT, false, "modReadAhead: while the join scans the mods, spare daemon threads read (and discard) the four media subtrees the animation checksum and script load will read, so the OS file cache is warm when the game reads them for real. Stops at 1.5 GB read.");
        r.key("modFloorPackCompress", FLAG, "false", CLIENT, false, "modFloorPackCompress: with the texture-compression option on, mod floor packs (.floor) keep their compression bit (they upload BC3, not raw RGBA; texCompress does the encoding). Boot time rises while the pages compress.");
        r.key("windowPump", FLAG, "false", CLIENT, false, "windowPump: Windows only. While the game thread holds a frame for 300 ms during the join, a background thread pumps the window's message queue so the window does not turn 'Not Responding'; it ignores close requests during the hold and stops after 6 minutes. Windows untested. Linux and macOS do nothing.");
        r.key("entityTiming", FLAG, "false", CLIENT, false, "entityTiming: diagnostic; once a minute, the time per frame of the zombie update phases goes to the console (and entity.out with frameLog).");
        r.key("frameThreads", NUM, "2", CLIENT, false, "frameThreads: width of PZ Butter's frame worker pool for parallel frame passes (0 or 1 = no pool; auto-off below 6 logical cores). Needs luaWorkerGate and one restart after it changes. Max 32.");
        r.key("animBonesParallel", FLAG, "false", CLIENT, false, "animBonesParallel: the zombies' bone math runs on PZ Butter's frame workers at the end of the post-update loop. Needs luaWorkerGate, frameThreads of 2 or more, and a restart.");
        r.key("devCensus", FLAG, "false", CLIENT, false, "devCensus: diagnostic for the zombie-update work; counts, in play, which game calls a calm zombie's update reaches (Zomboid/pzbutter/census.out once a minute). Needs the preload (one restart). Off by default.");
        r.key("zombieAnimDistantSkip", FLAG, "false", CLIENT, false, "zombieAnimDistantSkip: zombies farther than zombieAnimDistantTiles from every player refill their bone matrices on one of every zombieAnimDistantEvery of their own updates (staggered); movement, events and the animation clock stay stock. A busy zombie (fighting, aimed at, holding or carrying items, its model new) always refills. Changes what you see. Off until the in-game check.");
        r.key("zombieAnimDistantTiles", NUM, "50", CLIENT, false, "");
        r.key("zombieAnimDistantEvery", NUM, "4", CLIENT, false, "");
        r.key("zombieBoneSkipOffscreen", FLAG, "false", CLIENT, false, "zombieBoneSkipOffscreen: with one local player (split screen: off), zombies off screen refill their bone matrices on one of every zombieBoneSkipOffscreenEvery of their own updates; rules as zombieAnimDistantSkip. Off until the in-game check.");
        r.key("zombieBoneSkipOffscreenEvery", NUM, "8", CLIENT, false, "");
        r.key("devMark", FLAG, "false", CLIENT, false, "devMark: a key writes window marks to Zomboid/pzbutter/marks.out (next to frames.out).");
        r.key("devMarkKey", TEXT, "F9", CLIENT, false, "devMarkKey: the key name (resolved with org.lwjglx.input.Keyboard.getKeyIndex).");
        r.key("spikeContext", FLAG, "false", CLIENT, false, "spikeContext: diagnostic for the frame log. Each frame over spikeThresholdMs is classified by what the player was doing\nand appended to Zomboid/pzbutter/spikes.out; once a minute the counts go to the console.");
        r.key("spikeThresholdMs", NUM, "50", CLIENT, false, "spikeThresholdMs: with spikeContext, a frame longer than this many ms is a spike (default 50).");
        r.key("spikeContextWindowMs", NUM, "750", CLIENT, false, "spikeContextWindowMs: with spikeContext, a chunk load or a context menu this many ms before a spike names it (default 750).");
        r.key("spikeSpans", FLAG, "false", CLIENT, false, "spikeSpans: diagnostic. Named time spans are collected for each frame so a spike names its top three causes; needs a restart while the game runs. Off by default.");
        r.key("stallCapture", FLAG, "false", CLIENT, false, "stallCapture: diagnostic. A rolling JFR recording keeps the last 45 s of stacks, so a stall of a second or more dumps a profile to Zomboid/pzbutter/stall (stall-0..3.jfr). Off by default.");
        r.key("hitchSampler", FLAG, "false", CLIENT, false, "hitchSampler: diagnostic for the frame log. A watchdog outside the frame samples the game and render threads while a\nframe runs far past its recent median, and writes one line per hitch to Zomboid/pzbutter/hitches.out.");
        r.key("bootSampler", FLAG, "false", CLIENT, false, "bootSampler: diagnostic. From premain until the world's first frame (at most 900 s), the main thread's stack is read every 50 ms and written to\nZomboid/pzbutter/bootstacks.out.");
        r.key("zbScanCache", FLAG, "false", CLIENT, false, "zbScanCache: IGNORED, the row cannot be turned on (a hit crashes the boot on the full list, see SETTINGS.md). ZombieBuddy's per-mod class scans are kept on disk, keyed by the SHA-256 of the scanned jars, the package and ZombieBuddy's own jar.\nA hit loads the same classes by name in the same order and repeats the same Lua exposures. Signature checks are untouched.");
        r.key("zbsFetchParallel", FLAG, "false", CLIENT, false, "zbsFetchParallel: RETIRED 2026-12-14, never on (the key stays so old files still load). The parallel prefetch of the Java-mod authors' signature keys drew Steam HTTP 429: jars failed verification, ZombieBuddy showed its approval dialog and the menu was never reached. ZombieBuddy's own one-at-a-time fetch is used.");
        r.key("zbRetransformBatch", FLAG, "true", CLIENT, false, "zbRetransformBatch: while ZombieBuddy loads Java mods, their requests to re-patch already loaded game classes are collected and done in one go at the end, instead of one stop-the-world pause per mod and class. Same patches, same final classes.");
        r.key("zbsKeyCacheHours", NUM, "0", CLIENT, false, "zbsKeyCacheHours: keeps the signature keys an author's Steam page listed for this many hours (at most 6; 0 = off).\nEvery jar's signature is still checked at every start; only the page download is skipped. A key an author removes stays trusted for at most this long.");
        r.key("netStats", FLAG, "false", CLIENT, false, "netStats: diagnostic. Per-packet-type counts and bytes once a second in Zomboid/pzbutter/net.out (client) or net-server.out (server).");
        r.key("stallProbe", FLAG, "false", CLIENT, false, "stallProbe: diagnostic. A sleeper outside the game threads writes Zomboid/pzbutter/stalls.out when a 2 ms sleep returns\n50 ms or more late, with safepoint, GC and page-fault deltas.");
        r.key("devAutoContinue", FLAG, "false", CLIENT, false, "devAutoContinue: on the main menu, press Continue once per process.");
        r.key("devBakeRecordCheck", FLAG, "false", CLIENT, false, "devBakeRecordCheck: dev check for the per-thread draw recorder. Runs recorded draw units serially both ways (straight, and recorded then spliced in stock order) and logs how many draws differ. Needs a caller that supplies units; off by default.");
        r.key("devTileStartCount", FLAG, "false", CLIENT, false, "devTileStartCount: diagnostic, changes nothing: counts the per-tile depth shader starts of the tile draws (IsoSprite.startTileDepthShader and startTileDepthShader2) and logs the totals once a minute, to size what tileVertexDepth would save (F12).");
        r.key("devScene", TEXT, "off", CLIENT, false, "devScene: off | stand | walk | drive | ui | map. stand keeps the clock only; ui cycles inventory, crafting, character info and a context menu every 5 s; map opens the world map and pans and zooms it.");
        r.key("devSceneSettle", TEXT, "fixed", CLIENT, false, "devSceneSettle: fixed | auto. auto starts the scene when the frame time is stable and chunks have loaded, with a 60 s timeout (needs devScene).");
        r.key("devSceneSettleSec", NUM, "20", CLIENT, false, "devSceneSettleSec: seconds after world ready before scene.start (needs devScene).");
        r.key("devSceneShotFrame", NUM, "0", CLIENT, false, "devSceneShotFrame: with devSceneShotName, takes the still at this frame of the scene window instead of half way through its time, so two launches show the same game moment (a pixel gate that wall-clock timing cannot give). 0: by time.");
        r.key("devSceneShotName", TEXT, "", CLIENT, false, "devSceneShotName: with devScene=stand, saves one still of the finished frame as Zomboid/Screenshots/<name>.png half way through the scene window, camera and zoom as they are (a pixel gate for render features: stock against feature on, fixed devHour and devWeather, a save with no zombies near). Empty: no still.");
        r.key("devSceneShot", FLAG, "false", CLIENT, false, "devSceneShot: diagnostic for the drive scene: zooms the camera all the way out and takes the game's own full screenshot (Zomboid/Screenshots) when the car is not moving and once a minute while driving (needs devScene with the drive scene). Default off.");
        r.key("devShaderCompileTime", FLAG, "false", CLIENT, false, "devShaderCompileTime: diagnostic, changes nothing: adds up the time of every glCompileShader and glLinkProgram call (game and mods, every thread) and logs the totals every 20 s, to size a compiled-shader cache. Default off.");
        r.key("devLootTiming", FLAG, "false", CLIENT, false, "devLootTiming: diagnostic (C-272, SPEC 6.5 lootTiming): once a minute, one log line with the count and time of a chunk join (doLoadGridsquare), of each square in it (loadGridSquareIfNeeded: its container rolls and its LoadGridsquare Lua event), of the container rolls alone (fillContainer) and of building stories (ChunkLoaded). The rows nest, so they overlap. It decides whether lootDefer is worth building. Nothing changes in the game.");
        r.key("lootDefer", FLAG, "false", CLIENT, false, "lootDefer: a joined chunk's container loot is rolled from the spare time of later frames instead of all at the join, for containers far from every local player. Containers near a player, and everything on a server or a multiplayer client, roll at the join as stock. A far container that a player comes near rolls at once. Changes when loot appears (the same rolls, later, so the random numbers fall in a different order): a simulation change, off by default. devLootTiming shows what the join spends on loot.");
        r.key("lootDeferNear", NUM, "40", CLIENT, false, "lootDeferNear: containers within this many tiles of a local player always roll at the chunk join, and a deferred container that comes this close rolls at once. Needs lootDefer.");
        r.key("devRunCount", FLAG, "false", CLIENT, false, "devRunCount: diagnostic, changes nothing: counts the SpriteRenderer's quads and state runs (GL draw calls) and how many runs start only because a quad has a different Texture object although it is on the same GL texture, logged once a minute (sizes spriteRunMerge, C-216). Default off.");
        r.key("devSpriteNullGuard", FLAG, "false", CLIENT, false, "devSpriteNullGuard: diagnostic (C-242): logs the first null entry of a sprite state's post-render list with its neighbours and drops nulls, so the frame stops repeating its NullPointerException.");
        r.key("devHordeInstanceDump", FLAG, "false", CLIENT, false, "devHordeInstanceDump: diagnostic (C-200) with hordeBatch lifted by -Dpzbutter.devAllowUnsafe=hordeBatch: counts the queued zombie draws whose model transform is not the identity and those with more than 60 bones (the instanced shader reads MatrixPalette[60] in world space and ignores the transform), logs the first three non-identity transforms, and one summary line per scene end.");
        r.key("devInvokeQueueStats", FLAG, "false", CLIENT, false, "devInvokeQueueStats: diagnostic (C-271): at the start of every flush of the main-thread and render-thread invoke queues it counts the length of the incoming queue, and logs one line at the end of a scene run (flushes, non-empty, max, mean, how many were 32 or more). It sizes invokeQueueFrontPop before that is built. Nothing changes in the game.");
        r.key("devLuaTickSplit", FLAG, "false", CLIENT, false, "devLuaTickSplit: diagnostic, changes nothing: per Lua event, how many handler calls ran, how many LuaBudget had already skipped and how many luaTick skipped, logged every 600 frames (splits the owner of the luaTickHz result).");
        r.key("devLuaZombieSplit", FLAG, "false", CLIENT, false, "devLuaZombieSplit: diagnostic, changes nothing: times luaZombieLod's per-call gate (calls, calls it skipped, nanoseconds spent in it) and counts the model-add price clocks of zombieLodPriced, reported on the work: line at exit (splits the owner of the luaZombieLod and zombieLodPriced results).");
        r.key("devVisCount", FLAG, "false", CLIENT, false, "devVisCount: diagnostic, changes nothing: counts the zombie sight test's neighbour-tile lookups and how many repeat a tile already looked up in the same frame, logged once a minute (sizes a per-frame cache, C-237). Default off.");
        r.key("devImmersiveProbe", FLAG, "false", CLIENT, false, "devImmersiveProbe: diagnostic, changes nothing: with Viewpoint Immersive Weathers loaded, logs every 10 s how many car rigs there are, how many are awake (with and without a driver), how often a rig's idle timer was reset and an estimate of the solver substeps per frame (C-372, F-019).");
        r.key("devVisCache", FLAG, "false", CLIENT, false, "devVisCache: A/B switch for a per-frame answer table in the zombie sight test (C-237 step 2): a tile asked twice in one frame reuses the game's first answer. Default off until the S6 pair shows a gain.");
        r.key("devSceneSec", NUM, "60", CLIENT, false, "devSceneSec: seconds from scene.start to scene.end (needs devScene).");
        r.key("devZoom", TEXT, "", CLIENT, false, "devZoom: with devScene, hold local player 0's camera zoom at max (the farthest the game allows) or at a zoom level, clamped to the game's range, once the settle starts (C-371). Empty: the player's own zoom. For measuring far-zoom parts (cutawayRadius, bakeMipLevels).");
        r.key("devSceneQuit", FLAG, "false", CLIENT, false, "devSceneQuit: quit to desktop 3 s after scene.end (needs devScene).");
        r.key("devNewSave", TEXT, "", CLIENT, false, "devNewSave: with devAutoContinue, create a new Sandbox world with this name on the active mod list instead of\n  pressing Continue (default sandbox settings, unemployed, no traits). Used by tools/newsave.sh.");
        r.key("devNewSaveAt", TEXT, "13652,3136,0", CLIENT, false, "devNewSaveAt: where the new world's player starts, x,y,z in squares.");
        r.key("devJoin", TEXT, "", CLIENT, false, "devJoin: with devAutoContinue, join a server (host:port:user:password) from the main menu instead of pressing Continue,\n  and create a character if the account has none. Used by tools/mp.sh.");
        r.key("devPopulation", NUM, "0", CLIENT, false, "devPopulation: zombies spawned once at settle start (needs devScene).");
        r.key("devRoute", TEXT, "", CLIENT, false, "devRoute: square offsets for devScene=walk, \"dx,dy;dx,dy;...\" (default empty = stand) (needs devScene).");
        r.key("devDriveCar", TEXT, "Base.CarNormal", CLIENT, false, "devDriveCar: vehicle script name for devScene=drive.");
        r.key("devDriveKmh", NUM, "60", CLIENT, false, "devDriveKmh: target speed for devScene=drive.");
        r.key("devWeather", TEXT, "off", CLIENT, false, "devWeather: weather applied once at settle start (off = nothing; storm = the game's own debug storm trigger; fog = fog intensity held at 1; puddles = puddle size and wet ground held at 1, so puddles form at once) (needs devScene).");
        r.key("devHour", TEXT, "-1", CLIENT, false, "devHour: hour of day set once at settle start (-1 = leave it; 0-23; anything else is ignored) (needs devScene).");
        r.key("vboBatchKb", NUM, "0", CLIENT, false, "vboBatchKb: batch size in KB of the drawer for lines, shapes, the map, fog and rain (0 = the game's 4; 8 to 1792).");
        r.key("vboSizeClasses", TEXT, "orphan", CLIENT, false, "vboSizeClasses: that drawer's uploads go into storage of a few fixed sizes, orphan or subdata, instead of new storage of the exact size each time (off = the game's way). orphan in a 12-minute zombie horde: median frame 1.4 % and 2.4 % shorter, slowest 1 % of frames 4.2 % and 0.8 % shorter (two launches each, 2026-12-17/18).");
        r.key("vboSizeClassMinKb", NUM, "64", CLIENT, false, "vboSizeClassMinKb: with vboSizeClasses, the smallest storage size in KB (4 to 4096, rounded down to a power of two).");
        r.key("smartTextureRelease", FLAG, "false", CLIENT, false, "smartTextureRelease: a character's or item's old combined texture goes back to the pool when it is rebuilt, instead of staying in video memory until the model is removed.");
        r.key("bakeNoSync", FLAG, "false", CLIENT, false, "bakeNoSync: texture and framebuffer names come from a pool; framebuffer checks, uniform locations and the current shader are answered without asking the driver.");
        r.key("bakeNoSyncCheck", FLAG, "false", CLIENT, false, "bakeNoSyncCheck: diagnostic for bakeNoSync; every 256th answer is checked against the driver and mismatches go to the console.");
        r.key("bakeNoSyncState", FLAG, "false", CLIENT, false, "bakeNoSyncState: needs bakeNoSync; the viewport and the framebuffer bindings are answered from a record of what the game last set, instead of asking the driver.");
        r.key("spriteDrawReuse", FLAG, "false", CLIENT, false, "spriteDrawReuse: the render state keeps the sprite draw objects it releases, so the next sprites reuse them instead of allocating. The reused objects carry their fields from the last use; test it in game before enabling.");
        r.key("fboChunkMisc", FLAG, "false", CLIENT, false, "fboChunkMisc: contains checks on the square's object lists scan without a callback per element.");
        r.key("lightVisionOnce", FLAG, "false", CLIENT, false, "lightVisionOnce: the lighting pass asks every square's line-of-sight answer once per chunk update instead of asking the same squares and directions again through each diagonal check.");
        r.key("bakeBudgetGpu", FLAG, "false", CLIENT, false, "bakeBudgetGpu: with bakeBudgetAdaptive, the bake budget also counts the GPU's time for the frame (GPU timestamps read three frames later, never waited for).");
        r.key("gpuStats", FLAG, "false", CLIENT, false, "gpuStats: diagnostic; once a minute, what the sprite buffer and GPU keys did goes to the console (and gpu.out with frameLog).");
        r.key("glCounters", FLAG, "false", CLIENT, false, "glCounters: counts GL calls per frame for the minute line; a diagnostic.");
        r.key("patchTable", FLAG, "false", BOTH, false, "patchTable: print one line per PZ Butter patch target at startup (class.method, mode, owner keys, on/off/yielded/foreign); a diagnostic.");
        r.key("gcPauseStream", FLAG, "false", CLIENT, false, "gcPauseStream: prints a line for every garbage collector pause of 25 ms or more (JFR stream, needs jdk.jfr in the runtime); a diagnostic.");
        r.key("telemetryLevel", TEXT, "off", CLIENT, false, "telemetryLevel: once a minute one console line (and telemetry.csv) says whether the game is CPU- or GPU-bound, what each thread allocated, what the GC did and the host memory. off, light, full or deep; light and above switch glCounters on. A diagnostic.");
        r.key("inputLatch", FLAG, "true", CLIENT, false, "inputLatch: a fresh input poll when the frame starts.");
        r.key("keyboardFresh", FLAG, "true", CLIENT, false, "keyboardFresh: the keyboard is read from the poll this frame swapped in.");
        r.key("frameStartGate", FLAG, "false", CLIENT, false, "frameStartGate: wait for the render thread before reading input.");
        r.key("cursorLatch", FLAG, "false", CLIENT, false, "cursorLatch: the cursor is moved to the newest pointer position just before the frame is drawn.");
        r.key("aimHoldMs", NUM, "150", CLIENT, false, "aimHoldMs: right-button hold before aiming starts.");
        r.key("skipIdChecks", FLAG, "false", CLIENT, false, "skipIdChecks: the building and room ID consistency walks on every continued save run only in debug (they only report mismatches to the debug log).");
        r.key("vboQuadFast", FLAG, "false", CLIENT, false, "vboQuadFast: the game's four-corner shapes (rain, effects) are written to the vertex buffer in one go, with the same bytes. Needs a restart.");
        r.key("noLoadFade", FLAG, "false", CLIENT, false, "noLoadFade: no 350 ms fade to black between the finished load and the first game frame (not on the first new game of a session).");
        r.key("shaderCache", FLAG, "false", CLIENT, false, "shaderCache: a model whose shader is already built takes it without a render-thread round trip.");
        r.key("shaderBinaryCache", FLAG, "true", CLIENT, false, "shaderBinaryCache: the game's and the mods' linked shader programs are kept as the graphics driver's own binaries in Zomboid/cache/pzbutter-shaders and loaded in place of the compile and link on the next start (Viewpoint keeps its own the same way). A new driver, a changed shader or any refusal compiles as normal. With the cache filled, menu to world took 7.2 % and 3.5 % less time (50.5 vs 54.4 s, 49.3 vs 51.1 s, Viewpoint list); the first start, which fills it, showed no stall (longest frame 5.7 s vs 6.2 s off).");
        r.key("lotReadFast", FLAG, "false", CLIENT, false, "lotReadFast: lot files' integers are read from the file buffer already in memory; same values, fewer calls.");
        r.key("qualityGovernor", FLAG, "true", CLIENT, false, "qualityGovernor: lowers blood decals, puddles, skybox and reflections in steps while the frame rate is under qualityTargetFps, and restores your settings afterwards (see qualityMayLower).");
        r.key("modDamnlib", FLAG, "true", BOTH, false, "modDamnlib: patch for DAMN Lib: runs while that mod is enabled. Set -modDamnlib in overrides to turn it off.");
        r.key("modKi5", FLAG, "true", CLIENT, false, "modKi5: patch for KI5's vehicle mods: runs while that mod is enabled. Set -modKi5 in overrides to turn it off.");
        r.key("modTsarslib", FLAG, "false", CLIENT, false, "modTsarslib: patch for Tsar's Common Library: held (no measured gain yet, refinery round first); runs while that mod is enabled once on. Set +modTsarslib in overrides to turn it on.");
        r.key("modConvenienceDoorLocks", FLAG, "true", CLIENT, false, "modConvenienceDoorLocks: patch for ConvenienceDoorLocks: runs while that mod is enabled. Set -modConvenienceDoorLocks in overrides to turn it off.");
        r.key("modSMBQOL", FLAG, "true", CLIENT, false, "modSMBQOL: patch for SMBQOL: runs while that mod is enabled. Set -modSMBQOL in overrides to turn it off.");
        r.key("modHNB", FLAG, "true", CLIENT, false, "modHNB: patch for Hotsco's New Body: runs while that mod is enabled. It calls the head/chest appearance refresh of each zombie once in 6 updates; the mod's own per-zombie timer (1 s / 2 s) decides when work happens, so fewer calls between timer ends change nothing. Set -modHNB in overrides to turn it off.");
        r.key("modConvenienceLargeGates", FLAG, "true", CLIENT, false, "modConvenienceLargeGates: patch for ConvenienceLargeGates: runs while that mod is enabled. Set -modConvenienceLargeGates in overrides to turn it off.");
        r.key("modBetterGeneratorInfo", FLAG, "true", CLIENT, false, "modBetterGeneratorInfo: patch for BetterGeneratorInfo: runs while that mod is enabled. Set -modBetterGeneratorInfo in overrides to turn it off.");
        r.key("modLiveWater", FLAG, "true", CLIENT, false, "modLiveWater: patch for LiveWater: runs while that mod is enabled. Set -modLiveWater in overrides to turn it off.");
        r.key("modViewpointVisibleLoot", FLAG, "true", CLIENT, false, "modViewpointVisibleLoot: patch for ViewpointVisibleLoot: runs while that mod is enabled. Set -modViewpointVisibleLoot in overrides to turn it off.");
        r.key("modFittedBarricades", FLAG, "true", CLIENT, false, "modFittedBarricades: patch for FittedBarricades: runs while that mod is enabled. Set -modFittedBarricades in overrides to turn it off.");
        r.key("modFletcher", FLAG, "true", CLIENT, false, "modFletcher: patch for Fletcher: runs while that mod is enabled. Set -modFletcher in overrides to turn it off.");
        r.key("modHorseMod", FLAG, "true", CLIENT, false, "modHorseMod: patch for HorseMod: runs while that mod is enabled. Set -modHorseMod in overrides to turn it off.");
        r.key("modLegendaryUtilityLoot", FLAG, "true", CLIENT, false, "modLegendaryUtilityLoot: patch for LegendaryUtilityLoot: runs while that mod is enabled. Set -modLegendaryUtilityLoot in overrides to turn it off.");
        r.key("modRepairableWindows", FLAG, "true", BOTH, false, "modRepairableWindows: patch for RepairableWindows: runs while that mod is enabled. Set -modRepairableWindows in overrides to turn it off.");
        r.key("modSMBSteps", FLAG, "true", CLIENT, false, "modSMBSteps: patch for SMBSteps: runs while that mod is enabled. Set -modSMBSteps in overrides to turn it off.");
        r.key("modConvenienceStructureHealth", FLAG, "true", CLIENT, false, "modConvenienceStructureHealth: patch for ConvenienceStructureHealth: runs while that mod is enabled. Set -modConvenienceStructureHealth in overrides to turn it off.");
        r.key("modMoodleQuarters", FLAG, "true", CLIENT, false, "modMoodleQuarters: patch for MoodleQuarters: runs while that mod is enabled. Set -modMoodleQuarters in overrides to turn it off.");
        r.key("modNeatUIGameOptions", FLAG, "true", CLIENT, false, "modNeatUIGameOptions: patch for NeatUIGameOptions: runs while that mod is enabled. Set -modNeatUIGameOptions in overrides to turn it off.");
        r.key("modProjectFullHD", FLAG, "true", BOTH, false, "modProjectFullHD: patch for ProjectFullHD: runs while that mod is enabled. Set -modProjectFullHD in overrides to turn it off.");
        r.key("modProjectViewpointQOL", FLAG, "true", CLIENT, false, "modProjectViewpointQOL: patch for ProjectViewpointQOL: runs while that mod is enabled. Set -modProjectViewpointQOL in overrides to turn it off.");
        r.key("modVFE", FLAG, "true", BOTH, false, "modVFE: patch for VFE: runs while that mod is enabled. Set -modVFE in overrides to turn it off.");
        r.key("modProjectReflectionsRefresh", FLAG, "false", CLIENT, false, "modProjectReflectionsRefresh: patch for Project Reflections V2: redraws distant reflections at most every second frame. Changes the picture, so it is held until checked by eye. Set +modProjectReflectionsRefresh in overrides to turn it on.");
        r.key("modProjectReflectionsBack", FLAG, "false", CLIENT, false, "modProjectReflectionsBack: patch for Project Reflections V2: draws one surround cube face per frame. Changes the picture, so it is held until checked by eye. Set +modProjectReflectionsBack in overrides to turn it on.");
        r.key("modRevival", FLAG, "true", CLIENT, false, "modRevival: patch for Revival: runs while that mod is enabled. Set -modRevival in overrides to turn it off.");
        r.key("modGradualStress", FLAG, "true", CLIENT, false, "modGradualStress: patch for GradualStress: runs while that mod is enabled. Set -modGradualStress in overrides to turn it off.");
        r.key("modViewpointPhysicsProps", FLAG, "true", CLIENT, false, "modViewpointPhysicsProps: patch for ViewpointPhysicsProps: runs while that mod is enabled. Set -modViewpointPhysicsProps in overrides to turn it off.");
        r.key("modViewpointVehicleHandling", FLAG, "true", CLIENT, false, "modViewpointVehicleHandling: patch for ViewpointVehicleHandling: runs while that mod is enabled. Set -modViewpointVehicleHandling in overrides to turn it off.");
        r.key("modViewpointAtmospherics", FLAG, "false", BOTH, false, "modViewpointAtmospherics: patch for ViewpointAtmospherics: held (no measured gain yet, refinery round first); runs while that mod is enabled once on. Set +modViewpointAtmospherics in overrides to turn it on.");
        r.key("modXensEnhancedGUIViewpoint", FLAG, "false", CLIENT, false, "modXensEnhancedGUIViewpoint: patch for XensEnhancedGUIViewpoint: held (no measured gain yet, refinery round first); runs while that mod is enabled once on. Set +modXensEnhancedGUIViewpoint in overrides to turn it on.");
        r.key("modKJEveryWall3D", FLAG, "true", CLIENT, false, "modKJEveryWall3D: patch for KJ Every Wall 3D: runs while that mod is enabled. Set -modKJEveryWall3D in overrides to turn it off.");
        r.key("modShelfContents3D", FLAG, "true", CLIENT, false, "modShelfContents3D: patch for ShelfContents3D: runs while that mod is enabled. Set -modShelfContents3D in overrides to turn it off.");
        r.key("modViewpoint", FLAG, "true", CLIENT, false, "modViewpoint: patch for Viewpoint: runs while that mod is enabled. Set -modViewpoint in overrides to turn it off.");
        r.key("modSizeMatter", FLAG, "true", BOTH, false, "modSizeMatter: patch for Size Matters: runs while that mod is enabled. Set -modSizeMatter in overrides to turn it off.");
        r.key("qualityMayLower", FLAG, "true", CLIENT, false, "qualityMayLower: the quality governor may lower blood decals, puddles, skybox and reflections while the frame rate is under target; off keeps every step at your settings (the other governors are unaffected).");
        r.key("pressureLadder", FLAG, "true", CLIENT, false, "pressureLadder: with qualityGovernor, the governors step in one order, cheapest visible loss first: the GPU clock level (gpuPstate) steps up only once the quality tiers are at their last; back up in reverse. Each keeps its own measurements.");
        r.key("qualityTargetFps", NUM, "60", CLIENT, false, "qualityTargetFps: the frame rate the quality governor aims for, 30-144; the display's refresh rate and the game's cap lower it.");
        r.key("qualityScaleBlood", FLAG, "true", CLIENT, false, "qualityScaleBlood: the governor also reduces blood decals with the frame rate; off leaves them at your setting.");
        r.key("nullModelGuard", FLAG, "true", CLIENT, false, "nullModelGuard: a model slot whose model is not loaded yet (a freshly spawned NPC) is skipped for one pass instead of stopping the render loop and killing the character's 3D view for the session.");
        r.key("doorToggleNpeGuard", FLAG, "true", CLIENT, false, "doorToggleNpeGuard: a zombie toggling a door no longer throws in the music-intensity call that ends ToggleDoorActual; the toggle and its sync already happened.");
        r.key("loaderCpuFixes", FLAG, "true", BOTH, false, "loaderCpuFixes: vehicle zones are de-duplicated in one pass (debug string built only when vehicle debug is on), and the load waits for the world streamer in 2 ms steps instead of 100 ms.");
        r.key("scriptParserFast", FLAG, "true", BOTH, false, "scriptParserFast: large script texts have their comments stripped in one pass, with the same result.");
        r.key("textureBufferMb", NUM, "-1", CLIENT, false, "textureBufferMb: during the world load, decoded texture data that may wait for upload before decoders pause, in MB (0 = stock 50; -1 = Lugli's measured rule: heap below 4 GB / 4, else / 2, 64-2048 MB).");
        r.key("fileThreads", NUM, "-1", CLIENT, false, "fileThreads: width of the file thread pool (0 = stock 2-4; -1 = Lugli's rule: 0 when cores < 6, else cores minus 2, 5-12; raised only, not reverted after the load).");
        r.key("fileInflight", NUM, "-1", CLIENT, false, "fileInflight: during the world load, file tasks in flight at once (0 = stock 16; -1 = 64 where fileThreads auto widens the pool, else stock; needs the preload start).");
        r.key("modWatchAsync", FLAG, "true", BOTH, false, "modWatchAsync: mod media folders are watched from a background thread; the game thread no longer walks them at boot.");
        r.key("texCompress", FLAG, "true", CLIENT, false, "texCompress: textures are BC3-encoded on the file pool instead of compressed on the render thread. Acts only with the game's texture compression on, where the driver compresses to S3TC itself. Needs one restart after a change.");
        r.key("ecsLookupFast", FLAG, "false", CLIENT, false, "ecsLookupFast: each character keeps its state machine component in a field, component lookups for a fixed class find its slot once, and the component class lookup is remembered per class. Needs a restart.");
        r.key("profilerThreadMemo", FLAG, "false", CLIENT, false, "profilerThreadMemo: the game thread's profiler instance is remembered instead of looked up per call. Needs a restart.");
        r.key("puddleDepthFast", FLAG, "true", CLIENT, false, "puddleDepthFast: puddle vertices get their depth from plain arithmetic instead of up to eight thread-local lookups per square; the same values. Needs a restart.");
        r.key("squareDefer", FLAG, "true", BOTH, false, "squareDefer: other mods' chunk and square handlers run a little later, nearest chunk first, under a small per-frame budget, so a fast drive does not turn a run of fresh chunks into one long tick.");
        r.key("squareDeferOnFoot", FLAG, "true", BOTH, false, "squareDeferOnFoot: also defer the handlers while on foot. Off runs them as they arrive when the player is not driving.");
        r.key("squareDeferTiming", FLAG, "false", BOTH, false, "squareDeferTiming: a line a minute with the deferred squares, the drain and the stalls.");
        r.key("sleepCheckMemo", FLAG, "false", CLIENT, false, "sleepCheckMemo: \"all players asleep\" is worked out once per frame. Needs a restart.");
        r.key("gloveBoxFix", FLAG, "false", CLIENT, false, "gloveBoxFix: a vehicle whose GloveBox part has no item container no longer throws when adding a key.");
        r.key("vehicleAnimIdleSkip", FLAG, "true", CLIENT, false, "vehicleAnimIdleSkip: parked car parts skip unchanged animation updates.");
        r.key("chunkHandoffDivisor", NUM, "5", CLIENT, false, "chunkHandoffDivisor: joins per frame capped by 1 + queued/divisor (0 = off).");
        r.key("chunkHandoffFrameBudgetUs", NUM, "3000", CLIENT, false, "chunkHandoffFrameBudgetUs: budget in microseconds for joins this frame (0 = off).");
        r.key("handoffRecalcFast", FLAG, "true", CLIENT, false, "handoffRecalcFast: a joining chunk's squares recompute their properties once per join.");
        r.key("driveLookSmooth", FLAG, "false", CLIENT, false, "driveLookSmooth: the camera follows its offset at the same speed at every frame rate, and keeps the fraction of the look-ahead (driving, aiming, panning); models, trees, shadows and overlays follow it in fractional pixels, the ground keeps whole pixels.");
        r.key("cameraScreenPixels", FLAG, "false", CLIENT, false, "cameraScreenPixels: zoomed in, the look-ahead that models, trees, shadows and overlays follow moves in whole screen pixels; the ground keeps whole offscreen pixels.");
        r.key("wake", FLAG, "true", CLIENT, false, "wake: the chunk streamer wakes when a chunk job is queued instead of sleeping through it.");
        r.key("streamTiming", FLAG, "false", CLIENT, false, "streamTiming: records chunk streamer add-to-pickup latency (diagnostic).");
        r.key("driveTrace", FLAG, "false", CLIENT, false, "driveTrace: diagnostic; writes a per-frame CSV of car, player and camera values while driving.");
        r.key("frameClockSmooth", FLAG, "false", CLIENT, false, "frameClockSmooth: each frame's simulated time is a whole number of frame periods, with the period learned from the frames; the remainder carries and is fed back at most 1 % of a period per frame. Changes simulation timing.");
        r.key("hotsaveIntervalSec", NUM, "45", CLIENT, false, "hotsaveIntervalSec: seconds between hot saves of the world's other state (map meta, zones, animals, game time, visited map, entities, and an extra character save), which stock writes on the game thread each time the chunk save queue empties (0 = stock). DANGER after a crash or power loss: changed map areas are still saved as before, so the saved map can be newer than your character. The game still saves the character and vehicles on its own 10-second timer, but stock also saves the character right after the map. An item moved in those seconds between your character and the ground or a container in the world can end up in both places or in neither. The other state can be up to this many seconds older. Saving and quitting normally always write everything.");
        r.key("hotsaveFlagIntervalSec", NUM, "0", CLIENT, false, "hotsaveFlagIntervalSec: how often changed chunks are queued for a hot save, in seconds (0 = stock 1 s). A crash can lose at least that many seconds of the world, and several times that when many chunks changed (the game writes at most about 10 chunks per hot save). Saving and quitting always write everything.");
        r.key("hotsaveStaged", FLAG, "false", CLIENT, false, "hotsaveStaged: the hot save of the world's other state runs as six steps on six frames instead of one long step (needs the signed preload start). A full save that starts in between first writes the finished steps, then saves everything.");
        r.key("hotsaveSlack", FLAG, "false", CLIENT, false, "hotsaveSlack: with a frame cap (needs slackWork), the hot save of the world's other state waits for spare frame time and runs there in one piece; after 2 s without room it runs the stock way. hotsaveStaged takes precedence (needs the signed preload start).");
        r.key("vehicleSmooth", FLAG, "false", CLIENT, false, "vehicleSmooth: while frames come evenly (a cap or vsync that holds), the vehicle physics step rate is the smallest multiple of the frame rate that is at least 100 Hz, so every frame has the same number of steps and driving does not judder. Uneven frames and multiplayer keep the game\'s 100 Hz. Bumps from bodies under a moving car are applied once per step, so they grow with the step rate.");
        r.key("physicsStepHz", NUM, "0", CLIENT, false, "physicsStepHz: a fixed vehicle physics step rate, 30 to 1000 Hz (0 = the game\'s 100). With vehicleSmooth it is used only while frames are uneven. Single player only.");
        r.key("shadowPrep", FLAG, "false", CLIENT, false, "shadowPrep: with animBonesParallel, a frame worker computes a zombie\'s shadow size right after its bones, with the game\'s own calculation; the game thread uses it in the same frame while the zombie faces the same way (needs the signed preload start).");
        r.key("lazyPose", FLAG, "false", CLIENT, false, "lazyPose: an animation tick searches no keyframes; a bone\'s keyframe span is found when the bone is first read, by the game\'s own search for that tick\'s time (a zombie without a model reads one or two of its 60 bones). Needs the signed preload start.");
        r.key("poolStatsBatched", FLAG, "false", CLIENT, false, "poolStatsBatched: in single player the game stops counting pooled objects (worker threads contend on those counters; nothing reads them outside multiplayer and the debug animation recorder). Multiplayer and debug mode count as stock. Needs the signed preload start.");
        r.key("devLightingReadCheck", FLAG, "false", CLIENT, false, "devLightingReadCheck: diagnostic with lightingReadParallel; for 1 square in 16 the game thread asks the lighting library again after the workers and logs (first 10) any different answer.");
        r.key("lightingReadParallel", FLAG, "false", CLIENT, false, "lightingReadParallel: the per-square light refresh of changed chunks runs on the frame workers, one chunk per task (needs frameThreads 2 or more and the signed preload start).");
        r.key("handlerCensus", FLAG, "true", BOTH, false, "handlerCensus: record Events.<Name>.Add/.Remove for per-tick and per-frame events, name each handler's mod owner and print one overview line at the end of load. On by default; the list and route helper are always available to other mods.");
        r.key("serverTickLog", FLAG, "false", SERVER, false, "serverTickLog: one line per server tick in Zomboid/pzbutter/ticks.out (same columns as frames.out); a minute line gives p50/p99/max.");
        r.key("serverLuaSample", FLAG, "false", SERVER, false, "serverLuaSample: diagnostic; a watchdog samples the server main thread when a tick runs long and writes Zomboid/pzbutter/hitches.out.");
        r.key("containerSendGuard", FLAG, "true", SERVER, false, "containerSendGuard: skip sendAddItemToContainer calls that have no character, parent object or world item to send to (stock returns without sending).");
        r.key("processItemsMerge", FLAG, "false", SERVER, false, "processItemsMerge: batch adds to a cell's process items in one pass; only batches of 128 or more, never on a multiplayer client.");
        r.key("serverPrewarm", FLAG, "false", SERVER, false, "serverPrewarm: first server tick loads the animation sets and action groups the first player, vehicle, zombie and every animal would load.");
        r.key("serverClassPrewarm", FLAG, "false", SERVER, false, "serverClassPrewarm: first server tick loads the game classes our patches target, so ZombieBuddy weaving happens before the first join.");
        r.key("hostZombieBuddy", FLAG, "false", CLIENT, false, "hostZombieBuddy: carry the client's ZombieBuddy agent into a game hosted from the menu, only when its agent arguments allow no prompt.");
        r.key("hostJvmArgs", FLAG, "false", CLIENT, false, "hostJvmArgs: pass a small jvm.args file (<=4 KB, ASCII, <=16 lines) to the hosted server after the game's -Xms/-Xmx.");
        r.key("vehicleEarlyParse", TEXT, "off", CLIENT, false, "vehicleEarlyParse (MP client): off, verify (keep the packet the game dropped and compare it with the server's answer), or on (also parse it early).");
        r.key("chunkRefill", FLAG, "false", CLIENT, false, "chunkRefill (MP client): request a dropped chunk slot again while the player stays in one chunk; at most 6 per pass, one pass every 3 s.");
        r.key("zombieDropItemsGuard", FLAG, "true", CLIENT, false, "zombieDropItemsGuard: a zombie's dropHeavyItems no longer sends PlayerDropHeldItems, whose setData throws on a zombie and logs the send.");
        r.key("kahluaPoolDoublePut", FLAG, "true", CLIENT, false, "kahluaPoolDoublePut: a failed Lua-to-Java call no longer returns its arguments to the game's\nmethod-argument pool twice, which made two nested calls share one object and fail far from the real error.");
        r.key("chatIconsRace", FLAG, "true", CLIENT, false, "chatIconsRace (multiplayer): collecting the allowed chat icons reads an ordered snapshot of the\ngame's shared texture table under a lock it shares with the table's writers, instead of scanning the live table.");
        r.key("characterTexturePaths", FLAG, "false", CLIENT, false, "characterTexturePaths: the smart-texture overlay entry points build their mask path strings\nonce per body part, not once per call.");
        r.key("characterMaskLookup", FLAG, "false", CLIENT, false, "characterMaskLookup: CharacterMask.Part count and fromInt answer from a table seeded once,\ninstead of cloning the constants on every call.");
        r.key("modelPathCache", FLAG, "false", CLIENT, false, "modelPathCache: AnimatedModel/PopTemplateManager processModelFileName answers each normalised\nmodel path from a cache keyed by the input string.");
        r.key("animTransformPool", FLAG, "false", CLIENT, false, "animTransformPool: Matrix4f objects used for model and skin transform sizing come from a pool\nwith an explicit owner, so a released transform is not allocated again.");
        r.key("bodyLocationOnce", FLAG, "false", CLIENT, false, "bodyLocationOnce (Lua): getAllItemsForBodyLocation resolves the body-location string once per call\ninstead of once per clothing item it checks.");
        r.key("findItemOnce", FLAG, "true", CLIENT, false, "findItemOnce: ScriptManager.FindItem returns after the lookup it makes before its module loop;\nthe loop only repeats that same lookup (its bug), so a missing item no longer costs one lookup per module.");
        r.key("findItemKept", FLAG, "false", CLIENT, false, "findItemKept: keeps the item each FindItem name resolves to (an item, or nothing) until the\ngame edits its script tables again (generation counter plus item/module counts).");
        r.key("findItemMiss", FLAG, "false", CLIENT, false, "findItemMiss: a name that has no item is answered from a small memory cleared whenever the\ngame reloads its scripts.");
        r.key("luaBreakpointSkip", FLAG, "false", CLIENT, false, "luaBreakpointSkip: the Lua debug-breakpoint checks answer at once while no breakpoint is set\nanywhere; the debugger keeps working once one is.");
        r.key("fastDebugLua", FLAG, "false", CLIENT, false, "fastDebugLua: with -debug only. The Lua interpreter stops running the debugger's per-instruction work (line and local-variable tracking) until a breakpoint is set; mod Lua is much faster in debug. The cost: pause and step buttons do nothing until a breakpoint exists. Without -debug nothing changes.");
        r.key("modClassReadAhead", FLAG, "false", CLIENT, false, "modClassReadAhead: at the first frame, a background thread reads the Java mods' classes (without starting them) so play finds them loaded. It stops after 15 seconds, 8,000 classes or when free memory falls under 700 MiB, and does not run on a machine with 2 or fewer cores.");
        r.key("kahluaTableAlloc", FLAG, "false", CLIENT, false, "kahluaTableAlloc: Lua table constructors build tables whose backing store is pre-sized,\nso the usual first growth step is gone; iteration order is unchanged.");
        r.key("luaRequireIndex", FLAG, "true", CLIENT, false, "luaRequireIndex: the Lua require list answers contains from a name hash rebuilt when a\nchange of the list shows up in its size.");
        r.key("luaCallInvoker", FLAG, "false", CLIENT, false, "luaCallInvoker: Java methods Lua has called 64 times run through a MethodHandle instead of\nreflection; the arguments, return values and the logged-throw behaviour stay the same.");
        r.key("luaJavaFast", FLAG, "false", CLIENT, false, "luaJavaFast: a Lua call of a Java method that has run 64 times skips the pooled argument and return objects (plain methods only: fixed arity, as many Lua arguments as parameters); arguments are checked and converted as stock does, and anything stock would report runs stock.");
        r.key("luaJavaFastNumbers", FLAG, "false", CLIENT, false, "luaJavaFastNumbers: with luaJavaFast, a Lua number given to a numeric Java parameter is converted inline when the game's converter manager is seen to give the same answer on a probe set of values (rounding, truncation, NaN, infinities, out-of-range), instead of through the manager's lookups. Off by default.");
        r.key("translatorPlainText", FLAG, "false", CLIENT, false, "translatorPlainText: translations with no percent sign and no arguments are returned as is;\nthe formatter (and its allocation) only runs for texts that use it.");
        r.key("uiElementUpdateSkip", FLAG, "false", CLIENT, false, "uiElementUpdateSkip: an invisible UI element with no children runs no update tick of its own\nor of Lua (its children still update).");
        r.key("skinnedUniformSkip", FLAG, "false", CLIENT, false, "skinnedUniformSkip: the skinned-model shader setters skip an upload whose value has not\nchanged since the last one on that shader.");
        r.key("uniformCache", FLAG, "false", CLIENT, false, "uniformCache: a 1f or 1i uniform that already holds the same value on the program skips its\nupload; binding a program clears the memory.");
        r.key("texParamCache", FLAG, "false", CLIENT, false, "texParamCache: texture filters and wrap modes are re-sent only when they change for that\ntexture.");
        r.key("chunkZExtentsFast", FLAG, "true", CLIENT, false, "chunkZExtentsFast: the chunk-map z-extents loop only visits the cells whose chunk lookup can\nanswer, instead of all cells of the swap array, with the same result.");
        r.key("enumParseCache", FLAG, "false", CLIENT, false, "enumParseCache: StringUtils.tryParseEnum and the NetworkVariables fromString methods\n(ThumpType, WalkType, ZombieState) answer from a hash map of the enum names instead of a\nthrow-caught valueOf or a linear scan; same answer for a name that exists and for one that does not.");
        r.key("animFolderMissing", FLAG, "true", CLIENT, false, "animFolderMissing: the per-mod animation folder walk only runs when the folder exists; a missing\nAnimSets or actiongroups folder no longer logs a NoSuchFileException with a stack.");
        r.key("animFolderScope", FLAG, "false", CLIENT, false, "animFolderScope: the walk for each animation state folder runs only on roots that listed that\nstate in the same load; roots without it are skipped for that load only (the listing itself\nverifies each checked folder).");
        r.key("workshopAutoInstall", FLAG, "false", CLIENT, false, "workshopAutoInstall (steam, multiplayer join): the server's workshop confirm screen presses its\ninstall button 1.2 s after every required item shows its details, no error showed and the items\nneeding download stay under 3 GB; holding Esc keeps the screen open.");
        r.key("rightDoubleTap", FLAG, "true", CLIENT, false, "rightDoubleTap: a quick right-click double tap opens the context menu instead of being\nswallowed; a held right press still aims.");
        r.key("invTooltipCache", FLAG, "false", CLIENT, false, "invTooltipCache: the inventory tooltip's measure pass is answered from a 250 ms cache; the\ndraw pass stays live. Off until the tooltip re-layout is needed.");
        r.key("luaListWalk", FLAG, "false", CLIENT, false, "luaListWalk: media/lua folder lists are built with one walk instead of one OS canonical-path\nquery per folder entry; junction-tainted trees keep the game's code. Same list and order.");
        r.key("modScanWalk", FLAG, "false", CLIENT, false, "modScanWalk: inside loadMod the file list and the relative paths come from one directory walk per\nroot; a root with a link, junction, %, non-ASCII, trailing-dot/space or dot-segment name keeps the\ngame's code. Same list, order and strings.");
        r.key("bootDirCache", FLAG, "false", CLIENT, false, "bootDirCache: during boot, worker threads list every active mod folder once and the game's folder, path and attribute questions are answered from that list.\nPaths with links, junctions, %, non-ASCII, trailing dot or space take the game's code. Same lists, order and strings. Ends when the world loads.\nDoes nothing on native Linux, where the walk cost about 5 s of boot.");
        r.key("bootCanonCache", FLAG, "false", CLIENT, false, "bootCanonCache: under Proton/Wine, the full paths of mod folders the game works out at boot are kept between boots and reused while those folders are unchanged (each one costs ~3 ms under Wine). Windows: no effect.");
        r.key("bootNativeList", FLAG, "false", CLIENT, false, "bootNativeList: under Proton/Wine, bootDirCache's list of the mod folders comes from one Linux 'find' run instead of thousands of Wine file calls (Wine handles those one at a time). A folder it cannot list is listed the normal way. Windows: no effect. Needs bootDirCache.");
        r.key("zbPatchBatch", FLAG, "true", CLIENT, false, "zbPatchBatch: ZombieBuddy prepares each Java mod's patch classes one at a time, each a stop-the-world step that grows with the number of loaded classes; this prepares every patch class of a mod in one step. Same patches, same final classes.");
        r.key("serverCellSpread", FLAG, "false", SERVER, false, "serverCellSpread (server): spread a cell's second-stage load over ticks inside a per-tick budget (at least one chunk per tick); keeps a 120 ms floor near a player.");
        r.key("serverNioPool", FLAG, "false", SERVER, false, "serverNioPool (server): oversized network packets (>2048 bytes) come back around in a small pool of direct buffers instead of one allocation per packet; the game's own pool covers the common sizes already.");
        r.key("vehicleSendMs", NUM, "150", CLIENT, false, "Remote vehicles (covers SmoothRide). vehicleSendMs: driver physics send period, 16-150, 150 = stock. vehicleRemoteSmooth: buffer and draw other players' cars smoothly.");
        r.key("vehicleRemoteSmooth", FLAG, "false", CLIENT, false, "");
        r.key("vehicleRemoteMode", TEXT, "balanced", CLIENT, false, "vehicleRemoteMode: with vehicleRemoteSmooth, how far behind other players' cars are drawn: smooth (more delay, fewest corrections), balanced, or realtime (least delay, most prediction).");
        r.key("slackWork", FLAG, "false", CLIENT, false, "slackWork: at a frame cap, deferred jobs (chunk hand-offs, Lua load steps) run in the parked time before the next step, one at a time while they fit.");
        r.key("frameBudgetShared", FLAG, "false", CLIENT, false, "frameBudgetShared: with slackWork (a frame cap), chunk hand-offs, new zombie models, zombie spawns and deferred mod square handlers also stop for the frame when the next one no longer fits the time left before the cap, instead of each assuming the whole frame is theirs (each keeps its own budget too; the first of a frame always runs). Off until a frame-log A/B sets a default.");
        r.key("luaTickHz", NUM, "0", CLIENT, false, "luaTickHz: handlers of OnTick, OnPlayerUpdate and OnTickEvenPaused run at this rate when the frame rate is higher (0 = stock; 60 = about 60 Hz).");
        r.key("luaTickMaxStaleMs", NUM, "250", CLIENT, false, "luaTickMaxStaleMs: no spaced handler waits longer than this many milliseconds, whatever the frame rate.");
        r.key("luaTickModsCapped", TEXT, "", CLIENT, false, "luaTickModsCapped: comma list of mod folders whose handlers are always spaced by luaTickHz, even when cheap or when luaTickScan would keep them.");
        r.key("luaTickModsEveryFrame", TEXT, "", CLIENT, false, "luaTickModsEveryFrame: comma list of mod folders whose handlers always run every frame.");
        r.key("jvmJson", FLAG, "false", CLIENT, false, "jvmJson: PZ Butter edits the launcher's vmArgs in ProjectZomboid64.json for the next launch (a heap of half the RAM when you set none, plus the flag keys below). Off: it only undoes its own entries.");
        r.key("gcMode", MODE, "stock", CLIENT, false, "gcMode: the garbage collector of the next launch, written to the launcher JSON (needs jvmJson): stock = the launcher's own (undo), g1 = G1 in every vmArgs array that selects ZGC (an array that already selects G1 is left alone; the tuned set and pause target still go in), auto = G1 only at 4 logical cores or fewer. Applies on the next launch.");
        r.key("gcG1Tuned", FLAG, "false", CLIENT, false, "gcG1Tuned: with gcMode=g1 on Java 25, also write a tuned G1 flag set (short pauses, 5 ms target) when the running JVM knows every flag and your launcher JSON does not already set one of them.");
        r.key("gcPauseMs", NUM, "0", CLIENT, false, "gcPauseMs: G1 pause target in ms with gcMode=g1; 0 = G1's own default (5 ms with gcG1Tuned).");
        r.key("jitSteady", FLAG, "false", CLIENT, false, "jitSteady: write -XX:PerMethodTrapLimit=0 -XX:PerBytecodeTrapLimit=0 -XX:-UseTypeSpeculation to the launcher JSON (needs jvmJson): the optimising compiler stops throwing code away after an uncommon trap. Skipped when you set one of them yourself. Applies on the next launch.");
        r.key("aotCache", FLAG, "false", CLIENT, false, "aotCache: a Java AOT cache of one whole session, recorded on one launch and used on the following ones (needs jvmJson). Stays off with foreign AOT flags in the launcher JSON, in harness runs and after a game or mod file changed (it re-records). PZO measured no fps gain; the gain is load time. Replaces the launcher classpath with its jars (-Djava.class.path; the stock '.' would stop the JVM from creating a cache), so it stays off when the game folder holds loose class files or the classpath another directory. The worker preload keeps working: it checks every class it rewrites and turns itself off if the cache kept one from being rewritten.");
        r.key("aotUnsigned", FLAG, "false", CLIENT, false, "aotUnsigned: with aotCache, the launcher starts the game from a copy of projectzomboid.jar without its signature files (made in Zomboid/pzbutter/aot, about 70 MB). The JVM never caches classes of a signed jar, so without this the cache holds only Java's own classes; with it about 80 % of the game's classes come from the cache. The game's own integrity check (zombie.core.IntegrityReport) then reports the jar as unverified in its version string; servers may see that. After a game update the first launch still runs the old copy (it is rebuilt for the next one). Off puts the stock jar back.");
        r.key("aotNoIndy", FLAG, "true", CLIENT, false, "aotNoIndy: with aotCache, record without AOT class linking (-XX:-AOTClassLinking), which keeps the recording JVM from crashing on exit on some Java 25 builds.");
        r.key("aotTwoStep", FLAG, "false", CLIENT, false, "aotTwoStep: with aotCache, the recording launch only notes what it loaded (client.aot.config, a few seconds at exit) and a small second Java builds client.aot after the game has closed. Without it the game builds the cache while still running, which fails under Proton and with long mod lists.");
        r.key("jitMode", MODE, "tiered", CLIENT, false, "jitMode: tiered = stock; c1play = no C2 compilation after the world starts (fewer compile bursts on 4 cores, about 7 % less fps); c2idle = C2 compiler threads at idle priority (Linux JVM only); auto = c1play at 4 logical cores or fewer.");
        r.key("tileJit", FLAG, "true", CLIENT, false, "tileJit: a compiler directive keeps the small compiler on IsoWorld.LoadTileDefinitions, which the big one bails out of (about 12s of OSR compilation); with inlining into it disabled the small compiler finishes in about 4s.");
        r.key("tileGeoPrefetch", FLAG, "true", CLIENT, false, "tileGeoPrefetch: tileGeometry.txt is parsed on a background thread from the start of boot and awaited where the engine would parse it inline (several megabytes); needs the one-pass script parser.");
        r.key("actionGroupCache", FLAG, "false", CLIENT, false, "actionGroupCache: a zombie's two action groups are looked up once and kept instead of by name every update.");
        r.key("isLocalFast", FLAG, "false", CLIENT, false, "isLocalFast: single player only: a character is local without the network component lookup.");
        r.key("emitterParamSkip", FLAG, "false", CLIENT, false, "emitterParamSkip: a character with no sound playing, waiting or stopping skips its sound parameters (their values reach only its own playing sounds); a sound about to start always gets fresh values, and a playing one refreshes at the sound tick (soundTickHz).");
        r.key("renderLastFast", FLAG, "false", CLIENT, false, "renderLastFast: the per-character inventory walk after drawing is skipped when no item could draw anything (vanilla items only, no other Java mod active).");
        r.key("stateParamMemo", FLAG, "false", CLIENT, false, "stateParamMemo: AI state scratch values are read without a new lambda per read, and a zombie keeps its last parameter map (the map lookup uses ecsLookupFast).");
        r.key("luaStringFast", FLAG, "false", CLIENT, false, "luaStringFast: Lua string.find, match, gmatch and gsub take their position objects from the heap instead of a shared locked pool.");
        r.key("ragdollGate", FLAG, "false", CLIENT, false, "ragdollGate: the three ragdoll questions on a character answer false at once while no animation player holds a ragdoll controller.");
        r.key("boneIndexCache", FLAG, "false", CLIENT, false, "boneIndexCache: a character's animation player remembers eight bone name lookups (the head and feet the shadow code asks for every frame) on the main thread.");
        r.key("propIdCache", FLAG, "false", CLIENT, false, "propIdCache: a tile property lookup by type keeps the property's number instead of finding it by name every time (dropped when the property table is rebuilt).");
        r.key("zombieSpotFast", FLAG, "false", CLIENT, false, "zombieSpotFast: a zombie whose spot chance is already zero skips the rest of the modifier chain, the vehicle test and the random roll (one fewer draw from the shared generator).");
        r.key("zombieStatsFold", FLAG, "false", CLIENT, false, "zombieStatsFold: the zombies' travel distances are summed once per frame and written to the statistics once, instead of a map lookup and an achievement check per zombie.");
        r.key("nearVehicleGrid", FLAG, "false", CLIENT, false, "nearVehicleGrid: the nearby-vehicle and siren checks every character makes answer 'none' at once when no chunk around it holds a vehicle, and otherwise look only at the chunks that do (one grid of vehicle chunks per frame).");
        r.key("vehicleCull", FLAG, "false", CLIENT, false, "vehicleCull: a zombie's vehicle line-of-sight test walks only the vehicles near enough to its target (one sorted list per frame) and skips one whose bounding circle cannot reach the segment before the exact box test.");
        r.key("lookupMemo", FLAG, "false", CLIENT, false, "lookupMemo: clothing guid/path lookups and animation variable handle lookups are remembered per exact spelling in front of the case-insensitive tree.");
        r.key("ecsValuesCache", FLAG, "false", CLIENT, false, "ecsValuesCache: an object's ECS components are visited from a cached array of the map's values (rebuilt after a component is added or removed) instead of a fresh iterator each visit.");
        r.key("propertySurfaceNoAlloc", FLAG, "false", CLIENT, false, "propertySurfaceNoAlloc: a tile property container works out its surface values by walking the map's arrays directly instead of through a lambda it allocates per call.");
        r.key("chunkMapFast", FLAG, "false", CLIENT, false, "chunkMapFast: the chunk map's height-range recompute loops over the grid width on each axis instead of the chunk array length (width squared), and the chunk map's square lookup does its index math in one method instead of through helper calls.");
        r.key("actionConditionFast", FLAG, "false", CLIENT, false, "actionConditionFast: an action-condition operand that is a boolean or int animation variable is read through its typed getter instead of being printed to a string and parsed back, compared with a constant without boxing, and each variable reference decides once how it is looked up.");
        r.key("separateEdgeCache", FLAG, "false", CLIENT, false, "separateEdgeCache: the 'is the neighbouring square blocked' answers the push-apart pass asks are kept for the frame, so zombies sharing a square ask the grid once.");
        r.key("separateEdgeBits", FLAG, "false", CLIENT, false, "separateEdgeBits: experimental, not yet run in game: with separateEdgeCache, the answers are kept until a door, window or stair changes or a map square is recalculated, not just for the frame.");
        r.key("devEdgeBitsCheck", FLAG, "false", CLIENT, false, "devEdgeBitsCheck: diagnostic, with separateEdgeCache: each answer separateEdgeBits would reuse is computed again, the game's result is used, and differences are counted in the log.");
        r.key("luaPatternFast", FLAG, "false", CLIENT, false, "luaPatternFast: Lua string.find, match, gmatch and gsub with a pattern run on plain integer positions instead of one object per matching step (back-reference patterns stay stock).");
        r.key("luaPatternNoPool", FLAG, "false", CLIENT, false, "luaPatternNoPool: with luaPatternFast, a call does not take the shared locked matcher pool at all.");
        r.key("luaPatternSingle", FLAG, "false", CLIENT, false, "luaPatternSingle: with luaPatternFast, a pattern that is one class item (for example %s+ or [%w_]) remembers its answer for each character below 256.");
        r.key("luaEventDispatchFast", FLAG, "false", CLIENT, false, "luaEventDispatchFast: the loop that calls an event's Lua handlers builds its profiler label only while the profiler runs and finds a handler's own list slot before searching the list.");
        r.key("luaJavaConvertCache", FLAG, "false", CLIENT, false, "luaJavaConvertCache: a Java result handed to Lua finds its converter from a per-class cache instead of a map lookup on every call; adding a converter drops the cache.");
        r.key("luaTickStagger", FLAG, "false", CLIENT, false, "luaTickStagger: handlers that luaTickHz spaces out are placed on the least loaded frame near their ideal one, so the work spreads over the frames instead of landing together; every 240 frames the handlers are placed again, heaviest first.");
        r.key("luaTickCostAware", FLAG, "false", CLIENT, false, "luaTickCostAware: with luaTickStagger, a handler weighs what it measured (not 1) when frames are balanced, and the re-placing goes heaviest first.");
        r.key("luaTickScan", FLAG, "false", CLIENT, false, "luaTickScan: with luaTickHz, a handler whose code reads input, camera or screen positions, draws or moves things, or takes a modulo of its tick count keeps running every frame instead of being spaced out.");
        r.key("luaTickInputWake", FLAG, "false", CLIENT, false, "luaTickInputWake: with luaTickScan, a handler kept every frame only for its key or mouse button queries is spaced like the others, but runs on every frame with a key or button down or just released, wheel movement, or a controller assigned.");
        r.key("luaZombieLod", FLAG, "false", CLIENT, false, "luaZombieLod: handlers of OnZombieUpdate run every update only for zombies near a player; zombies on screen get them about 10 times a second and the rest about 4 times, stretched when they cost more than 2 ms a frame.");
        r.key("luaZombieCostShare", FLAG, "false", CLIENT, false, "luaZombieCostShare: with luaZombieLod, each throttled handler gets its own stretch, growing with the square root of its cost, in place of one stretch for all; the shortest intervals on average that fit 2 ms a frame.");
        r.key("luaZombieExempt", TEXT, "", CLIENT, false, "luaZombieExempt: with luaZombieLod, comma list of parts of Lua file paths whose OnZombieUpdate handlers always run every update.");
        r.key("luaZombieWriters", TEXT, "learn", CLIENT, false, "luaZombieWriters: with luaZombieLod, learn (a handler seen changing a zombie keeps full rate for a while) or off.");
        r.key("luaZombieReadSkip", FLAG, "false", CLIENT, false, "luaZombieReadSkip: with luaZombieLod, an OnZombieUpdate handler that only reads its own zombie (position, health, target, state, square, mod data) is not called again until one of those changed, once it was seen to read only those in 32 runs and its last run changed nothing. Every 64th skipped call runs anyway; if that run had an effect the handler is never skipped again. A handler that calls anything else is always run. Off by default.");
        r.key("worldgenPatternCache", FLAG, "false", CLIENT, false, "worldgenPatternCache: the world generator's floor placement rules compile each pattern once instead of on every check.");
        r.key("zoneEdgePrefilter", FLAG, "false", CLIENT, false, "zoneEdgePrefilter: when map zones are tested against a chunk's sides, polygon edges far from the tested side skip the intersection arithmetic.");
        r.key("kidsRoomMemo", FLAG, "false", CLIENT, false, "kidsRoomMemo: while a house is being trashed during chunk generation, each room's 'is it a kids room' answer is scanned once instead of once per wall square.");
        r.key("voronoiFast", FLAG, "false", CLIENT, false, "voronoiFast: the zombie-density noise of a map cell is computed once per sector instead of re-drawn nine times per sample (same numbers).");
        r.key("chunkGridWidth", TEXT, "0", CLIENT, false, "chunkGridWidth: how many chunks wide the loaded grid is. 0 keeps the game's own width (at most 19); a number from 5 to 41 is rounded up to odd and may be below stock (less to simulate, light and draw, but the world ends nearer the screen edge when zoomed out); auto is the narrowest grid, never below stock, that covers the screen at the widest zoom. A wider grid loads more chunks.");
        r.key("chunkGridFollowView", FLAG, "false", CLIENT, false, "chunkGridFollowView: with a grid wider than stock, the grid centre moves north-west by 3 tiles per floor above the ground so the upper corners of the screen stay loaded.");
        r.key("chunkHandoffSlackWork", FLAG, "false", CLIENT, false, "chunkHandoffSlackWork: under a frame cap with a short chunk queue, streamed chunks are joined to the world one at a time in the frame's spare time instead of inside the frame (needs slackWork).");
        r.key("chunkHandoffSlackMaxWait", NUM, "6", CLIENT, false, "chunkHandoffSlackMaxWait: with chunkHandoffSlackWork, a queued chunk that waited this many frames is joined even if it does not fit the spare time.");
        r.key("chunkHandoffForceAnyFrame", FLAG, "false", CLIENT, false, "chunkHandoffForceAnyFrame: with chunkHandoffSlackWork, an overdue chunk is joined in a heavy frame too, not only in a light one.");
        r.key("depthMapFast", FLAG, "false", CLIENT, false, "depthMapFast: a tile's depth values are read from the decoded page one row at a time instead of one pixel at a time.");
        r.key("pngPaethFast", FLAG, "false", CLIENT, false, "pngPaethFast: PNG decoding unfilters Paeth rows of four-byte pixels with the neighbours in locals, and copies palette images through a 256-entry table, one line at a time.");
        r.key("packIndex", FLAG, "false", CLIENT, false, "packIndex: the end of each page of an old-format texture pack is remembered in a small file in the cache, so later boots seek to it instead of reading the page byte by byte.");
        r.key("noIntroWait", FLAG, "true", CLIENT, false, "noIntroWait: the click-to-start prompt of a new game appears as soon as the world is loaded instead of after the 33 s intro (single player).");
        r.key("noClickToStart", FLAG, "false", CLIENT, false, "noClickToStart: the loading screen goes into the world by itself once loading is done, instead of waiting for a click (single player; a new game still waits for the intro unless noIntroWait is on).");
        r.key("fastRejoin", FLAG, "false", CLIENT, false, "fastRejoin: joining a server, the loading screen goes into the world by itself once loading is done, like noClickToStart does in single player. Hold Esc as the prompt comes up to keep the click prompt.");
        r.key("bootFileThreads", NUM, "-1", CLIENT, false, "bootFileThreads: with bootPump, how many file loading threads the game has while the pump runs; -1 is cores - 6 (at least 2), 0 leaves the pool alone. Never fewer than it already has.");
        r.key("bootPump", FLAG, "false", CLIENT, false, "bootPump: while the game boots, a background thread hands finished file loads (texture pages, animations) to the game as each finishes (checking at least every 3 ms) instead of waiting for the first frame, with more loading threads and up to 128 files in progress.");
        r.key("earlyModels", FLAG, "false", CLIENT, false, "earlyModels: the 3D model manager starts right after the scripts load, so the animation imports run during the Lua load instead of after it.");
        r.key("preloadAnimSets", FLAG, "false", CLIENT, false, "preloadAnimSets: the player and zombie animation-set files are parsed on a background thread during boot, and the animals' during world loading.");
        r.key("parallelDepthMaps", FLAG, "false", CLIENT, false, "parallelDepthMaps: the tile depth-map PNGs are decoded on the file pool in parallel instead of one at a time under a lock.");
        r.key("earlyTilePacks", FLAG, "false", CLIENT, false, "earlyTilePacks: the tile texture packs are registered and the tile depth maps start decoding during the boot instead of at its end.");
        r.key("bodyAtlasPrewarm", FLAG, "false", CLIENT, false, "bodyAtlasPrewarm: the 128 generic zombie body pictures used for far zombies are made a couple per frame after the world is up, so the first horde does not make them all at once.");
        r.key("fmodAsync", FLAG, "false", CLIENT, false, "fmodAsync: the FMOD sound system starts on a boot thread instead of blocking the main thread for about a second; what needs its banks is built after it finishes.");
        r.key("shaderWarmup", FLAG, "false", CLIENT, false, "shaderWarmup: the model shaders every model script names are built on the render thread while the world loads instead of when the first model of each kind is drawn.");
        r.key("noLoadingScreen", FLAG, "false", CLIENT, false, "noLoadingScreen: while a single-player world loads the screen stays plain black, and the fade-in from black on entry is skipped; the lighting thread runs at 240 fps until the world is lit, three seconds at most. Errors and dialogs still show.");
        r.key("itemParamSwitch", FLAG, "false", CLIENT, false, "itemParamSwitch: an item script line finds its branch by table instead of walking about 360 name comparisons (script load only).");
        r.key("mipmapArrays", FLAG, "false", CLIENT, false, "mipmapArrays: texture mip levels and the alpha premultiply are computed on plain arrays instead of byte by byte on the native buffers.");
        r.key("luaPrecompile", FLAG, "false", BOTH, false, "luaPrecompile: the game's and every mod's Lua files are compiled on background threads while the game boots, and a file the game loads later takes the finished result.");
        r.key("animClipCache", FLAG, "false", CLIENT, false, "animClipCache: the clips of an imported animation file are kept in the cache folder, so later boots read them instead of importing the file again.");
        r.key("parallel", FLAG, "false", CLIENT, false, "parallel: after a streamed chunk's squares are created, the rest of its recalculation (roof flags, collision, path and sight data) runs on worker threads and the chunks are handed to the world in the original order. Single player only.");
        r.key("workers", NUM, "0", CLIENT, false, "workers: with parallel, how many worker threads recalculate chunks while playing. 0 picks half the cores minus one (1 to 15). 1 keeps the stock single thread.");
        r.key("loadWorkers", NUM, "0", CLIENT, false, "loadWorkers: with parallel, how many worker threads recalculate chunks while the world loads. 0 picks half the cores (never fewer than workers).");
        r.key("texCompressDiskCache", FLAG, "false", CLIENT, false, "texCompressDiskCache: compressed textures (texCompress's own, and the graphics driver's) are kept on disk and reused at later launches instead of being compressed again. The files are in Zomboid/pzbutter/cache/texc-*; delete them to clear the cache.");
        r.key("texCompressDiskCacheMb", NUM, "2048", CLIENT, false, "texCompressDiskCacheMb: with texCompressDiskCache, the most disk space the cached textures may take, in MB (64 to 65536). The ones unused longest are deleted first.");
        r.key("texCompressSkipDecode", FLAG, "false", CLIENT, false, "texCompressSkipDecode: with texCompressDiskCache and the game's own texture compression, the second and later boots do not decode a texture-pack page whose compressed blocks are on disk: the page's bytes are hashed, its blocks are found, and the game gets a placeholder image that only the cached upload reads. A page whose blocks are missing, or any change to the page, is decoded as before. Off by default until measured.");
        r.key("mipsOnLoader", FLAG, "false", CLIENT, false, "mipsOnLoader: a loaded image's smaller copies (mipmaps) are built on the loading thread instead of while the picture is drawn. Same pixels. Textures the game would shrink are left to the game.");
        r.key("texMipsGpu", FLAG, "false", CLIENT, false, "texMipsGpu: with mipsOnLoader, a picture's smaller copies are built on the graphics card instead of the loading thread (OpenGL 4.3). Edges of see-through art stay crisper at a distance; this changes how distant art looks. Textures taken by texCompress keep the loading-thread build.");
        r.key("devTexMipsGpuCheck", FLAG, "false", CLIENT, false, "devTexMipsGpuCheck: with texMipsGpu, the first three built chains are read back and compared with the CPU reference, plus or minus one per channel; the first worse difference switches texMipsGpu off and logs where. Diagnostic.");
        r.key("meshBufferFree", FLAG, "false", CLIENT, false, "meshBufferFree: frees the memory the model loader used as soon as a model is loaded, instead of waiting for Java to clean it up. Experimental: if another Java mod still reads that memory, the game can crash.");
        r.key("xmlPathCase", FLAG, "false", CLIENT, false, "xmlPathCase: native Linux only. When an animation or other XML file names another file in the wrong letter case, PZ Butter looks for the one file that differs only in case. Does nothing under Proton or Windows.");
        r.key("squareFlagsHelper", FLAG, "false", CLIENT, false, "squareFlagsHelper: PZ Butter's shared square filter also answers whether a loaded square has a container or a resting object (a corpse), so mod handlers that only care about those skip every other square.");
        r.key("chunkSaveBulkWrite", FLAG, "false", CLIENT, false, "chunkSaveBulkWrite: each autosave data file (animals, visited map, game time and the like) is written with one call instead of one byte at a time. The file is the same.");
        r.key("tileDefPreload", FLAG, "false", CLIENT, false, "tileDefPreload: while the main menu is up, the game's and the mods' tile definitions are parsed on a background thread; the world load then skips that step (about 0.6 s). Used once per boot, only when the mod list and language are unchanged. Not in debug mode or multiplayer.");
        r.key("centerFirstLoad", FLAG, "true", CLIENT, false, "centerFirstLoad: at a world load the chunks nearest the spawn load first, the loader stops waiting once the 7 x 7 chunks around it are in, and the rest of the grid keeps streaming while you play. Single player only.");
        r.key("luaLoadStream", FLAG, "false", CLIENT, false, "luaLoadStream: a streamed chunk's join (its squares, mod events and loot pass) is cut into square-sized steps that run over the next frames within a time budget; the chunk is not drawn until its last step. Single player; stands down when chunkHandoffSlackWork is on.");
        r.key("luaLoadBudgetUs", NUM, "0", CLIENT, false, "luaLoadBudgetUs: with luaLoadStream, the least microseconds of join work per frame (0 = 1500); more when chunks queue up.");
        r.key("luaLoadEdgeFirst", FLAG, "false", CLIENT, false, "luaLoadEdgeFirst: with luaLoadStream, the waiting chunk to resume next is the one ahead of the player, in the direction of travel, nearest the screen edge (a distance of 24 tiles), those behind last; standing still keeps the arrival order. Off by default.");
        r.key("devPhysicsStepLog", FLAG, "false", CLIENT, false, "devPhysicsStepLog: diagnostic for vehicleSmooth; writes one line per physics frame (time, frame length, steps, step rate) to Zomboid/pzbutter/physsteps.out, also with vehicleSmooth off. Default off.");
        r.key("devChunkDump", FLAG, "false", CLIENT, false, "devChunkDump: diagnostic; once per world, 3 s after the chunk queue is empty, writes every loaded square's collision, path, sight and roof flags to Zomboid/pzbutter/chunkdump-p<parallel>w<workers>.out so two runs can be diffed. Off by default.");
        r.key("lightingBudget", NUM, "0", CLIENT, false, "lightingBudget: a lighting change refreshes the square light info of at most this many chunks a frame (oldest change first) and the rest follow on the next frames instead of all in one frame; 0 = stock, all at once. 8 is the value to try.");
        r.key("lightingFlush", FLAG, "false", CLIENT, false, "lightingFlush: with lightingBudget, the chunks still waiting are refreshed just before the next lighting pass, so a fast drive does not leave dark patches; costs the spike back on those frames.");
        r.key("lightInfoChunkGate", FLAG, "false", CLIENT, false, "lightInfoChunkGate: the per-frame square light refresh skips squares of a chunk level the lighting engine did not change, unless the square has no light info yet; the change list is read once per lighting update.");
        r.key("lightingNewChunkBudget", NUM, "0", CLIENT, false, "lightingNewChunkBudget: a lighting pass lights at most this many never-lit chunks (nearest the centre first); the others keep waiting for the next pass. A big backlog (a load or a teleport) turns it off until all are lit. 0 = stock, all at once.");
        r.key("renderChunkTopUp", NUM, "0", CLIENT, false, "renderChunkTopUp: keeps this many free render chunks of each of the two sizes the current zoom uses, made a few a frame ahead of need, so a burst of newly visible chunks (a fast drive into new ground) does not pay the texture creation in the frame. 0 = stock; 32 is the value to try.");
        r.key("zoomRetain", FLAG, "false", CLIENT, false, "zoomRetain: a chunk texture that leaves the screen when the camera zooms in is kept while the chunk is within the widest zoom's view, so zooming back out does not redraw them all in one frame; the returning ones are redrawn a few a frame, nearest first, and the old texture shows meanwhile.");
        r.key("translucentOrderCache", FLAG, "false", CLIENT, false, "translucentOrderCache: the translucent pass of a chunk level builds its square order from a 64-bit mask of the three input lists instead of merging and sorting them; anything but plain squares of that chunk level runs the game\'s merge and sort.");
        r.key("handoffLinkDefer", FLAG, "false", CLIENT, false, "handoffLinkDefer: experimental, not yet run in game: while a map chunk joins, the update of each square's links to its neighbours is put off and run once, before anything reads or writes them and when the chunk is done. devRecalcDeferCheck=true turns this off.");
        r.key("devRecalcDeferCheck", FLAG, "false", CLIENT, false, "devRecalcDeferCheck: diagnostic, changes nothing: while a map chunk joins, checks whether putting off the update of each square's neighbour links to the end would give the same links, and logs the count each minute. Slows chunk loading.");
        r.key("handoffPairMemo", FLAG, "false", CLIENT, false, "handoffPairMemo: experimental, not yet run in game: while a map chunk joins, a pair of neighbouring squares whose collision, path and sight results were already computed in this join, with no square around them recalculated since, is not computed again (pairs next to stairs or slopes always are). devPairMemoCheck=true turns this off.");
        r.key("devPairMemoCheck", FLAG, "false", CLIENT, false, "devPairMemoCheck: diagnostic, changes nothing: while a map chunk joins, computes every pair as the game does and logs how many of the pairs handoffPairMemo would have skipped gave different results. Slows chunk loading.");
        r.key("devWriterCensus", FLAG, "false", CLIENT, false, "devWriterCensus: diagnostic, changes nothing: counts every call of the listed methods that write the entity-update fields the static audit could not clear, split into frame-worker threads and the rest; the table is written to pzbutter/writer-census.txt every 30 seconds and at exit. Slows the game a little; for entityUpdateParallel audits only.");
        r.key("handoffBorderBits", FLAG, "false", CLIENT, false, "handoffBorderBits: experimental, not yet run in game: while a map chunk waits to join, the collision, path and sight results across its edge are computed on another thread from copies of the squares, and used at the join if the squares have not changed.");
        r.key("devBorderBitsCheck", FLAG, "false", CLIENT, false, "devBorderBitsCheck: diagnostic, changes nothing: at a map chunk join the game computes every edge pair as usual and the log counts the pairs whose results differ from the ones handoffBorderBits would have used.");
        r.key("devTlOrderCheck", FLAG, "false", CLIENT, false, "devTlOrderCheck: diagnostic with translucentOrderCache; every mask-built order also recomputes the stock merge and sort and logs (first 10) any difference.");
        r.key("devLuaOpCensus", FLAG, "false", CLIENT, false, "devLuaOpCensus: diagnostic, slows all Lua; counts the Lua instructions run and the pairs that stand next to each other,\ninto <Zomboid>/pzbutter/luaops.txt (rewritten every 67 million instructions and at exit).");
        r.key("treeRebakeLazy", FLAG, "false", CLIENT, false, "treeRebakeLazy: with treesInChunkTexture, a tree that turns see-through or fades only dirties its chunk texture when it leaves the bake; fade starts and ends that do not change whether the bake holds it are skipped, and a tree returning to the bake is drawn per frame until the next check, then the chunk is redrawn once.");
        r.key("treeCutawayReach", FLAG, "false", CLIENT, false, "treeCutawayReach: with treeRebakeLazy and treesInChunkTexture, a tree the cutaway would make see-through stays in the chunk texture until its sprite box comes within 256 pixels of the cutaway mask's marked area; far trees are drawn as opaque ones. Off while wind sprite effects are on.");
        r.key("treeBakeDirect", FLAG, "false", CLIENT, false, "treeBakeDirect: with treesInChunkTexture, a tree baked into a chunk texture is drawn through the plain sprite path instead of the game's tree batch, which drops JUMBO trees beside town buildings.");
        r.key("stencilMaskProgram", FLAG, "false", CLIENT, false, "stencilMaskProgram: the cutaway stencil mask quad is always drawn with the default shader program: a queued draw binds it (and resets the game's bound-program record) just before the mask is drawn, whatever raw GL pass ran earlier in the frame.");
        r.key("weatherNoGlGet", FLAG, "false", CLIENT, false, "weatherNoGlGet: the weather particle draw reads the bound shader program from the game's own record instead of asking the driver every frame (a driver query stalls the render thread on some drivers); an unknown record falls back to the query.");
        r.key("devGlStateCheck", FLAG, "false", CLIENT, false, "devGlStateCheck: diagnostic with weatherNoGlGet; each read also asks the driver and the first 10 disagreements are logged and counted.");
        r.key("puddleCache", FLAG, "false", CLIENT, false, "puddleCache: a chunk level's wet-ground vertices are packed once and kept; each frame the kept block is copied and only the lights, the camera jiggle and the depth are patched, instead of walking and packing every puddle square again. The picture is the same. Needs a restart.");
        r.key("puddleCacheFrames", NUM, "60", CLIENT, false, "puddleCacheFrames: with puddleCache, a kept block is built again after at most this many frames (spread over the chunks; 1 builds every frame, which is the stock cost).");
        r.key("puddleVbo", FLAG, "false", CLIENT, false, "puddleVbo: with puddleCache, each chunk level's puddle squares sit in a GPU buffer of their own that is uploaded only when its lights or depth change; the camera's sub-pixel jiggle is a shift of the puddle projection instead of a change to every vertex. The picture is the same. Needs a restart.");
        r.key("fogPass", FLAG, "false", CLIENT, false, "fogPass: the heavy-fog rectangles of a frame are drawn in one batch into a smaller buffer, tested against the scene depth, and laid over the scene once, instead of one screen-wide draw per rectangle. Its own shaders; any shader, buffer or blit failure puts the stock drawing back for the session. Needs a restart.");
        r.key("visPolyAsync", FLAG, "false", CLIENT, false, "visPolyAsync: the vision cone's shadow polygon is computed by the game's own code on one extra thread, started when the tile render begins and joined where the game would compute it; the cone is the same. One player only. If the thread fails, the game computes it itself from then on. Needs a restart.");
        r.key("occlusionCountParallel", FLAG, "false", CLIENT, false, "occlusionCountParallel: when the occlusion grid was rebuilt, the rendered-squares count of every on-screen chunk level is worked out in one batch on the frame workers (they only read), instead of level by level in the render loop. The counts are the same. Needs frameThreads; a failed batch leaves the stock count. Needs a restart.");
        r.key("devOcclusionCountCheck", FLAG, "false", CLIENT, false, "devOcclusionCountCheck: diagnostic with occlusionCountParallel; each batch count is made again in the stock place and compared, the first 10 differences are logged.");
        r.key("devRagdollGateCheck", FLAG, "false", CLIENT, false, "devRagdollGateCheck: diagnostic with ragdollGate; the gate does not answer early, the stock body runs and each answer is checked against the gate's premise (true while no ragdoll controller is held), the first 10 differences are logged.");
        r.key("devLookupMemoCheck", FLAG, "false", CLIENT, false, "devLookupMemoCheck: diagnostic with lookupMemo; each memo hit on the clothing guid/path tables is compared with the table's own answer, the first 10 differences are logged.");
        r.key("devEntityUpdateCheck", FLAG, "false", CLIENT, false, "devEntityUpdateCheck: diagnostic with entityUpdateParallel; after each batch joins, every queued zombie is checked against what it was at dispatch (it moved no further than one square per unit of the bucket multiplier, it is not queued twice); the first 10 violations are logged and one summary line a minute.");
        r.key("devEntityUpdateTime", FLAG, "false", CLIENT, false, "devEntityUpdateTime: diagnostic with entityUpdateParallel; times the game thread in the zombie fork-join and in the deferred replay, and sums the workers' step time, so the batch's cost can be compared with the work it moved (C-204). The totals are in the entityUpdateParallel status line.");
        r.key("devEntityBE", FLAG, "false", CLIENT, false, "devEntityBE: diagnostic with entityUpdateParallel; times the stock ballistics and emitter bodies on the game thread, the stock OFF path and the deferred replay both, so the replay's drain cost can be netted against the same work without the batch (F-001). Totals are in the devEntityBE status line.");
        r.key("devEntityEvents", FLAG, "false", CLIENT, false, "devEntityEvents: diagnostic with entityUpdateParallel; counts the replayed Lua events by name and times each fire on the game thread (drain side), so the in-game events-per-frame and the fire work per event name are known (F-001 Lua-replay hunt, R-307). Top 16 names are in the devEntityEvents status line.");
        r.key("devEntityWait", FLAG, "false", CLIENT, false, "devEntityWait: diagnostic with entityUpdatePipeline; splits the game thread's flight into dispatch to first task start, inline steps, help, help to finish, and the workers' summed step time, so the wait tail's 2.1 ms per frame is attributable (F-001 Lua-replay hunt, R-307). Averages are in the devEntityWait status line.");
        r.key("devEntityReasons", FLAG, "false", CLIENT, false, "devEntityReasons: diagnostic with entityUpdateParallel; counts, for every zombie the batch classifies, the first reason it stays on the game thread (fake dead, ballistics, falling, path finding, limbs, grapple, or the calm fact that failed) and logs the shares with the other status lines.");
        r.key("charDrawPrep", FLAG, "false", CLIENT, false, "charDrawPrep: when the moving-object pass begins, the draw data of the on-screen 3D-model zombies (their model lights and the render records of every body, hair and clothing part) is built as one batch on the frame workers instead of one zombie at a time on the game thread; the draw takes the finished data. Needs frameThreads; a failure puts the stock build back from the next frame. Needs a restart.");
        r.key("zombieAtlasFast", FLAG, "false", CLIENT, false, "zombieAtlasFast: a zombie's render and the game's character render are one method (the character render's own body, in place), so the chain from the object loop to the sprite call has one call fewer per zombie; the same tests, writes and sprite call run in the same order. Needs a restart.");
        r.key("hordeBatch", FLAG, "false", CLIENT, false, "hordeBatch: alias of hordeRender (the crowd atlas draws far zombies from its impostor pages). Set true to arm hordeRender. Its own\ninstanced draw is forced off: the game's instanced shader drew characters' blood black. Was: zombie model draws are queued during the moving-object pass and drawn at its end grouped by model, each model drawn at least 10 times in the last frame in one instanced draw with the game's own instanced character shaders (the game's debug-only zombieRenderInstanced pipeline). Draws are no longer in stock order. Needs OpenGL 4.3 (not macOS); if the instanced shaders do not compile the queue draws model by model. Needs a restart.");
        r.key("atlasBatch", FLAG, "false", CLIENT, false, "atlasBatch: alias of hordeRender. Set true to arm hordeRender. Was: far zombies drawn as body-atlas quads that follow each other directly in the draw list share one GL tail (unbind, program 0, re-issue the cached state) instead of paying it after every quad; the quads, their state and their order are unchanged. Needs a restart.");
        r.key("atlasBatchFlush", FLAG, "false", CLIENT, false, "atlasBatchFlush: with atlasBatch, a far zombie whose next command is a zombie of the same body atlas also leaves its VBORenderer run queued, and one flush draws the whole run of them (one buffer upload instead of one per zombie). Anything that returns early, and the swap, flush what is queued. Off by default.");
        r.key("renderPrewarm", FLAG, "false", CLIENT, false, "renderPrewarm: once per session, on the first frame with a world, the render thread creates what the first horde frame would create lazily: the instanced character shader (with hordeBatch) and the far-zombie atlas shader (with atlasBatch), so the first zombies do not cost a hitch. Needs a restart.");
        r.key("renderPrewarmOutlines", FLAG, "false", CLIENT, false, "renderPrewarmOutlines: with renderPrewarm, the character outline pass's three screen-sized framebuffers are also created at that first frame.");
        r.key("uiDepsKeyIndex", FLAG, "false", CLIENT, false, "uiDepsKeyIndex: with uiRetained, a window's read record keeps each table key once and finds repeats through a per-table index (from 4 keys); the same picture decisions, a shorter list to re-read.");
        r.key("uiAnimate", FLAG, "false", CLIENT, false, "uiAnimate: with uiRetained, a window whose last redraw differed from the one before (under 100 ms ago) is redrawn every frame without checking its record, until one redraw comes out the same.");
        r.key("uiSlack", FLAG, "false", CLIENT, false, "uiSlack: with a frame cap (slackWork), hover- and motion-driven window redraws are done only while their cost fits the time left before the cap; a held back window redraws once 1/60 s has passed.");
        r.key("uiSlackBudget", TEXT, "room", CLIENT, false, "uiSlackBudget: room | ema. With uiSlack: room (default) gives hover redraws the plain time left before the frame cap; ema gives them the cap budget less the smoothed game step and UI overhead (uncapped: a fifth of the smoothed game step less the overhead), and none until a step was timed.");
        r.key("uiMoveReplay", FLAG, "false", CLIENT, false, "uiMoveReplay: with uiRetained, a dragged window (and, with uiRetainedChildren, each panel inside it) that learned its picture is the same wherever it sits is drawn from its record shifted by the move instead of redrawn.");
        r.key("modelLockPerInstance", FLAG, "false", CLIENT, false, "modelLockPerInstance: every 3D model instance gets its own lock object instead of the one shared string every instance used. Only the model slot update takes it, so it matters once the animator runs on frame workers; with the stock single thread nothing changes. Needs a restart.");
        r.key("entityUpdateParallel", FLAG, "true", CLIENT, false, "entityUpdateParallel: zombies of each update bucket run beside hordeSched (the crowd scheduler). On by default (F-001: +7 % fps on a crowded scene with entityUpdateSafeStates off). It is also an alias of hordeSched: written false in the file, it disarms hordeSched too. Was: the calm zombies of each update bucket run their update (simulation level, pre-update, frame step, update) on PZ Butter's frame workers, one zombie per task, and the game thread waits for them. Players, animals, vehicles, physics objects and dead bodies stay on the game thread. Lua events fired on a worker are replayed on the game thread in queue order. A worker that throws switches the key off for the session. Needs frameThreads of 2 or more, luaWorkerGate and a restart; the census gate passed (R-213: no unguarded worker write in S6 or the S4 walk).");
        r.key("entityUpdatePipeline", FLAG, "false", CLIENT, false, "entityUpdatePipeline: with entityUpdateParallel, all the update buckets of a frame queue their work and fly as one batch: the calm zombies run on the workers while the game thread runs the players, vehicles and other zombies, each under its own bucket's update multiplier; the join and the deferred calls follow in queue order. A frame in which a player aims or attacks runs as before. A calm zombie of an early bucket now sees the others as they were at the start of the frame. Off by default until measured.");
        r.key("entityUpdateSafeStates", FLAG, "false", CLIENT, false, "entityUpdateSafeStates: with entityUpdateParallel, on: only calm zombies (idle, walking toward, sitting; no target; no player within 12 squares; not ragdolled, falling, burning, grappled or fake-dead; no ballistics target) run on workers. Off (default, F-001): every zombie except grappled, grappling and reanimated-player ones, which kept 78 % of the zombie updates off the game thread. A path finding zombie always stays on the game thread.");
        r.key("emitterDefer", FLAG, "true", CLIENT, false, "emitterDefer: with entityUpdateParallel, the sound-emitter update of a zombie updated on a worker (parameters, position, tick) runs on the game thread after the join, in queue order, so workers do not wait on the sound engine's locks. Nothing happens without entityUpdateParallel. With this off, entityUpdateParallel stays off.");
        r.key("schedulerClassifyParallel", FLAG, "false", CLIENT, false, "schedulerClassifyParallel: the update scheduler's start of frame works out every moving object's simulation level (distance to the players, visibility, activity) on PZ Butter's frame workers; the game thread then files the objects into the update buckets in the same order as before. Needs frameThreads of 2 or more, luaWorkerGate and a restart. Stands down while zombieSimLodTiles is on. A task that throws switches it off for the session.");
        r.key("schedulerFillParallel", FLAG, "false", CLIENT, false, "schedulerFillParallel: with schedulerClassifyParallel, the workers also read each object's missing-square flag and bucket list slot, so the game thread files the objects from arrays (an object whose square was missing is fixed and classified again on the game thread).");
        r.key("devSchedCheck", FLAG, "false", CLIENT, false, "devSchedCheck: diagnostic for schedulerClassifyParallel; recomputes every object's level on the game thread and counts the differences (the status line shows them; 0 expected). Off by default.");
        r.key("devSchedFillCheck", FLAG, "false", CLIENT, false, "devSchedFillCheck: diagnostic for schedulerFillParallel; compares every update bucket list with a serial fill of the same levels (0 expected). Off by default.");
        r.key("playerLosParallel", FLAG, "false", CLIENT, false, "playerLosParallel: the local player's sight pass asks each zombie's square 'could you see this / can you see this'; the frame workers answer those before the pass runs and the pass reads the stored answers (a square whose lighting would be refreshed is asked the stock way). Same answers, the loop itself stays on the game thread. Single player only.");
        r.key("devLosCheck", FLAG, "false", CLIENT, false, "devLosCheck: diagnostic for playerLosParallel; asks the stock lighting question as well and counts answers that differ (0 expected). Off by default.");
        r.key("skinTransformsPrecompute", FLAG, "false", CLIENT, false, "skinTransformsPrecompute: with animBonesParallel, the worker that rebuilt a zombie's bones also multiplies the skin matrices of the models that zombie drew last frame (body, hair, clothes), so the draw finds them ready; a model new this frame is still done on the game thread. Same matrices as stock, computed earlier on another thread.");
        r.key("separateParallel", FLAG, "false", CLIENT, false, "separateParallel: before each update bucket the frame workers scan the zombies' push-apart neighbours (the nine squares, solid, same height, not walled off); each zombie then does the push arithmetic itself at its usual place from that short list, on live positions. Not exact: a neighbour that changed state or a door that opened during the bucket shows one bucket late. Single player only.");
        r.key("devSepCheck", FLAG, "false", CLIENT, false, "devSepCheck: diagnostic for separateParallel; scans again on the game thread at each replay and counts the lists that differ. Off by default.");
        r.key("postupdateParallel", FLAG, "false", CLIENT, false, "postupdateParallel: before each post-update bucket the frame workers run the zombies' movement (collision against walls, stairs, sloped floors, stepping to the next square); a zombie whose move would change shared state (change squares' lists, hop a fence, open or hit a door, meet a car, leave the loaded area) is put back and moves the stock way at its turn. Not exact: a worker moves a zombie against the world at the start of the loop, not after the zombies ahead of it. Single player only.");
        r.key("devPostupdateCheck", FLAG, "false", CLIENT, false, "devPostupdateCheck: diagnostic for postupdateParallel; each worker-moved zombie also runs the stock movement at its turn and the fields are compared (differences are counted in the log). Off by default.");
        r.key("actionEvalParallel", FLAG, "false", CLIENT, false, "actionEvalParallel: inside the zombie post-update loop an eligible zombie stops after its forward direction, aim angle and turning flags and is queued; at the end of the loop the frame workers work out its next action state (the transition conditions), and the game thread then does the state change, the animator and the model update in queue order. A zombie whose conditions would change something when read, or run Lua, is evaluated on the game thread as stock. Not exact: a queued zombie's second half runs after the whole loop. Single player only.");
        r.key("devActionEvalCheck", FLAG, "false", CLIENT, false, "devActionEvalCheck: diagnostic for actionEvalParallel; the game thread evaluates every queued zombie's transitions as stock as well and the results are compared (differences are counted in the log). Off by default.");
        r.key("animatorParallel", FLAG, "false", CLIENT, false, "animatorParallel: with actionEvalParallel, the animation state machine of each queued zombie (AdvancedAnimator update) runs on the frame workers after every zombie's state change; the animation events it fires are recorded and replayed on the game thread in queue order before the zombie's events are cleared. The two callbacks the vanilla zombie animation sets read that are not plain reads (bHasTarget, shouldSprint) are read on the game thread first. A zombie being grabbed or grabbing keeps the game thread. A task that fails skips that zombie's last piece (as an exception would in stock); five failures switch the key off. Not exact: the animator of a queued zombie runs after the whole loop, not at its place in it. Single player only.");
        r.key("windGate", FLAG, "false", CLIENT, false, "windGate: while the wind is calm, plants and bushes whose sway is at rest are drawn into the chunk textures instead of every frame; the first sway puts them back per frame. Trees are not affected (see treesInChunkTexture).");
        r.key("devWind", TEXT, "off", CLIENT, false, "devWind: wind applied once at settle start (off = nothing; calm = wind intensity 0 held by the admin override; windy = intensity 0.5) (needs devScene).");
        r.key("devViewpoint", FLAG, "false", CLIENT, false, "devViewpoint: switches into Viewpoint's first-person view at settle start (needs devScene and the Viewpoint mod).");
        r.key("devStates", FLAG, "false", CLIENT, false, "devStates: swaps hunger, thirst, stress, wetness and other character stats between low and high every 2 s (needs devScene).");
        r.key("devTeleport", TEXT, "off", CLIENT, false, "devTeleport: the player is moved once at settle start to x,y,z world coordinates (off = nothing; for example 10600,9400,0) (needs devScene).");
        r.key("devWounds", TEXT, "off", CLIENT, false, "devWounds: the player gets a scratch or a cut on the first n body parts (1 to 15) once at settle start, so injury windows have wounds to draw (off = nothing) (needs devScene).");
        r.key("modInfoPrefetch", FLAG, "false", CLIENT, false, "modInfoPrefetch: at boot, every mod folder's mod.info and folder paths are read on background threads before the game asks for them one by one; the first few are checked against the game's own result.");
        r.key("roomSquareIndex", FLAG, "false", BOTH, false, "roomSquareIndex: a room answers \"is this square already mine\" from a hash instead of a scan of all its squares, so loading chunks of large buildings stays linear; checked against the scan.");
        r.key("logoSkip", FLAG, "true", CLIENT, false, "logoSkip: the studio logo and attribution screens at game start are skipped.");
        r.key("textureCap", NUM, "0", CLIENT, false, "textureCap: textures the game limits by its texture size option (items, clothing, vehicles) are scaled down to at most this many pixels on a side, also below the option's lowest value of 256 (0 = off; try 128). Tile packs are not affected. Less video memory and load time for less texture detail.");
        r.key("gpuPstateFeed", FLAG, "false", CLIENT, false, "gpuPstateFeed: with gpuPstateCtx, a feed-forward rung choice: GPU ms is fitted online from the frame's draw and bake counts (recursive least squares on the GPU timer's samples) and the rung goes up as soon as the predicted load of the frame just issued passes 85 % of the frame interval, without waiting for the second's p90. Needs a frame cap. Off by default.");
        r.key("reflexBoostAdaptive", FLAG, "false", CLIENT, false, "reflexBoostAdaptive: with reflexBoost, hold prefer-maximum-performance only while the GPU frame time is above 70 % of the frame interval and release it after 2 s under 50 %, so a menu, a pause or a light scene does not pin the clock. Needs a frame cap. Off by default.");
        r.key("luaJavaFastStubs", FLAG, "false", CLIENT, false, "luaJavaFastStubs: with luaJavaFastNumbers, a hidden class per exposed Java method reads the Lua arguments straight off the stack, unboxes numbers into primitive parameters and calls the method directly so the JIT can inline it. Only public methods of public classes; anything stock would convert or reject runs stock. Off by default.");
        r.key("vblankLockFrame", FLAG, "false", CLIENT, false, "vblankLockFrame: with vblankLock, the delay moves earlier: the render thread waits before it takes the next game frame (which opens the game thread's slot) until the next vblank minus the time a frame needs from release to swap (p95 of the last 120, plus 1 ms), so the frame starts on fresher input and still makes the flip. On X11 the vblank time comes from GLX_OML_sync_control when the driver has it (Mesa and NVIDIA), else from the last swap. Off by default.");
        r.key("texCompressGpu", FLAG, "false", CLIENT, false, "texCompressGpu: with texCompress, BC3 blocks are made by a compute shader on the graphics card at upload (OpenGL 4.3) instead of on the file pool threads, and uploaded straight from the buffer it writes to: no read-back, and the pool threads only decode. Levels under 8x8 and drivers without compute use the stock upload. Off by default.");
        r.key("devTexCompressGpuCheck", FLAG, "false", CLIENT, false, "devTexCompressGpuCheck: with texCompressGpu, the first 32 levels are read back and compared with the worker encoder's blocks; the first difference switches the GPU encoder off and logs where. Diagnostic.");
        r.key("rainTilesInstanced", FLAG, "false", CLIENT, false, "rainTilesInstanced: with rainTiles, rain and snow are drawn by one instanced GPU draw per texture over all screen cells (the cell origin from the instance number) from a vertex buffer packed once, instead of copying every particle into every cell and queueing ~90,000 quads. Needs OpenGL 3.3. A GL error in the first draw switches it off and the copies come back. Off by default.");
        r.key("borderlessBypass", FLAG, "false", CLIENT, false, "borderlessBypass: with borderlessFullscreen on or auto (X11), the window is not switched to a monitor window; it gets the compositor-bypass hint (_NET_WM_BYPASS_COMPOSITOR) instead, so a compositor that honours it unredirects the window and grants VRR without that window's focus and alt-tab quirks. Off by default.");
        r.key("luaIndexCache", FLAG, "false", CLIENT, false, "luaIndexCache: a method call on an instance that is not in the instance's own table walks the __index chain through the class tables; the answer is kept on the instance's metatable and reused until a table in the chain changes. A write to a class table flushes only the entries of that key (1,024 buckets), setmetatable in a constructor flushes nothing, and a function __index, debug mode or any foreign object keeps the stock walk. Needs the table rewrite. Off by default.");
        r.key("luaTickSlack", FLAG, "false", CLIENT, false, "luaTickSlack: with luaTickHz and a frame cap (needs slackWork), the due handlers of an event are admitted cheapest first while their measured costs fit the time left before the cap; the rest wait a frame (never past luaTickMaxStaleMs or the stale frame bound). Light frames run every due handler, heavy frames only those that fit. Off by default.");
        r.key("zombieSpawnSpread", FLAG, "false", CLIENT, false, "zombieSpawnSpread: single player; zombies the native population makes real in one step are created oldest first under a per-frame budget instead of all at once, so a horde arriving does not cost one long frame. Zombies near a player are created at once, none waits past 3 s, and the first 3 s after the load are created at once. The same zombies a few frames later; random draws shift in their sequence. Off by default.");
        r.key("zombieSpawnShells", NUM, "0", CLIENT, false, "zombieSpawnShells: with zombieSpawnSpread and slackWork (a frame cap), spare frame time keeps this many never-used zombies in the game's own reuse queue (made after the load window, single player), so a spawn takes one instead of constructing it. 0 builds none. Default 0.");
        r.key("burstGovernor", FLAG, "false", CLIENT, false, "burstGovernor: with zombieSpawnSpread, zombieModelAddBudgetUs and slackWork (a frame cap), a step that began more than 1 ms after the previous step's cap slot is heavy: queued zombies are then created under 150 microseconds (aged ones still come) and new zombie models are promoted only in every 4th heavy step, so the work moves to the lighter steps after. Off by default.");
        r.key("zombieLodDynamic", FLAG, "false", CLIENT, false, "zombieLodDynamic: the model cap (up to 510) and the blended-animation count (up to 20) follow one detail level: a median game step over 90 percent of the frame cap's budget lowers it (more the further over) and blocks climbing for 3 seconds, a p90 under 70 percent raises it a small step. Uncapped, the target is zombieLodUncappedFps (0 = stock detail). Off by default.");
        r.key("zombieLodUncappedFps", NUM, "0", CLIENT, false, "zombieLodUncappedFps: with zombieLodDynamic and no frame cap, the frame rate to hold (0 = stock detail).");
        r.key("zombieLodBand", NUM, "0", CLIENT, false, "zombieLodBand: with zombieLodDynamic, a zombie that already has its 3D model keeps it until it ranks this many places past the model cap, so a zombie at the edge does not swap between model and sprite every frame (0 = off, or the zombieLodPriced rule of a tenth of the cap, at least 5; 8 is a good value; 1 to 64).");
        r.key("zombieLodPriced", FLAG, "false", CLIENT, false, "zombieLodPriced: with zombieLodDynamic, the model cap is solved from a measured price instead of stepped from the frame time: the game-thread work each modelled zombie costs a frame is timed, and once a second the cap moves halfway to the number the unused frame budget buys. A zombie that already has its 3D model keeps it a tenth past the cap, so models do not swap back and forth. Render-thread model time is not in the price. Off by default.");
        r.key("animatorPipeline", FLAG, "false", CLIENT, false, "animatorPipeline: with animatorParallel, the workers take the zombies' animator tasks in queue order and the game thread replays each zombie's recorded animation events and runs its last piece as soon as that zombie's task has ended, instead of after the whole batch joined; the replay overlaps the workers' tail. Off by default.");
        r.key("zombieFirstSightSprite", FLAG, "false", CLIENT, false, "zombieFirstSightSprite: when a horde comes into view, the clothing composites of its zombies are built a few at a time (0.6 ms of render-thread time a frame, at least one) instead of all in the frame they are first drawn; a zombie that has to wait is not drawn that frame (the game's own not-ready state, no body sprite) and waits at most 250 ms; when the budget cannot clothe all waiting ones in that time, a frame builds the even share that can. A zombie already clothed once does not wait. Off by default.");
        r.key("devCompositeCensus", FLAG, "false", CLIENT, false, "devCompositeCensus: diagnostic, changes nothing: counts how often a zombie clothing texture blend repeats an earlier one exactly, and how many hold a random value, in the log.");
        r.key("compositeReuse", FLAG, "false", CLIENT, false, "compositeReuse: when a zombie's clothing texture blend has exactly the same inputs as one drawn earlier, the earlier texture is handed out again instead of drawing a second one (up to 24 are kept). Blends with a random shader value are always drawn. Off by default until the S6 A/B and a look check.");
        r.key("bodyModelCache", FLAG, "false", CLIENT, false, "bodyModelCache: a character's body model (male, female, skeleton) is kept with the descriptor it was worked out from and reused while that descriptor is the same object and nothing that could change the answer has been written (gender, skeleton flag, the body models' load). Animals and debug sessions are never kept. Off by default.");
        r.key("animBatchAsync", FLAG, "false", CLIENT, false, "animBatchAsync: with animBonesParallel, the bone batch of the postupdate loop is started and the game thread carries on with the frame; the batch is joined at the next frame's postupdate. A game-thread read of a zombie's bones that a worker is still building waits for that zombie only; a zombie no worker has started is computed on the spot. Off by default.");
        r.key("skinPalettePrecompute", FLAG, "false", CLIENT, false, "skinPalettePrecompute: with skinTransformsPrecompute, the worker that computed a model's skin matrices also keeps them as the floats of the matrix palette, stamped with the set's version, and the render preparation copies them in one bulk put instead of 16 single puts per matrix; a set recomputed since gets the stock stores. Same floats. Off by default.");
        r.key("fogDepthInPlace", FLAG, "false", CLIENT, false, "fogDepthInPlace: with fogPass, the scene depth is read where it is instead of copied first. If the scene's buffers do not allow it, the copy is used and the log says why. Needs a restart.");
        r.key("fogMaskCache", FLAG, "false", CLIENT, false, "fogMaskCache: which squares the heavy fog covers (outdoors, not in a room) is kept per chunk level instead of looked up for every square every frame. After a wall or roof change the fog can lag by fogMaskFrames frames. Needs a restart.");
        r.key("fogMaskFrames", NUM, "30", CLIENT, false, "fogMaskFrames: with fogMaskCache, a kept answer is looked up again after this many frames (1 to 600).");
        r.key("zombieAnimDistantFarTiles", NUM, "0", CLIENT, false, "zombieAnimDistantFarTiles: with zombieAnimDistantSkip, zombies farther than this use zombieAnimDistantFarEvery instead (0 = one tier only).");
        r.key("zombieAnimDistantFarEvery", NUM, "8", CLIENT, false, "zombieAnimDistantFarEvery: the update interval past zombieAnimDistantFarTiles.");
        r.key("zombieAnimDistantUnderLoad", FLAG, "false", CLIENT, false, "zombieAnimDistantUnderLoad: while qualityGovernor has the quality lowered, the distant distances move 6 tiles closer (not below 18) and the intervals grow by half.");
        r.key("zombieAnimDistantChasing", FLAG, "false", CLIENT, false, "zombieAnimDistantChasing: distant zombies that are chasing or thumping may skip too; attacking, hit, highlighted and aimed-at ones never do. You may see far chasers move less smoothly.");
        r.key("qualityVerifySteps", FLAG, "false", CLIENT, false, "qualityVerifySteps: with qualityGovernor, each step down is judged on the frames that follow it; one that does not cut the slow frames (p95 by 5 % or p99 by 10 %) is undone and no further step is tried for 30 s, then 120 s. A weak first step can then keep the stronger later ones from being reached.");
        r.key("softHeapAdaptive", FLAG, "false", CLIENT, false, "softHeapAdaptive: moves Java's soft heap limit (SoftMaxHeapSize, used by ZGC and Shenandoah) with loading and with the memory the game keeps in use, never above the maximum heap. A lower limit makes the collector work earlier; it can cost frame time.");
        r.key("hostMemGovernor", FLAG, "true", CLIENT, false, "hostMemGovernor: reads Linux/Proton /proc/meminfo and memory PSI every 500 ms; when host available RAM tightens, trims off-heap texture decode caps and direct buffer slabs without calling System.gc().");
        r.key("directBufFast", FLAG, "true", CLIENT, false, "directBufFast: replaces DirectBufferAllocator's global lock and O(N) ArrayList scan with a lock-free power-of-two native slab pool and O(1) live-byte accounting.");
        r.key("fileQueueFast", FLAG, "true", CLIENT, false, "fileQueueFast: replaces FileSystemImpl's O(N^2) priority-sorted ArrayList pending queue with O(1) 10-band priority FIFO buckets.");
        r.key("asyncChunkSave", FLAG, "true", CLIENT, false, "asyncChunkSave: offloads unloaded chunk disk saves from WorldStreamer onto a dedicated background writer thread so saving behind a driving car never stalls loading chunks ahead.");
        r.key("chunkPreRead", FLAG, "true", CLIENT, false, "chunkPreRead: predicts upcoming chunk coordinates 1.5-4 s ahead of a moving vehicle and pre-reads chunk files on background I/O threads into a bounded 32 MiB RAM cache.");
        r.key("drivingJoinFast", FLAG, "true", CLIENT, false, "drivingJoinFast: throttles redundant dirtyRecalcGridStackTime resets and coalesces PolygonalMap2 pathfinder wakeups while driving outdoors above 30 km/h.");
        r.key("bootSnapshot", FLAG, "true", CLIENT, false, "bootSnapshot: persists walked BootDirs mod directory tables keyed by a fast root/workshop fingerprint so warm boots skip walking disk trees.");
        r.key("wovenSkipRedone", FLAG, "true", CLIENT, false, "wovenSkipRedone: records applied FastTransform keys in woven.txt and skips redoing FastTransform on original game bytes when serving from woven.jar.");
        r.key("modMegapack", FLAG, "true", CLIENT, false, "modMegapack: memory-maps a single sorted content-addressed archive (mods.pzbpack) of mod .lua/.txt/.xml files to eliminate tens of thousands of Wine/Proton file-open syscalls on warm boots.");
        r.key("mipTailStreaming", FLAG, "true", CLIENT, false, "mipTailStreaming: tracks large (>=512 px) non-UI world/mod textures by last-bound frame, demoting cold textures under host memory pressure and asynchronously reloading them on next bind.");
        r.key("ghostChunk", FLAG, "true", CLIENT, false, "ghostChunk: two-phase chunk streaming while driving above 25 km/h; keeps visual shell immediate while deferring simulation hydration (stories, animals, grass, blood) for off-corridor chunks and discarding it if unloaded before approached.");
        r.key("kinematicCoast", FLAG, "true", CLIENT, false, "kinematicCoast: smoothly dead-reckons distant (>12 tiles) calm open-space zombies across collision-free horizons (4-20 frames), skipping full AI/state-machine ticks until horizon ends or player approaches.");
        r.key("zeroAllocArena", FLAG, "true", CLIENT, false, "zeroAllocArena: thread-local frame-resetting scratch arena for short-lived per-frame temporary arrays to reduce young-generation GC churn.");
        r.key("bindlessMdi", FLAG, "true", CLIENT, false, "bindlessMdi: GPU-driven translucent tile batching via GL_ARB_bindless_texture + GL_ARB_multi_draw_indirect + persistent buffer storage (OpenGL 4.4+; auto-disables cleanly on unsupported drivers).");
        r.key("texCompressLarge", FLAG, "false", CLIENT, false, "texCompressLarge: with texCompress, textures of at least 512x512 are also compressed when the game would upload them uncompressed (fonts, cursors, UI, icons, masks, noise and lookup tables are left alone). Saves video memory; compression is lossy.");
        r.key("texCompressBc7", FLAG, "false", CLIENT, false, "texCompressBc7: with texCompress, blocks are BC7 instead of BC3: the same memory, finer colour, slower to encode. Needs a graphics card with BPTC. Its blocks are not kept in texCompressDiskCache, and texCompressGpu stays off with it.");
        r.key("gcForced", FLAG, "false", CLIENT, false, "gcForced: asks Java for a full memory cleanup at the main menu, after a world loads, and when memory is tight. Each one can freeze the game briefly.");
        r.key("lugliCoord", FLAG, "true", CLIENT, false, "lugliCoord: with Lugli Optimizations or Lugli Fast Loading installed, each part both mods have runs on the faster side only (false: no coordination).");
        r.key("devLugliSide", TEXT, "", CLIENT, false, "devLugliSide: test arms only; comma list cluster=pzb|lugli (P, W, windgate, paeth, parse) overriding the verdict table.");
        r.key("chadCoord", FLAG, "true", CLIENT, false, "chadCoord: with Chad Optimizer installed, each part both mods have runs on one side only (false: no coordination).");
        r.key("devChadSide", TEXT, "", CLIENT, false, "devChadSide: test arms only; comma list all=pzb|chad or part=pzb|chad|keep overriding the verdict table.");
        r.key("luajitCoord", FLAG, "true", CLIENT, false, "luajitCoord: with pz-luajit installed (LuaJIT in place of the game's Lua engine), PZ Butter keeps out of its way: no AOT cache, the woven jar leaves the Lua engine classes out, and while it runs PZ Butter's own Lua engine parts stand aside (false: no coordination).");
        r.key("luajitMode", MODE, "auto", CLIENT, false, "luajitMode: whether pz-luajit runs (auto and on: it runs; off: PZ Butter switches it off from the next launch through Zomboid/pz-luajit.properties, and PZ Butter's own Lua engine runs instead). Shown only while pz-luajit is installed.");
        r.key("devLuajitSide", TEXT, "", CLIENT, false, "devLuajitSide: test arms only; pzb keeps PZ Butter's Lua engine keys on while pz-luajit runs (the shadowed classes' hooks stay off).");
        r.key("bootScreen", MODE, "butter", CLIENT, false, "bootScreen: whose loading-screen progress runs while Lugli Fast Loading is also installed (butter: PZ Butter's boot screen; lugli: Lugli's). The dropdown offers butter and lugli; set bootScreen=off in pzbutter.properties to run neither. Shown only while Lugli Fast Loading is installed.");
        // horde: the pz-horde crowd engine (adapted under its MIT licence; see src/pzbutter/horde/README.md).
        r.key("horde", FLAG, "false", CLIENT, false, "horde: the crowd engine (adapted from pz-horde, holydrug, MIT): adaptive zombie scheduling, shared bone work, an impostor atlas for far zombies and per-frame savings. Off until its in-game check has run on Build 42.23; true switches all its parts on (each has its own key below). false: every horde part acts as in the unmodded game.");
        r.key("hordeSched", FLAG, "true", CLIENT, false, "hordeSched: with horde, the adaptive crowd scheduler: per-zombie update periods, ranks and budgets, and the fast separate and sight paths. Replaces entityUpdateParallel, entityUpdatePipeline, schedulerClassifyParallel and playerLosParallel; set one of those explicitly to arm or disarm this module instead.");
        r.key("hordeOpen", FLAG, "true", CLIENT, false, "hordeOpen: with horde, opens the game members the horde code touches (access widening at the first class definition). Off only when the widening did not install.");
        r.key("hordeZState", FLAG, "true", CLIENT, false, "hordeZState: with horde, adds the per-zombie state slot (IsoZombie.horde$) the scheduler and atlas write to. Off when the class shape did not match.");
        r.key("hordeAnim", FLAG, "true", CLIENT, false, "hordeAnim: with horde, the shared bone work: one pose pass per animation with the pose cache, clips, slow-motion and skip paths. Replaces animBonesParallel, animBatchAsync, zombieAnimDistantSkip, zombieBoneSkipOffscreen, lazyPose and skinTransformsPrecompute; set one of those explicitly to arm or disarm this module instead.");
        r.key("hordeRender", FLAG, "true", CLIENT, false, "hordeRender: with horde, zombies on screen draw from a premultiplied impostor atlas instead of their full models when the atlas can keep up, depth-sorted, with shadow and flicker safeguards. Replaces hordeBatch, atlasBatch and atlasBatchFlush.");
        r.key("hordePerf", FLAG, "true", CLIENT, false, "hordePerf: with horde, the per-frame savings: retained HUD panels, vehicle animation skip, the weather mask, UI frame throttling, blood splat batching, mannequin and mipmap handling.");
        r.key("hordeTune", FLAG, "true", CLIENT, false, "hordeTune: with horde, the scheduler's tuning: the update budget levels and the negative-feedback periods.");
        r.key("hordePanels", FLAG, "true", CLIENT, false, "hordePanels: with hordePerf, HUD panels that drew nothing new since their last frame are drawn from their recorded draw list. Replaces uiRetained.");
        r.key("hordeCars", FLAG, "true", CLIENT, false, "hordeCars: with hordePerf, idle vehicles skip their animation-player update.");
        r.key("hordeMask", FLAG, "true", CLIENT, false, "hordeMask: with hordePerf, the weather fx mask draws only when its frame changed.");
        r.key("hordeTab", FLAG, "true", CLIENT, false, "hordeTab: with hordePerf, the game's own UI frame throttle runs with the crowd engine's budget.");
        r.key("hordeBlood", FLAG, "true", CLIENT, false, "hordeBlood: with hordePerf, blood splats dirty their chunk texture once per frame and render from the game's own path after one redraw. Replaces bloodRebakeCoalesceMs.");
        r.key("hordeDolls", FLAG, "true", CLIENT, false, "hordeDolls: with hordePerf, mannequin (clothing doll) model data is set once per draw.");
        r.key("hordeMips", FLAG, "true", CLIENT, false, "hordeMips: with hordePerf, texture loads ask for their mipmaps once, at the level the atlas keeps.");
        r.key("hordeBeasts", FLAG, "true", CLIENT, false, "hordeBeasts: with hordePerf, animals reuse the zombie atlas pages.");
        r.key("hordeEarly", FLAG, "true", CLIENT, false, "hordeEarly: with hordePerf, texture pages are requested before their first draw needs them.");
        r.key("hordeAtlas", FLAG, "true", CLIENT, false, "hordeAtlas: with hordeRender, the impostor atlas is on; false draws every zombie as its model.");
        r.key("hordeNear", FLAG, "false", CLIENT, false, "hordeNear: RAW: with hordeSched, the nearest zombies keep the game's own detail path. pz-horde ships this off; turning it on trades fidelity for speed.");
        r.key("hordeFar", FLAG, "false", CLIENT, false, "hordeFar: RAW: with hordeSched, far zombies take the lowest detail path. pz-horde ships this off.");
        r.key("hordeGibs", FLAG, "false", CLIENT, false, "hordeGibs: RAW: with hordeSched, gib (physics-object) postupdate is skipped for far zombies. pz-horde ships this off.");
        r.key("hordeMdl", FLAG, "false", CLIENT, false, "hordeMdl: RAW: with hordeRender, impostors draw with no model pass at all, even close up. pz-horde ships this off.");
        r.key("hordeHzLow", FLAG, "false", CLIENT, false, "hordeHzLow: RAW: with hordeSched, the pose rate of the farthest visible tier drops to its floor. pz-horde ships this off.");
        r.key("hordePose", FLAG, "true", CLIENT, false, "hordePose: with hordeSched, visible zombies get new poses at their tier's rate (15/10/5 per second); off, every pose runs in its zombie's update.");
        r.key("hordeGlide", FLAG, "true", CLIENT, false, "hordeGlide: with hordeSched, a zombie's step accumulated over its update period glides to its place instead of jumping.");
        r.key("hordeFast", FLAG, "true", CLIENT, false, "hordeFast: with horde, the game's per-call questions (state-machine component, remote/local, vehicle between) answer from the scheduler's cache instead of a map lookup.");
        r.key("hordeSee", FLAG, "true", CLIENT, false, "hordeSee: with hordeSched, a square's could-see/can-see answer is kept until the lighting or the square changes.");
        r.key("hordeTouch", FLAG, "true", CLIENT, false, "hordeTouch: with hordeSched, zombie touches with players, animals and pushable items are checked against a per-frame list instead of every object.");
        r.key("hordePush", FLAG, "true", CLIENT, false, "hordePush: with hordeSched, pushes between zombies run by elapsed time, not per frame, so the crowd spreads at the same pace at any frame rate.");
        r.key("hordeTurn", FLAG, "true", CLIENT, false, "hordeTurn: with hordeRender, an impostor's picture is re-baked at once when its model has turned too far; off, the turn arrives with the next scheduled bake.");
        r.key("hordeThin", FLAG, "true", CLIENT, false, "hordeThin: with hordeRender, a model's lights are recomputed once per half second while its picture stays the same.");
        r.key("hordeFirst", FLAG, "true", CLIENT, false, "hordeFirst: with hordeRender, zombies with no picture yet are ordered by distance, nearest first.");
        r.key("hordePack", FLAG, "true", CLIENT, false, "hordePack: with hordeBlood, a chunk redraw's blood splats after the first are drawn in one batch in the same shader state.");
        r.reserved("serverPathfinding", SERVER);
        r.reserved("serverSqliteAsyncSave", SERVER);
        r.reserved("serverUdpBuffers", SERVER);
        r.reserved("vehicleZoneKey", SERVER);
        LAYOUT = Collections.unmodifiableList(l);
        BY_NAME = Collections.unmodifiableMap(m);
    }

    private Keys() {}

    private record Reg(List<Object> l, Map<String, Key> m) {
        void key(String n, Type t, String d, Where w, boolean stock, String doc) {
            Key k = make(n, t, d, w, stock, doc);
            l.add(k);
            m.put(n, k);
        }

        void reserved(String n, Where w) { m.put(n, make(n, Type.FLAG, "false", w, false, null)); }
    }

    /** A key written as its own line in PZButter.properties: top keys and group switches, trade-offs that are not a parameter of another key, and options (an option with needs= is only in effect while its parent is on, its comment names the parent). */
    static boolean visible(Key k) {
        return k.doc() != null && !retired(k) && (k.kind() == Kind.TOP || k.kind() == Kind.TRADEOFF && (k.needs().isEmpty() || k.role() == Role.OPTION));
    }

    /** What a group's switch covers, as the settings file heading and the options page section say it. */
    static String groupTitle(Group g) {
        return switch (g) {
            case FRAME -> "Frame delivery and pacing";
            case SYSTEM -> "CPU, GPU and memory";
            case BOOT -> "Game start and world load";
            case LUA -> "Lua and mod handlers";
            case UI -> "Windows and menus";
            case RENDER -> "Rendering";
            case ENTITIES -> "Zombies, characters and animals";
            case SOUND -> "Sound";
            case WORLD -> "World streaming and saves";
            case ENGINE -> "Engine internals";
            case SERVER -> "Server and hosting";
            case MODS -> "Other mods";
            case TOP -> "PZ Butter";
            case DIAG -> "Logs and diagnostics";
            case DEV -> "Developer tools";
        };
    }

    /** Visible keys of one group in declaration order; TOP lists the top keys, switches included. */
    private static List<Key> visibleIn(Group g) {
        List<Key> r = new ArrayList<>();
        for (Object o : LAYOUT) if (o instanceof Key k && k.group() == g && visible(k)) r.add(k);
        return r;
    }

    /**
     * Renders the text a first run writes to PZButter.properties: the top keys (master switch, group switches,
     * overrides), then one section per group with its visible trade-offs. Every other key lives in overrides.
     */
    static String template() {
        StringBuilder b = new StringBuilder("# PZ Butter. Read at game start.\n#\n");
        for (Group g : Group.values()) {
            List<Key> ks = g == Group.TOP ? visibleIn(g) : visibleIn(g).stream().filter(k -> k.kind() == Kind.TRADEOFF).toList();
            if (ks.isEmpty()) continue;
            if (g != Group.TOP) b.append("#\n# ").append(groupTitle(g)).append(". Off with ").append(Overrides.groupSwitch(g)).append("=false.\n");
            for (Key k : ks) {
                if (!k.doc().isEmpty()) for (String d : k.doc().split("\n", -1)) b.append(d.isEmpty() ? "#" : "# " + d).append('\n');
                b.append(k.name()).append('=').append(k.dflt()).append('\n');
            }
        }
        return b.toString();
    }

    /** The unit switches and safe clear wins: set in PZButter.properties only, never on the options page. */
    static java.util.Set<String> offPage() {
        java.util.Set<String> safe = new java.util.HashSet<>(List.of("shaderBinaryCache", "inputLatch", "bindlessMdi"));
        for (Unit u : Unit.values()) safe.add(u.key());
        return safe;
    }

    /**
     * The options page, one row per line: "title<TAB>group<TAB>text" opens a section, "<type><TAB>id<TAB>group" is a
     * setting (flag, num or mode). User rule 2026-12-21: only numbers, modes, unsafe switches and trade-offs; the master,
     * group and unit switches and the safe clear wins are set in PZButter.properties only.
     */
    static String pageRows() {
        java.util.Set<String> safe = offPage();
        StringBuilder b = new StringBuilder("flag\thorde\tTOP\n");   // the crowd engine's one options-page switch; its sub-keys stay in the properties file
        for (Group g : Group.values()) {
            if (Overrides.groupSwitch(g) == null) continue;
            boolean titled = false;
            for (Key k : visibleIn(g)) {
                if (k.kind() != Kind.TRADEOFF || k.type() == Type.TEXT || safe.contains(k.name()) || k.name().startsWith("horde")
                        || k.name().equals("bootScreen") && !LugliCoord.flInstalled() || k.name().equals("luajitMode") && !LuajitCoord.present()) continue;
                if (!titled) b.append("title\t").append(g).append('\t').append(groupTitle(g)).append('\n');
                titled = true;
                b.append(k.type().name().toLowerCase(java.util.Locale.ROOT)).append('\t').append(k.name()).append('\t').append(g).append('\n');
            }
        }
        return b.toString();
    }
}
