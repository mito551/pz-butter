package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

@Uses({"luaEngine", "logs", "luaBudget", "luaBoundary", "luaTiming", "present", "bakes", "lighting", "cutaway", "sound", "ui", "uiTiming", "uiCensus", "uiRetainCheck", "entityTiming", "spikeContext", "spikeThresholdMs", "spikeContextWindowMs", "hitchSampler", "stallProbe", "qualityGovernor", "slackWork"})
@On(Threads.Kind.ANY)
public final class Patches {
    private Patches() {}

    @Patch(className = "zombie.GameWindow", methodName = "frameStep")
    @On(Threads.Kind.MAIN)
    public static class Frame {
        @Patch.OnEnter
        public static void enter() { LuaPatches.onFrameYield(); DeliveryPatches.onFrameGate(); FrameClock.enter(); DeliveryPatches.onFrameStarted(); LuaBudget.frameStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { FrameClock.exit(); DeliveryPatches.onFrameEnd(); LuaBudget.frameEnd(); LuaBoundary.frameEnd(); LuaPatches.onFrameEndFiles(); Quality.onFrame(); MemoryCare.onFrame(); LogPatches.onFrameEnd(); ZombiePatches.onFrameEnd(); if (LuaZombie.on) try { LuaZombie.frameEnd(System.nanoTime()); } catch (Throwable t) { LuaZombie.on = false; } if (Census.guard.on) Census.frameEnd(System.nanoTime()); }
    }
}
