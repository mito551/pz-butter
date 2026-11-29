package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** The startup order: one row per feature init, run in sequence by Main. One init that throws does not stop the rest. */
final class Features {
    record Feature(String name, Runnable init, String... after) {}

    private Features() {}

    private static Feature row(String name, Runnable init, String... after) { return new Feature(name, init, after); }

    static final List<Feature> ALL = List.of(
        row("ModCompat", ModCompat::init),
        row("PatchTable", PatchTable::init),
        row("FrameClock", FrameClock::init),
        row("SpikeContext", SpikeContext::init),
        row("Spans", Spans::init),
        row("StallCapture", StallCapture::init),
        row("PresentLog", PresentLog::init),
        row("LimiterSleep", LimiterSleep::init),
row("SlackWork", SlackWork::init),
row("LuaTick", LuaTick::init),
row("JvmJson", JvmJson::init),
        row("CpuPatches", CpuPatches::init),
        row("RenderIdle", RenderIdle::init),
        row("InputLatch", InputLatch::init),
        row("SwapHold.serveDuringWait", () -> { if (InputLatch.latch) SwapHold.serveDuringWait = DeliveryPatches::serveInputRequest; }, "InputLatch"),
        row("Vrr", Vrr::init),
        row("SwapHold", SwapHold::init),
        row("Caps", Caps::init),
        row("GpuQueue", GpuQueue::init),
        row("Reflex", Reflex::init),
        row("VblankLock", VblankLock::init),
        row("CursorLatch", CursorLatch::init),
        row("AimHold", AimHold::init),
        row("status", () -> { Log.say("" + Settings.VERSION + ", enabled=" + Settings.enabled); Log.say("workers: " + Preload.status()); FastTransform.report("fast: "); if (Settings.flag("devCensus")) Log.say("census: " + Census.status()); }),
        row("LuaBudget", LuaBudget::init),
        row("LuaFast", LuaFast::init),
        row("LuaPattern", LuaPattern::init),
        row("LuaZombie", LuaZombie::init),
        row("ChunkSlack", ChunkSlack::init),
        row("RecalcPool", RecalcPool::init),
        row("CenterFirst", CenterFirst::init),
        row("JoinSteps", JoinSteps::init),
        row("ChunkDump", ChunkDump::init),
        row("BootFast", BootFast::init),
        row("TileDefs", TileDefs::init),
        row("LuaTiming", LuaTiming::init),
        row("HitchSampler", HitchSampler::init),
        row("ServerTick", ServerTick::init),
        row("CellSpread", CellSpread::init),
        row("NetStats", NetStats::init),
        row("ServerPatches.initNioPool", ServerPatches::initNioPool),
        row("StallProbe", StallProbe::init),
        row("LuaGate", LuaGate::init),
        row("LuaPatches.initPoolPut", LuaPatches::initPoolPut),
        row("LuaPatches.initBodyLoc", LuaPatches::initBodyLoc),
        row("LuaPatches.initWalk", LuaPatches::initWalk),
        row("LuaPatches.initBp", LuaPatches::initBp),
        row("LuaPatches.initTa", LuaPatches::initTa),
        row("LuaPatches.initLi", LuaPatches::initLi),
        row("LuaPatches.initInv", LuaPatches::initInv),
        row("UiPatches.initPlain", UiPatches::initPlain),
        row("UiPatches.initSkip", UiPatches::initSkip),
        row("ModelPatches.initSkinnedUniform", ModelPatches::initSkinnedUniform),
        row("ScriptPatches.initOnce", ScriptPatches::initOnce),
        row("ScriptPatches.initKept", ScriptPatches::initKept),
        row("ScriptPatches.initMiss", ScriptPatches::initMiss),
        row("FrameBatch", FrameBatch::init),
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
        row("RuntimePatches", RuntimePatches::init),
        row("Cores", Cores::init),
        row("CoreIsolate", CoreIsolate::init),
        row("GpuPstateCtx", GpuPstateCtx::init),
        row("LuaFastCall", LuaFastCall::init),
        row("LuaIndex", LuaIndex::init),
        row("GpuPatches", GpuPatches::init),
        row("GpuPatches.initBindCache", GpuPatches::initBindCache),
        row("GpuPatches.initUc", GpuPatches::initUc),
        row("GpuPatches.initTc2", GpuPatches::initTc2),
        row("GlCounts", GlCounts::init),
        row("Telemetry", Telemetry::init),
        row("LuaBoundary", LuaBoundary::init, "Telemetry"),
        row("LoadFixes", LoadFixes::init),
        row("LotRead", LotRead::init),
        row("Quality", Quality::init, "Telemetry"),
        row("ModScanPatches", ModScanPatches::init),
        row("ModReadAhead", ModReadAhead::init),
        row("GpuPstate", GpuPstate::init),
        row("ModWatch", ModWatch::init),
        row("ShaderReuse", ShaderReuse::init),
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
        row("HotSaveWarm", HotSaveWarm::init),
        row("FileKnobs", FileKnobs::init),
        row("TexCompress", TexCompress::init),
        row("TexPatches", TexPatches::init),
        row("CharacterTexPatches", CharacterTexPatches::init),
        row("EnumPatches", EnumPatches::init),
        row("GpuOverTarget", GpuOverTarget::init),
        row("UiTiming", UiTiming::init),
        row("UiCensus", UiCensus::init),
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
        row("CameraPatches", CameraPatches::init),
        row("DriveTrace", DriveTrace::init),
        row("ClockPatches", ClockPatches::init),
        row("WindowPump", WindowPump::init),
        row("LightChecks", LightChecks::init),
        row("LightingPatches", LightingPatches::init),
        row("FramePhase", FramePhase::init),
        row("GetterMemo", GetterMemo::init),
        row("PZButterSquares", PZButterSquares::init),
        row("GridGate", GridGate::init),
        row("Cutaways", Cutaways::init),
        row("BakeHold", BakeHold::init),
        row("Weather", Weather::init),
        row("ChunkTrees", ChunkTrees::init),
        row("BakeMisc", BakeMisc::init),
        row("EdgeTest", EdgeTest::init),
        row("TranslucentBake", TranslucentBake::init),
        row("ZoomEase", ZoomEase::init),
        row("AudioLimiter", AudioLimiter::init),
        row("RemoteVehicles", RemoteVehicles::init),
        row("SoundPatches.onFmodInit", SoundPatches::onFmodInit),
        row("LuaPatches.flags", () -> { LuaPatches.uiLuaFast = Settings.flag("uiLuaFast"); LuaPatches.modOptionsFast = Settings.flag("modOptionsFast"); }),
        row("LuaGlobals", LuaGlobals::init),
        row("DistributionInsert", DistributionInsert::init),
        row("SquareDefer", SquareDefer::init),
        row("ChunkSave", () -> ChunkSave.guard.arm()),
        row("PathCase", () -> PathCase.guard.arm()),
        row("MeshFree", () -> MeshFree.guard.arm()),
        row("LoaderMips", () -> LoaderMips.guard.arm()),
        row("TexDiskCache", TexDiskCache::init));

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
