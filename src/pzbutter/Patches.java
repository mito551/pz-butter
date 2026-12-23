package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

@Uses({"luaEngine", "logs", "luaBudget", "luaBoundary", "luaTiming", "present", "bakes", "lighting", "cutaway", "sound", "ui", "uiTiming", "uiCensus", "uiRetainCheck", "entityTiming", "spikeContext", "spikeThresholdMs", "spikeContextWindowMs", "hitchSampler", "stallProbe", "qualityGovernor", "slackWork", "lootDefer"})
@On(Threads.Kind.ANY)
public final class Patches {
    private Patches() {}

    /** Non-zombie frame-end housekeeping (game thread): second-pass retransforms, dev marks/scenes, GC fixes, and streaming stats. */
    public static void onFrameEnd() {
        if (ZbAccess.secondPass) ZbAccess.retransformSecondPass();
        DevMarks.poll();
        if (SceneDriver.sceneSet()) SceneDriver.tick(System.currentTimeMillis());
        if (DevAutoBoot.active()) DevAutoBoot.tick();
        if (RuntimeFixes.gcGuard.on && Threads.main()) {
            try { RuntimeFixes.tick(System.nanoTime()); }
            catch (Throwable t) { RuntimeFixes.gcGuard.fail(t); }
        }
        if (StreamPatches.wanted() && Threads.main()) {
            try { StreamPatches.tick(System.nanoTime()); }
            catch (Throwable t) { Log.say("stream stats failed: " + t); }
        }
    }

    /** Dedicated server: once per server tick (the client's counter is Frame below). */
    @Patch(className = "zombie.gameStates.IngameState", methodName = "update")
    @On(Threads.Kind.ANY)   // the server tick thread is its main thread; Threads.main() is the client's render-owner check
    public static class ServerGameTick {
        @Patch.OnEnter
        public static void enter() { if (zombie.network.GameServer.server) LuaBudget.serverTick(); }
    }

    @Patch(className = "zombie.GameWindow", methodName = "frameStep")
    @On(Threads.Kind.MAIN)
    @Uses({"arrivalCatchupBurst", "luaEngine", "logs", "luaBudget", "luaBoundary", "luaTiming", "present", "bakes", "lighting", "cutaway", "sound", "ui", "uiTiming", "uiCensus", "uiRetainCheck", "entityTiming", "spikeContext", "spikeThresholdMs", "spikeContextWindowMs", "hitchSampler", "stallProbe", "qualityGovernor", "slackWork", "lootDefer", "animatorParallel", "chunkPreRead", "corePlacement", "devAutoContinue", "devBakeRecordCheck", "devBorderBitsCheck", "devCensus", "devMark", "devPairMemoCheck", "devRagdollGateCheck", "devRecalcDeferCheck", "devScene", "devStates", "devViewpoint", "devWovenCheck", "devZoom", "entityUpdatePipeline", "frameThreads", "gcForced", "nativeMemTrim", "luaMinuteSpread", "ghostChunk", "glCounters", "handoffBorderBits", "handoffLinkDefer", "handoffPairMemo", "handoffRecalcFast", "hostMemGovernor", "hotsaveIntervalSec", "hotsaveSlack", "hotsaveStaged", "lootDeferNear", "modClassReadAhead", "modMegapack", "parallel", "softHeapAdaptive", "spikeSpans", "stallCapture", "telemetryLevel", "vehicleAnimIdleSkip", "wake", "workers", "wovenJarMods", "zeroAllocArena", "zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    public static class Frame {
        @Patch.OnEnter
        public static void enter() {
            if (!Settings.enabled) { FrameClock.enter(); return; }
            LuaPatches.onFrameYield(); DeliveryPatches.onFrameGate(); FrameClock.enter(); DeliveryPatches.onFrameStarted(); LuaBudget.frameStart();
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { /* C-383: enabled=false runs the harness only */ if (!Settings.enabled) { FrameClock.exit(); Patches.onFrameEnd(); return; } FrameClock.exit(); DeliveryPatches.onFrameEnd(); LuaBudget.frameEnd(); LuaBoundary.frameEnd(); LuaPatches.onFrameEndFiles(); Quality.onFrame(); MemoryCare.onFrame(); LogPatches.onFrameEnd(); Patches.onFrameEnd(); ZombiePatches.onFrameEnd(); if (LuaZombie.on) try { LuaZombie.frameEnd(System.nanoTime()); } catch (Throwable t) { LuaZombie.on = false; } /*@dev*/ if (Census.guard.on) Census.frameEnd(System.nanoTime()); /*@end*/ }
    }
}
