package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** The startup order: one row per feature init, run in sequence by Main. One init that throws does not stop the rest.
 *  <p>F-011 contract: init happens from ALL and from inside other inits. A feature whose init needs another must call
 *  {@link #run} for it from its own init, and the callee must not also be a row in ALL (or it would init twice).
 *  {@code after} is an ordering assertion pinned by ArchTest.featuresAfter, not a scheduler: start ignores it. */
final class Features {
    record Feature(String name, Runnable init, String... after) {}

    private Features() {}

    private static Feature row(String name, Runnable init, String... after) { return new Feature(name, init, after); }

    static final List<Feature> ALL = List.of(
        row("ModCompat", ModCompat::init),
        row("Horde", Features::horde, "ModCompat"),
        row("ModCallSites", ModCallSites::init),   // Plan 38c M4: before mod jars load (ZombieBuddy loads the non-preload ones at game start)
        row("ModCompat.reportPatchTable", ModCompat::reportPatchTable),
        row("FrameClock", FrameClock::init),
        row("SpikeContext", SpikeContext::init),
        row("Spans", Spans::init),
        row("StallCapture", StallCapture::init),
        row("PresentLog", PresentLog::init),
        row("FramePacer", FramePacer::init, "PresentLog"),
row("SlackWork", SlackWork::init),
row("LuaTick", LuaTick::init),
row("JvmJson", JvmJson::init),
        row("CpuPatches", CpuPatches::init),
        row("DisplayPolicy", DisplayPolicy::init, "PresentLog"),
        row("GpuQueue", GpuQueue::init),
        row("ReflexBoost", ReflexBoost::init),
        row("CursorLatch", CursorLatch::init),
        row("DeliveryPatches.initAimHold", DeliveryPatches::initAimHold),
        row("status", () -> { Log.say("" + Settings.VERSION + ", enabled=" + Settings.enabled); Log.say("workers: " + Preload.status()); FastTransform.report("fast: "); /*@dev*/ if (Settings.flag("devCensus")) Log.say("census: " + Census.status()); /*@end*/ }),
        row("LuaBudget", LuaBudget::init),
        row("KahluaRuntime.initFast", KahluaRuntime::initFast),
        row("LuaPattern", LuaPattern::init),
        row("LuaZombie", LuaZombie::init),
        row("ChunkSlack", ChunkSlack::init),
        row("RecalcPool", RecalcPool::init),
        row("CenterFirst", CenterFirst::init),
        row("JoinSteps", JoinSteps::init),
        row("ChunkDump", ChunkDump::init),   // @dev
        row("TextureCap", TextureCap::init),
        row("IntroSkip", IntroSkip::init),
        row("LoadScreen", LoadScreen::init),
        row("AtlasPrewarm", AtlasPrewarm::init),
        row("TileDefs", TileDefs::init),
        row("LuaTiming", LuaTiming::init, "FrameClock"),
        row("HitchSampler", HitchSampler::init),   // @dev
        row("ServerTick", ServerTick::init),
        row("CellSpread", CellSpread::init),
        row("NetStats", NetStats::init),   // @dev
        row("ServerPatches.initNioPool", ServerPatches::initNioPool),
        row("StallProbe", StallProbe::init),   // @dev
        row("LuaGate", LuaGate::init),
        row("KahluaRuntime.initPoolPut", KahluaRuntime::initPoolPut),
        row("KahluaRuntime.initBodyLoc", KahluaRuntime::initBodyLoc),
        row("KahluaRuntime.initWalk", KahluaRuntime::initWalk),
        row("KahluaRuntime.initBp", KahluaRuntime::initBp),
        row("KahluaRuntime.initTa", KahluaRuntime::initTa),
        row("KahluaRuntime.initLi", KahluaRuntime::initLi),
        row("KahluaRuntime.initInv", KahluaRuntime::initInv),
        row("UiPatches.initPlain", UiPatches::initPlain),
        row("UiPatches.initSkip", UiPatches::initSkip),
        row("ModelPatches.initSkinnedUniform", ModelPatches::initSkinnedUniform),
        row("ScriptPatches.initOnce", ScriptPatches::initOnce),
        row("ScriptPatches.initKept", ScriptPatches::initKept),
        row("ScriptPatches.initMiss", ScriptPatches::initMiss),
        row("FrameBatch", FrameBatch::init, "LuaGate"),
        row("AnimBatch", AnimBatch::init),
        row("UpdateBatch", UpdateBatch::init),
        row("PipeBatch", PipeBatch::init),
        row("PlayerLos", PlayerLos::init),
        row("SkinPre", SkinPre::init),
        row("SepBatch", SepBatch::init),
        row("PostBatch", PostBatch::init),
        row("ActionBatch", ActionBatch::init),
        row("LuaFiles", LuaFiles::init),
        row("LogDedupe", LogDedupe::init),
        row("LogPatches.initQuiet", LogPatches::initQuiet),
        row("LogPatches.initErrorBox", LogPatches::initErrorBox),
        row("ZombiePatches", ZombiePatches::init),
        row("DevMarks", DevMarks::init),
        row("SceneDriver", SceneDriver::init),
        row("DevAutoBoot", DevAutoBoot::init),
        row("RuntimePatches", RuntimePatches::init),
        row("Cores", Cores::init),
        row("CoreIsolate", CoreIsolate::init),
        row("GpuPstateCtx", GpuPstateCtx::init),
        row("LuaFastCall", LuaFastCall::init),
        row("LuaIndex", LuaIndex::init),
        row("ZombieSpawn", ZombieSpawn::init),
        row("ZombieSight", ZombieSight::init),
        row("CompositeCensus", CompositeCensus::init),   // @dev
        row("CompositeReuse", CompositeReuse::init),
        row("VboRunCensus", VboRunCensus::init),
        row("GlAttribProbe", GlAttribProbe::init),
        row("BodyModel", BodyModel::init),
        row("GpuPatches", GpuPatches::init),
        row("GlShadow.initUc", GlShadow::initUc),
        row("GlShadow.initTc2", GlShadow::initTc2),
        row("GlCounts", GlCounts::init),
        row("Telemetry", Telemetry::init, "GlCounts"),
        row("LuaBoundary", LuaBoundary::init, "Telemetry"),
        row("LoadFixes", LoadFixes::init),
        row("BootScreen", BootScreen::init),
        row("LotRead", LotRead::init),
        row("Quality", Quality::init, "Telemetry"),
        row("MemoryCare", MemoryCare::init),
        row("ModScanPatches", ModScanPatches::init),
        row("ModReadAhead", ModReadAhead::init),
        row("GpuPstate", GpuPstate::init),
        row("ModWatch", ModWatch::init),

        row("DemandPrio", DemandPrio::init),
        row("QueryCache", QueryCache::init),
        row("StringPool", StringPool::init),
        row("TileJit", TileJit::init),
        row("ShaderReuse", ShaderReuse::init),
        row("ShaderBinaryCache", ShaderBinaryCache::init),
        row("ShaderEdits", ShaderEdits::init),
        row("ModelPatches", ModelPatches::init),
        row("ModelPatches.initAnimFolder", ModelPatches::initAnimFolder),
        row("ModelPatches.initAnimScope", ModelPatches::initAnimScope),
        row("ModelPatches.initMask", ModelPatches::initMask),
        row("ModelPatches.initPath", ModelPatches::initPath),
        row("ModelPatches.initATP", ModelPatches::initATP),
        row("WorldPatches.initDoorNpe", WorldPatches::initDoorNpe),
        row("ChunkPatches.initChunkZExtents", ChunkPatches::initChunkZExtents),
        row("ChunkPatches.initFboChunkMisc", ChunkPatches::initFboChunkMisc),
        row("ChunkPatches.initHotLoops", ChunkPatches::initHotLoops),
        row("VehicleZones", VehicleZones::init),
        row("ScriptComments", ScriptComments::init),
        row("TileGeo", TileGeo::init, "ScriptComments"),
        row("HotSaveWarm", HotSaveWarm::init),
        row("FileKnobs", FileKnobs::init),
        row("TexCompress", TexCompress::init),
        row("TexPatches", TexPatches::init),
        row("CharacterTexPatches", CharacterTexPatches::init),
        row("EnumPatches", EnumPatches::init),
        row("UiTiming", UiTiming::init),
        row("UiCensus", UiCensus::init, "UiTiming"),
        row("UiRetain", UiRetain::init),
        row("UiTick", UiTick::init),
        row("TextWidths", TextWidths::init),
        row("MapFast", MapFast::init),
        row("SoundTick", SoundTick::init),
        row("WorldSounds", WorldSounds::init),
        row("SoundFixes", SoundFixes::init),
        row("VehiclePatches", VehiclePatches::init),
        row("MpClientPatches.initDropItems", MpClientPatches::initDropItems),
        row("StreamPatches", StreamPatches::init),
        row("RecalcMemo", RecalcMemo::init),
        row("RecalcDefer", RecalcDefer::init),
        row("PairMemo", PairMemo::init),
        row("EdgeBits", EdgeBits::init),
        row("BorderBits", BorderBits::init),
        row("CameraPatches", CameraPatches::init),
        row("DriveTrace", DriveTrace::init),   // @dev
        row("ClockPatches", ClockPatches::init),
        row("WindowPump", WindowPump::init),
        row("LightChecks", LightChecks::init),
        row("LightingPatches", LightingPatches::init),
        row("PZButterSquares", PZButterSquares::init),
        row("GridGate", GridGate::init),
        row("Cutaways", Cutaways::init),
        row("BakeHold", BakeHold::init),
        row("Weather", Weather::init),
        row("WeatherFxScale", WeatherFxScale::init),
        row("ChunkTrees", ChunkTrees::init),
        row("BakeMisc", BakeMisc::init),
        row("EdgeTest", EdgeTest::init),
        row("TranslucentBake", TranslucentBake::init),
        row("ZoomEase", ZoomEase::init),
        row("AudioLimiter", AudioLimiter::init),
        row("RemoteVehicles", RemoteVehicles::init),
        row("SoundPatches.onFmodInit", SoundPatches::onFmodInit, "AudioLimiter"),
        row("LuaPatches.flags", () -> { LuaPatches.uiLuaFast = Settings.flag("uiLuaFast"); LuaPatches.modOptionsFast = Settings.flag("modOptionsFast"); }),
        row("LuaGlobals", LuaGlobals::init),
        row("DistributionInsert", DistributionInsert::init),
        row("SquareDefer", SquareDefer::init),
        row("ChunkSave", () -> ChunkSave.guard.arm()),
        row("PathCase", () -> PathCase.guard.arm()),
        row("GrassTrailGuard", () -> GrassTrailGuard.guard.arm()),
        row("JoinStall", () -> JoinStall.guard.arm()),
        row("ArrivalBurst", () -> ArrivalBurst.guard.arm()),
        row("TexQuality", () -> TexQuality.guard.arm()),
        row("LuaChecksumSkip", () -> LuaChecksumSkip.guard.arm()),
        row("MeshFree", () -> MeshFree.guard.arm()),
        row("LoaderMips", () -> LoaderMips.guard.arm()),
        row("TexDiskCache", TexDiskCache::init),
        row("DrawRecorder", DrawRecorder::init),   // @dev
        row("DirectBufFast", DirectBufFast::init),
        row("FileQueueFast", FileQueueFast::init),
        row("HostMemGovernor", HostMemGovernor::init),
        row("AsyncChunkSave", AsyncChunkSave::init),
        row("ChunkPreRead", ChunkPreRead::init),
        row("DrivingJoinFast", DrivingJoinFast::init),
        row("BootSnapshot", BootSnapshot::init),
        row("ModMegapack", ModMegapack::init),
        row("MipTailStreaming", MipTailStreaming::init),
        row("GhostChunk", GhostChunk::init),
        row("KinematicCoast", KinematicCoast::init),
        row("ZeroAllocArena", ZeroAllocArena::init),
        row("BindlessMdi", BindlessMdi::init),
        row("NativeLeakFixes", NativeLeakFixes::init),
        row("WorldExitCleanup", WorldExitCleanup::init),
        row("ServerLeakFixes", ServerLeakFixes::init),
        row("FboPoolTrim", FboPoolTrim::init),
        row("RenderPoolFixes", RenderPoolFixes::init),
        row("ProcessItemsFast", ProcessItemsFast::init),
        row("MetaGridBounds", MetaGridBounds::init),
        row("BasementsFast", BasementsFast::init),
        row("XmlShare", XmlShare::init),
        row("TranslatorFast", TranslatorFast::init),
        row("WorldMapFast", WorldMapFast::init),
        row("FontReuse", FontReuse::init),
        row("LightCheckFast", LightCheckFast::init),
        row("MissingFileFast", MissingFileFast::init),
        row("DebugDumpSkip", DebugDumpSkip::init),
        row("VisPolyOrphan", VisPolyOrphan::init),
        row("ZombieParseFast", ZombieParseFast::init),
        row("ServerTickFast", ServerTickFast::init),
        row("EmptyTick", EmptyTick::init),
        row("MinuteSpread", MinuteSpread::init),
        row("RegionNullGuard", RegionNullGuard::init),
        row("PoolReturnGuard", PoolReturnGuard::init),
        row("LogBuffer", LogBuffer::init),
        row("VehicleAskOnce", VehicleAskOnce::init),
        row("NetSendNow", NetSendNow::init),
        row("ApplianceIdle", ApplianceIdle::init),
        row("EmptyPairs", EmptyPairs::init),
        row("TileValues", TileValues::init),
        row("MapCells", MapCells::init),
        row("RecipeItems", RecipeItems::init),
        row("AnimReload", AnimReload::init),
        row("ChecksumFiles", ChecksumFiles::init),
        row("WornSlot", WornSlot::init),
        row("ZombieAuthGuard", ZombieAuthGuard::init),
        row("ZoneOutfit", ZoneOutfit::init),
        row("ModDataGrow", ModDataGrow::init),
        row("SafehouseMember", SafehouseMember::init),
        row("SaveNoPause", SaveNoPause::init),
        row("ServerQuitFast", ServerQuitFast::init),
        row("NativeTrim", NativeTrim::init),
        row("FakeDead", FakeDead::init),
        row("ChunkEdge", ChunkEdge::init),
        row("AnimRecorderIdle", AnimRecorderIdle::init),
        row("ChatShowing", ChatShowing::init),
        row("KnownRecipes", KnownRecipes::init),
        row("DeadBodyFast", DeadBodyFast::init),
        row("ChunkCrcFast", ChunkCrcFast::init),
        row("BloodCull", BloodCull::init),
        row("StatIdleGate", StatIdleGate::init),
        row("VehicleParkedSync", VehicleParkedSync::init),
        row("MpStreamWake", MpStreamWake::init),
        row("PlayerSaveBuf", PlayerSaveBuf::init),
        row("MapVisitedUpload", MapVisitedUpload::init),
        row("GlRestoreBatch", GlRestoreBatch::init),
        row("BlendAttribCache", BlendAttribCache::init),
        row("WhitelistIndex", WhitelistIndex::init),
        row("EnumValuesCache", EnumValuesCache::init));

    /** The horde parts start as one row; {@link #run} keeps their failures apart. */
    private static void horde() {
        run("HordeCore", pzbutter.horde.HordeCore::init);
        run("HordeSched", pzbutter.horde.Sched::init);
        run("HordeAnim", pzbutter.horde.Bones::init);
        run("HordeRender", pzbutter.horde.Crowd::init);
        run("HordePerf", pzbutter.horde.HordePerfPatches::init);
    }

    /** Runs one init; on a Throwable logs one line and switches off every guard this call turned on. */
    static boolean run(String name, Runnable init) {
        List<Guard> before = new ArrayList<>();
        for (Guard g : Guard.ALL) if (g.on) before.add(g);
        try {
            init.run();
            return true;
        } catch (Throwable t) {
            try {
                Log.say(name + ": init failed: " + t);
                for (Guard g : Guard.ALL) if (g.on && !before.contains(g)) {
                    try { g.off(); } catch (Throwable ignored) { }   // one trip action failing must not keep the other guards on
                }
            } catch (Throwable ignored) { }
            return false;
        }
    }

    static void start(List<Feature> list) {
        for (Feature f : list) run(f.name(), f.init());
    }
}
