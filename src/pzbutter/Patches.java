package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

@Uses({"luaEngine", "logs", "luaBudget", "luaBoundary", "luaTiming", "present", "bakes", "lighting", "cutaway", "sound", "ui", "uiTiming", "uiCensus", "uiRetainCheck", "entityTiming", "spikeContext", "spikeThresholdMs", "spikeContextWindowMs", "hitchSampler", "stallProbe", "qualityGovernor", "slackWork", "lootDefer"})
@On(Threads.Kind.ANY)
public final class Patches {
    private Patches() {}

    /** The harness at the end of a frame (game thread): second-pass retransforms, dev marks and scenes. */
    public static void onFrameEnd() {
        if (ZbAccess.secondPass) ZbAccess.retransformSecondPass();
        DevMarks.poll();
        if (SceneDriver.sceneSet()) SceneDriver.tick(System.currentTimeMillis());
        if (DevAutoBoot.active()) DevAutoBoot.tick();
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
    @Uses({"arrivalCatchupBurst", "luaEngine", "luaBudget", "ui", "uiRetainCheck", "spikeContext", "lootDefer", "animatorParallel", "chunkPreRead", "corePlacement", "devAutoContinue", "devBakeRecordCheck", "devIsometric", "devMark", "devRagdollGateCheck", "devScene", "devStates", "devViewpoint", "devWovenCheck", "devZoom", "entityUpdatePipeline", "frameThreads", "ghostChunk", "glCounters", "hostMemGovernor", "mipTailStreaming", "modClassReadAhead", "modMegapack", "spikeSpans", "stallCapture", "telemetryLevel", "wovenJarMods", "zeroAllocArena"})   // the end-of-frame steps bring their own keys (HolderKeys.frameEnd)
    public static class Frame {
        @Patch.OnEnter
        public static void enter() {
            if (!Settings.enabled) { FrameClock.enter(); return; }
            LuaPatches.onFrameYield(); DeliveryPatches.onFrameGate(); FrameClock.enter(); DeliveryPatches.onFrameStarted(); LuaBudget.frameStart();
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() {
            FrameClock.exit();
            if (Settings.enabled) FrameEnd.run();   // the features' steps, each joined from its own file
            Patches.onFrameEnd();   // C-383: the harness runs with enabled=false too
        }
    }
}
