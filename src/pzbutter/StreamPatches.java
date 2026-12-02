package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import me.zed_0xff.zombie_buddy.Patch.OnExit;

@On(Threads.Kind.ANY)
public final class StreamPatches {
    private StreamPatches() {}

    public static final Guard hotsaveGuard = new Guard("hotsaveIntervalSec");
    public static final Guard hotsaveFlagGuard = new Guard("hotsaveFlagIntervalSec");

    // ancillary-save gate; only ChunkSaveWorker.Update's thread calls it (the counts are read for the minute line)
    private static long ancillaryPeriodNs, ancillaryLastNs;
    private static boolean ancillarySaved;
    static volatile int ancillaryRan, ancillarySkipped;

    public static void init() {
        Features.run("ChunkPacer", ChunkPacer::init);
        Features.run("StreamWake", StreamWake::init);
        try {
            int sec = Settings.num("hotsaveIntervalSec", 0, 0, 600);
            ancillaryPeriodNs = sec * 1_000_000_000L;
            hotsaveGuard.on = Settings.enabled && sec > 0;
        } catch (Throwable t) {
            hotsaveGuard.fail(t);
            hotsaveGuard.on = false;
        }
        try {
            HotSaveStages.guard.arm();
        } catch (Throwable t) {
            HotSaveStages.guard.fail(t);
        }
        try {
            HotSaveSlack.guard.arm();
        } catch (Throwable t) {
            HotSaveSlack.guard.fail(t);
        }
        try {
            hotsaveFlagGuard.on = Settings.enabled && Settings.num("hotsaveFlagIntervalSec", 0, 0, 600) > 0;
        } catch (Throwable t) {
            hotsaveFlagGuard.fail(t);
            hotsaveFlagGuard.on = false;
        }
    }

    /** True: skip this HotsaveAncilliarySystems call. Explicit saves and quitting use GameWindow.save, which never comes here. */
    public static boolean skipAncillary(long nowNs) {
        if (!hotsaveGuard.on) return false;
        try {
            if (ancillarySaved && nowNs - ancillaryLastNs < ancillaryPeriodNs) { ancillarySkipped++; return true; }
            ancillarySaved = true;
            ancillaryLastNs = nowNs;
            ancillaryRan++;
        } catch (Throwable t) {
            hotsaveGuard.fail(t);
        }
        return false;
    }

    static void resetAncillaryForTest(int sec) {
        ancillaryPeriodNs = sec * 1_000_000_000L;
        ancillarySaved = false;
        ancillaryRan = ancillarySkipped = 0;
    }

    public static long hotsaveMs(int sec) {
        long ms = (long) sec * 1000L;
        if (ms < 1_000L) ms = 1_000L;
        if (ms > 600_000L) ms = 600_000L;
        return ms;
    }

    @Patch(className = "zombie.iso.IsoChunkMap", methodName = "updateInternal")
    @Uses({"chunkHandoffDivisor", "chunkHandoffFrameBudgetUs", "spikeSpans"})
    public static class ChunkUpdate {
        @Patch.OnEnter
        public static void enter() { ChunkPacer.enter(); }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { ChunkPacer.exit(); }
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "doLoadGridsquare")
    @Uses({"chunkHandoffDivisor", "chunkHandoffFrameBudgetUs", "spikeSpans"})
    public static class Join {
        @Patch.OnEnter
        public static void enter() { ChunkPacer.joinStart(); }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { ChunkPacer.joinEnd(); }
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "loadInMainThread")
    @Uses({"handoffRecalcFast"})
    public static class RecalcMemoWindow {
        @Patch.OnEnter
        public static void enter() { RecalcMemo.enter(); }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { RecalcMemo.exit(); }
    }

    @Patch(className = "zombie.iso.IsoGridSquare", methodName = "RecalcProperties")
    @Uses({"handoffRecalcFast"})
    public static class RecalcProperties {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!RecalcMemo.guard.on) return false;
            try {
                if (self instanceof zombie.iso.IsoGridSquare sq) {
                    return RecalcMemo.skip(self, sq.getRoomID());
                }
            } catch (Throwable t) { RecalcMemo.guard.fail(t); }
            return false;
        }
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "loadInMainThread")
    @Uses({"devRecalcDeferCheck", "handoffLinkDefer"})
    public static class DeferWindow {
        @Patch.OnEnter
        public static void enter() { RecalcDefer.enter(); }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { RecalcDefer.exit(); }
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "loadInMainThread")
    @Uses({"handoffPairMemo", "devPairMemoCheck"})
    public static class PairWindow {
        @Patch.OnEnter
        public static void enter() { PairMemo.enter(); }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { PairMemo.exit(); }
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "loadInMainThread")
    @Uses({"handoffBorderBits", "devBorderBitsCheck"})
    public static class BorderWindow {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { BorderBits.enter(self); }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit(@Patch.This Object self) { BorderBits.exit(self); }
    }

    @Patch(className = "zombie.iso.IsoChunkMap", methodName = "updateInternal")
    @Uses({"handoffBorderBits", "devBorderBitsCheck"})
    public static class BorderPrepare {
        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() { BorderBits.prepare(); }
    }

    @Patch(className = "zombie.iso.IsoGridSquare", methodName = "setBlockedGridPointers")
    @Uses({"devRecalcDeferCheck"})
    public static class DeferPointed {
        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) Object getter) { RecalcDefer.pointed(self, getter); }
    }

    @Patch(className = "zombie.iso.WorldStreamer", methodName = "addJob")
    @Uses({"wake", "streamTiming"})
    public static class WakeJobAdded {
        @Patch.OnExit
        public static void exit() { try { StreamWake.jobAdded(); } catch (Throwable t) { StreamWake.guard.fail(t); } }
    }

    @Patch(className = "zombie.iso.WorldStreamer", methodName = "DoChunkAlways")
    @Uses({"streamTiming"})
    public static class WakePickup {
        @Patch.OnEnter
        public static void enter() { try { StreamWake.pickup(); } catch (Throwable t) { StreamWake.guard.fail(t); } }
    }

    @Patch(className = "zombie.util.CappedConcurrentQueue", methodName = "poll")
    @Uses({"chunkHandoffDivisor", "chunkHandoffFrameBudgetUs"})
    public static class Poll {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object queue) { return ChunkPacer.onPoll(queue); }
    }

    /** spikeSpans: one queued chunk write on the save thread; the wait it causes shows up in the next frame. */
    @Patch(className = "zombie.iso.ChunkSaveWorker", methodName = "WriteQueuedSave")
    @Uses("spikeSpans")
    public static class ChunkSave {
        public static long startNs;

        @Patch.OnEnter
        public static void enter() {
            if (Spans.guard.on) startNs = System.nanoTime();
        }

        @OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() {
            if (!Spans.guard.on || startNs == 0) return;
            try {
                Spans.addOff(Spans.SAVE, startNs, System.nanoTime());
            } catch (Throwable t) {
                Spans.guard.fail(t);
            } finally {
                startNs = 0;
            }
        }
    }

    @Patch(className = "zombie.iso.ChunkSaveWorker", methodName = "HotsaveAncilliarySystems")
    @Uses({"hotsaveIntervalSec"})
    public static class HotSaveAncillary {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return StreamPatches.skipAncillary(System.nanoTime()); }
    }

    @Patch(className = "zombie.GameWindow", methodName = "save")
    @Uses({"hotsaveStaged", "hotsaveSlack"})
    public static class HotSaveFullSave {
        @Patch.OnEnter
        public static void enter() { HotSaveStages.beforeFullSave(); }
    }

    @Patch(className = "zombie.iso.IsoChunkMap", methodName = "<init>")
    @Uses({"hotsaveFlagIntervalSec"})
    public static class HotSaveInit {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { onHotSaveInit(self); }
    }

    public static void onHotSaveInit(Object self) {
        if (!hotsaveFlagGuard.on) return;
        try {
            java.lang.reflect.Field f = self.getClass().getDeclaredField("hotSaveFrequency");
            f.setAccessible(true);
            Object ul = f.get(self);
            int sec = Settings.num("hotsaveFlagIntervalSec", 0, 0, 600);
            ((zombie.core.utils.UpdateLimit) ul).setUpdatePeriod(hotsaveMs(sec));
        } catch (Throwable t) {
            hotsaveFlagGuard.fail(t);
        }
    }

    private static final long MINUTE_NS = 60_000_000_000L;
    static boolean streamStarted;   // package-private: StreamTest checks the frame-end gate reaches tick
    private static long streamNextNs;

    /** Some key has a minute line: the frame-end hook and tick() ask the same question. */
    static boolean wanted() {
        return ChunkPacer.guard.on || VehicleFixes.animGuard.on || RecalcMemo.guard.on || RecalcDefer.guard.on || RecalcDefer.defer.on || PairMemo.guard.on || PairMemo.check.on || BorderBits.guard.on || BorderBits.check.on || StreamWake.timing || StreamWake.guard.on
            || hotsaveGuard.on || HotSaveStages.guard.on || HotSaveSlack.guard.on || LightRead.guard.on;
    }

    /** Once a minute: print pacing and vehicle lines when something happened. */
    public static void tick(long nowNs) {
        boolean pacing = ChunkPacer.guard.on;
        boolean veh = VehicleFixes.animGuard.on;
        boolean recalc = RecalcMemo.guard.on;
        boolean defer = RecalcDefer.guard.on;
        boolean stream = StreamWake.timing || StreamWake.guard.on;
        boolean hotsave = hotsaveGuard.on || HotSaveStages.guard.on || HotSaveSlack.guard.on;
        boolean light = LightRead.guard.on;
        if (!wanted()) return;
        if (!streamStarted) {
            streamStarted = true;
            streamNextNs = nowNs + MINUTE_NS;
            return;
        }
        if (nowNs < streamNextNs) return;
        streamNextNs = nowNs + MINUTE_NS;
        if (defer && RecalcDefer.checked > 0) Log.say(RecalcDefer.line());   // totals since the start
        if (RecalcDefer.held > 0) Log.say(RecalcDefer.deferLine());
        if (PairMemo.computed > 0) Log.say(PairMemo.line());   // totals since the start
        if (BorderBits.prepared > 0) Log.say(BorderBits.line());
        if (hotsave && ancillaryRan + ancillarySkipped > 0) Log.say("hotsave: " + ancillaryRan + " ancillary saves, " + ancillarySkipped + " skipped");
        if (HotSaveStages.runs > 0) Log.say(HotSaveStages.line());
        if (HotSaveSlack.inSlack + HotSaveSlack.forced > 0) Log.say(HotSaveSlack.line());
        if (light && LightRead.passes > 0) Log.say("lightingReadParallel: " + LightRead.reads + " squares in " + LightRead.passes + " passes on " + FrameBatch.width() + " threads" + (LightRead.check ? "; check: " + LightRead.mismatches + " of " + LightRead.checked + " differ" : ""));
        if (pacing) {
            long j = ChunkPacer.joins;
            String line = ChunkPacer.drain();
            if (j > 0) System.out.println(line);
        }
        if (veh) {
            long checked = VehicleFixes.animChecked;
            long skipped = VehicleFixes.animSkipped;
            if (checked > 0) Log.say("vehicle parts: " + skipped + " of " + checked + " parked-part updates skipped");
            long f = FrameClock.frameNo;
            VehicleFixes.animStates.entrySet().removeIf(e -> f - e.getValue().seen > 1800);
            VehicleFixes.animChecked = 0;
            VehicleFixes.animSkipped = 0;
        }
        if (recalc) {
            long r = RecalcMemo.recalcRun;
            long s = RecalcMemo.recalcSkipped;
            RecalcMemo.recalcRun = 0;
            RecalcMemo.recalcSkipped = 0;
            if (r + s > 0) Log.say("handoff recalc: " + r + " run, " + s + " skipped");
        }
        if (stream) {
            long n = StreamWake.latencyCount;
            long sum = StreamWake.latencySumNs;
            long max = StreamWake.latencyMaxNs;
            StreamWake.latencyCount = 0;
            StreamWake.latencySumNs = 0;
            StreamWake.latencyMaxNs = 0;
            if (n > 0) Log.say("stream latency: mean " + (sum / n / 1000L) + " us, max " + (max / 1000L) + " us (" + n + " pickups)");
        }
        if (StreamWake.guard.on) {
            long sl = StreamWake.sleeps, w = StreamWake.woken;
            StreamWake.sleeps = 0;
            StreamWake.woken = 0;
            Log.say("wake: " + sl + " streamer sleeps, " + w + " ended early by a queued job" + (StreamWake.transformState ? "" : " (transform off: " + StreamWake.transformReason + ")"));
        }
    }
}
