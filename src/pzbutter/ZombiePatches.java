package pzbutter;

import java.lang.reflect.Field;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Plan 8 hooks (zombies and entities): one holder per game method. Advice is inlined into the game class, so it reaches only
 * public members: each holder's advice is one call into a public static shim here, which catches its own Throwable into the
 * feature's Guard. Every shim acts only on the game thread (except the pure ones: the facing and stats shims run on any) and returns at its first static read while its key is off.
 */
@On(Threads.Kind.ANY)
public final class ZombiePatches {
    private ZombiePatches() {}

    public static void init() {
        Features.run("FacingFix", FacingFix::init);
        Features.run("ZombieLod", ZombieLod::init);
        losGuard.arm();
        fovGuard.arm();
        vocalsGuard.arm();
        hotLoopsGuard.arm();
        Features.run("CullSort", CullSort::init);
        Features.run("ZombieMisc", ZombieMisc::init);
        Features.run("EntityTiming", EntityTiming::init);
        Features.run("AnimSkip", AnimSkip::init);       // before ZombieStats: it reads the AnimSkip guards
        Features.run("ZombieStats", ZombieStats::init);
        Features.run("ZombieMemo", ZombieMemo::init);
    }

    /** IsoGameCharacter.setForwardDirection(float, float) entry: true skips the body (the character keeps its facing). */
    public static boolean onForward(float x, float y) {
        try { return FacingFix.onSet(x, y); }
        catch (Throwable t) { FacingFix.guard.fail(t); return false; }
    }

    /** Binds the float pair, so the (float, float) overload only; the Vector2 overload calls it and needs no hook of its own. */
    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "setForwardDirection")
    @Uses({"zeroFacingFix"})
    public static class ForwardDirection {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) float x, @Patch.Argument(1) float y) { return ZombiePatches.onForward(x, y); }
    }

    // ---- zombieFovAwareness: the sight cone ----

    /** The gate is off unless the template turns it on; it changes which zombies get spotted, so it is opt-in. */
    public static final Guard fovGuard = new Guard("zombieFovAwareness");

    /** A 90° cone is a 45° half-angle: the game's own dot-with-forward goes below this only outside the cone. */
    public static final float CONE_MIN = 0.70710677f;

    /**
     * Test-only seam over the game's dot-with-forward (a bare zombie has no look vector headless). Null = the real call;
     * the real call takes the target's absolute position and normalises against the zombie's look vector.
     */
    public static java.util.function.BiFunction<zombie.characters.IsoZombie, zombie.iso.IsoMovingObject, Double> DOT_SEAM;

    /**
     * outside the cone → the target is rejected: null targets and targets standing on the zombie stay seen (the stock
     * isFacingTarget premise), exceptions charge the guard and stay seen.
     */
    public static boolean fovReject(zombie.characters.IsoZombie z, zombie.iso.IsoMovingObject target) {
        if (target == null) return false;
        float dx = target.getX() - z.getX(), dy = target.getY() - z.getY();
        if (dx == 0f && dy == 0f) return false;
        try {
            double dot = DOT_SEAM != null ? DOT_SEAM.apply(z, target) : z.getDotWithForwardDirection(target.getX(), target.getY());
            return dot < CONE_MIN;
        }
        catch (Throwable t) { fovGuard.fail(t); return false; }
    }

    /** IsoZombie.spotted entry (any caller): true rejects the target as outside the sight cone. */
    public static boolean onSpotted(Object self, Object target) {
        if (!fovGuard.on) return false;
        try { return fovReject((zombie.characters.IsoZombie) self, (zombie.iso.IsoMovingObject) target); }
        catch (Throwable t) { fovGuard.fail(t); return false; }
    }

    /** The sight-test dispatcher (one signature; spottedNew/spottedOld ride behind it, so every caller is gated alike). */
    @Patch(className = "zombie.characters.IsoZombie", methodName = "spotted")
    @Uses({"zombieFovAwareness"})
    public static class FovGate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object target) { return ZombiePatches.onSpotted(self, target); }
    }

    // ---- numberZombiesBlended, zombieLodFixed3d, zombieModelAddBudgetUs: the cull loop ----

    /**
     * IsoWorld.sceneCullZombies entry: starts the cull's clock (entityTiming) and writes the blend count and opens the cull's counters
     * (game thread, a key on).
     */
    public static void onCullEnter() {
        if (CullSort.guard.on) try { CullSort.begin(); } catch (Throwable t) { CullSort.guard.fail(t); }
        boolean timing = EntityTiming.on();
        if (!timing && !ZombieLod.blendGuard.on && !ZombieLod.capGuard.on && !ZombieLod.budgetGuard.on) return;
        if (!Threads.main()) return;
        if (timing) {
            try { EntityTiming.begin(EntityTiming.CULL, System.nanoTime()); }
            catch (Throwable t) { EntityTiming.guard.fail(t); }
        }
        if (ZombieLod.blendGuard.on || ZombieLod.capGuard.on || ZombieLod.budgetGuard.on) {
            try { ZombieLod.enterCull(); }
            catch (Throwable t) { ZombieLod.cullGuard().fail(t); }
        }
    }

    /** IsoWorld.sceneCullZombies exit (also on a throw): closes a cull this thread opened, whatever the keys say now, then the clock. */
    public static void onCullExit() {
        if (CullSort.active) CullSort.end();
        if (ZombieLod.inCull) {
            try {
                if (Thread.currentThread() == ZombieLod.cullThread) ZombieLod.exitCull();
            } catch (Throwable t) { ZombieLod.cullGuard().fail(t); }
        }
        if (EntityTiming.on()) {
            try {
                if (Threads.main()) EntityTiming.end(EntityTiming.CULL, System.nanoTime());
            } catch (Throwable t) { EntityTiming.guard.fail(t); }
        }
    }

    /**
     * IsoGameCharacter.setSceneCulled entry: the argument the call runs with. Outside a cull (one static read), off the thread that
     * opened it, and nested inside another setSceneCulled the argument is the caller's. A grant of the cull loop (culled false) past
     * the cap or the budget becomes true: stock's own culled branch.
     */
    public static boolean onCulledEnter(Object self, boolean culled) {
        if (!ZombieLod.inCull) return culled;
        try {
            if (Thread.currentThread() != ZombieLod.cullThread) return culled;
            if (ZombieLod.depth++ > 0 || culled) return culled;
            boolean added = ((zombie.characters.IsoGameCharacter) self).isAddedToModelManager();
            if (ZombieLod.decide(false, added)) {
                ZombieLod.inflightRewrite = true;
                return true;
            }
            if (!added && ZombieLod.budgetGuard.on) {
                try { ZombieLod.inflightT0 = System.nanoTime(); }
                catch (Throwable t) { ZombieLod.budgetGuard.fail(t); }
            }
            return false;
        } catch (Throwable t) {
            ZombieLod.cullGuard().fail(t);
            ZombieLod.inflightRewrite = false;
            ZombieLod.inflightT0 = 0;
            return culled;
        }
    }

    /** IsoGameCharacter.setSceneCulled exit (also on a throw): finishes what the entry shim began for the outermost call. */
    public static void onCulledExit(Object self) {
        if (!ZombieLod.inCull) return;
        try {
            if (Thread.currentThread() != ZombieLod.cullThread) return;
            if (ZombieLod.depth > 0 && --ZombieLod.depth > 0) return;
            boolean rewritten = ZombieLod.inflightRewrite;
            long t0 = ZombieLod.inflightT0;
            if (!rewritten && t0 == 0) return;
            ZombieLod.inflightRewrite = false;
            ZombieLod.inflightT0 = 0;
            if (rewritten) {
                // stock's culled branch also ends the blend: the call stock would have made past its own limit
                zombie.characters.IsoGameCharacter c = (zombie.characters.IsoGameCharacter) self;
                if (c.hasAnimationPlayer()) c.getAnimationPlayer().doBlending = false;
            } else {
                // the clock is armed only for a zombie not yet in the model manager, so this is always a first-time add
                try { ZombieLod.granted(false, System.nanoTime() - t0); }
                catch (Throwable t) { ZombieLod.budgetGuard.fail(t); }
            }
        } catch (Throwable t) { ZombieLod.cullGuard().fail(t); }
    }

    @Patch(className = "zombie.iso.IsoWorld", methodName = "sceneCullZombies")
    @Uses({"numberZombiesBlended", "zombieLodFixed3d", "zombieLodDynamic", "zombieModelAddBudgetUs", "entityTiming", "zombieCullSortFast"})
    @On(Threads.Kind.MAIN)
    public static class SceneCull {
        @Patch.OnEnter
        public static void enter() { ZombiePatches.onCullEnter(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { ZombiePatches.onCullExit(); }
    }

    /** The only overload; IsoMovingObject.setSceneCulled is a different class and is not hooked. */
    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "setSceneCulled")
    @Uses({"zombieLodFixed3d", "zombieLodDynamic", "zombieModelAddBudgetUs"})
    public static class SceneCulled {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(value = 0, readOnly = false) boolean culled) {
            culled = ZombiePatches.onCulledEnter(self, culled);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { ZombiePatches.onCulledExit(self); }
    }

    // ---- zombieLodPriced: what one modelled zombie costs a frame on the game thread ----

    /** Game thread only: the start of the model work being timed (0: none). Neither method calls itself or the other. */
    public static long modelT0;

    // the advice below is inlined into game classes: it may call only these public methods, which do the checks
    public static void modelStart(Object zombie) {
        modelT0 = ZombieLod.pricedOn && zombie instanceof zombie.characters.IsoZombie && Threads.main() ? System.nanoTime() : 0;
    }

    public static void modelEnd(boolean counted) {
        long t0 = modelT0;
        if (t0 == 0 || !Threads.main()) return;
        modelT0 = 0;
        ZombieLod.modelCost(System.nanoTime() - t0, counted);
    }

    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "updateModelSlot")
    @Uses({"zombieLodPriced"})
    public static class ModelSlotCost {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { ZombiePatches.modelStart(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { ZombiePatches.modelEnd(true); }
    }

    @Patch(className = "zombie.core.skinnedmodel.model.ModelSlotRenderData", methodName = "init")
    @Uses({"zombieLodPriced"})
    public static class ModelDrawCost {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object slot) { ZombiePatches.modelStart(ZombiePatches.modelOwner(slot)); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { ZombiePatches.modelEnd(false); }
    }

    public static Object modelOwner(Object slot) {
        return slot instanceof zombie.core.skinnedmodel.ModelManager.ModelSlot s ? s.character : null;
    }

    // ---- zombieSimLodTiles, zombieSimLodSteps: one more update tier ----

    /**
     * MovingObjectUpdateScheduler.getUpdateSchedulerSimulationLevelForObject exit: the level the game chose, lowered by the extra
     * steps when the object is farther than the key's tiles from every local player, then raised back to the object's minimum.
     * The scheduler off, a server, a player, an object already at the lowest level and a thread other than the game's get the game's.
     */
    public static zombie.UpdateSchedulerSimulationLevel onSimLevel(Object scheduler, Object obj, zombie.UpdateSchedulerSimulationLevel ret) {
        if (!ZombieLod.simGuard.on || ret == null) return ret;
        try {
            if (!Threads.main()) return ret;
            if (ret == zombie.UpdateSchedulerSimulationLevel.SIXTEENTH) return ret;
            if (!((zombie.MovingObjectUpdateScheduler) scheduler).isEnabled() || zombie.network.GameServer.server) return ret;
            zombie.iso.IsoMovingObject o = (zombie.iso.IsoMovingObject) obj;
            float minDist = 1e8f;
            zombie.characters.IsoPlayer[] ps = zombie.characters.IsoPlayer.players;
            for (int i = 0, n = zombie.characters.IsoPlayer.numPlayers; i < n; i++) {
                zombie.characters.IsoPlayer p = ps[i];
                if (p == null) continue;
                if (p == o) return ret;
                float d = o.DistTo(p);
                if (d < minDist) minDist = d;
            }
            zombie.UpdateSchedulerSimulationLevel l = ZombieLod.lower(ret, minDist, ZombieLod.simTiles, ZombieLod.simSteps);
            return l == ret ? ret : l.max(o.getMinimumSimulationLevel());
        } catch (Throwable t) {
            ZombieLod.simGuard.fail(t);
            return ret;
        }
    }

    /** The private classifier; no onThrowable, so its own exception passes unchanged. */
    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "getUpdateSchedulerSimulationLevelForObject")
    @Uses({"zombieSimLodTiles", "zombieSimLodSteps"})
    @On(Threads.Kind.MAIN)
    public static class SimLevel {
        @Patch.OnExit
        public static void exit(@Patch.This Object s, @Patch.Argument(0) Object obj,
                                @Patch.Return(readOnly = false) zombie.UpdateSchedulerSimulationLevel ret) {
            ret = ZombiePatches.onSimLevel(s, obj, ret);
        }
    }

    // ---- playerLosFast: the sight pass's seen-before checks ----

    static final Guard losGuard = new Guard("playerLosFast");

    /** Stacks swapped for a SpottedStack since start (the zombies line; the first 8 are logged). */
    static long losSwaps;

    /**
     * IsoPlayer.updateLOS entry: swaps the player's {@code lastSpotted} Stack for a {@link SpottedStack} holding the same elements,
     * once per player (the getter returns the new one; a Java mod holding the old object sees a list that no longer changes).
     */
    public static void onLosEnter(Object player) {
        boolean timing = EntityTiming.on();
        if (!losGuard.on && !timing) return;
        if (timing) {
            try {
                if (Threads.main()) EntityTiming.begin(EntityTiming.SIGHT, System.nanoTime());
            } catch (Throwable t) { EntityTiming.guard.fail(t); }
        }
        if (!losGuard.on) return;
        try {
            if (!Threads.main()) return;
            zombie.characters.IsoPlayer p = (zombie.characters.IsoPlayer) player;
            java.util.Stack<zombie.iso.IsoMovingObject> s = p.getLastSpotted();
            if (s != null && !(s instanceof SpottedStack)) {
                p.setLastSpotted(new SpottedStack<>(s, p.getPlayerNum()));
                if (losSwaps++ < 8) Log.say("playerLosFast: player " + p.getPlayerNum() + " swapped");
            }
        } catch (Throwable t) { losGuard.fail(t); }
    }

    /** IsoPlayer.updateLOS exit (also on a throw): ends the sight clock (entityTiming). */
    public static void onLosExit() {
        if (!EntityTiming.on()) return;
        try {
            if (Threads.main()) EntityTiming.end(EntityTiming.SIGHT, System.nanoTime());
        } catch (Throwable t) { EntityTiming.guard.fail(t); }
    }

    /** IsoAnimal declares its own updateLOS, so only IsoPlayer's body is instrumented. */
    @Patch(className = "zombie.characters.IsoPlayer", methodName = "updateLOS")
    @Uses({"playerLosFast", "entityTiming", "playerLosParallel", "devLosCheck"})
    @On(Threads.Kind.MAIN)
    public static class UpdateLos {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { ZombiePatches.onLosEnter(self); PlayerLos.prepare(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { PlayerLos.finish(); ZombiePatches.onLosExit(); }
    }

    // ---- zombieCullSortFast: the 3D-model sort ----

    /** CompScoreToPlayer.compare entry: the stock answer from stored scores (-1, 0 or 1), or NO_ANSWER to run the game's compare. */
    public static int onCullCompare(Object self, Object a, Object b) {
        if (!CullSort.active) return CullSort.NO_ANSWER;
        try { return CullSort.compare(self, a, b); }
        catch (Throwable t) {
            CullSort.guard.fail(t);   // the game's compare runs next, and throws what it would
            return CullSort.NO_ANSWER;
        }
    }

    /** Both compare overloads (the typed one and the bridge); every other comparator and every call outside a cull runs stock. */
    @Patch(className = "zombie.iso.IsoWorld$CompScoreToPlayer", methodName = "compare")
    @Uses({"zombieCullSortFast"})
    @On(Threads.Kind.MAIN)
    public static class CullSortCompare {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object a, @Patch.Argument(1) Object b,
                                    @Patch.Local("r") int r) {
            r = ZombiePatches.onCullCompare(self, a, b);
            return r != CullSort.NO_ANSWER;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret, @Patch.Local("r") int r) {
            if (r != CullSort.NO_ANSWER) ret = r;
        }
    }

    // ---- statsNoBox: an allocation saver ----

    /** Stats.get entry: -1 runs stock; else the answer packed by ZombieMisc.statsGet. Any thread. */
    public static long onStatsGet(Object self, Object stat) {
        if (!ZombieMisc.statsGuard.on) return -1;
        try { return ZombieMisc.statsGet(self, stat); }
        catch (Throwable t) { ZombieMisc.statsGuard.fail(t); return -1; }
    }

    /** The only overload. The answer rides in a long local (bit 32 set) so nothing is boxed. */
    @Patch(className = "zombie.characters.Stats", methodName = "get")
    @Uses({"statsNoBox"})
    public static class StatsGet {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object stat, @Patch.Local("r") long r) {
            r = ZombiePatches.onStatsGet(self, stat);
            return r >= 0;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) float ret, @Patch.Local("r") long r) {
            if (r >= 0) ret = Float.intBitsToFloat((int) r);
        }
    }

    // ---- entityTiming: the scheduler's phases and the frame's end ----

    /** A scheduler phase starts (0 classify, 1 update, 2 postupdate). Game thread only. */
    public static void onSchedEnter(int phase) {
        if (!EntityTiming.on()) return;
        try {
            if (Threads.main()) EntityTiming.begin(phase, System.nanoTime());
        } catch (Throwable t) { EntityTiming.guard.fail(t); }
    }

    /** A scheduler phase ends; the classify phase also reads the frame's zombie count (after its clock stopped). */
    public static void onSchedExit(int phase) {
        if (!EntityTiming.on()) return;
        try {
            if (!Threads.main()) return;
            EntityTiming.end(phase, System.nanoTime());
            if (phase == EntityTiming.CLASSIFY) EntityTiming.zombies(zombieCount());
        } catch (Throwable t) { EntityTiming.guard.fail(t); }
    }

    private static int zombieCount() {
        zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
        zombie.iso.IsoCell c = w == null ? null : w.getCell();
        java.util.ArrayList<zombie.characters.IsoZombie> z = c == null ? null : c.getZombieList();
        return z == null ? 0 : z.size();
    }

    /**
     * GameWindow.frameStep exit (the Frame holder, last): entityTiming stores the frame's phase totals, writes its log line and rolls
     * its minute; the zombies line (ZombieStats) rolls its own. Game thread only.
     */
    public static void onFrameEnd() {
        if (ZbAccess.secondPass) ZbAccess.retransformSecondPass();
        DevMarks.poll();
        if (SceneDriver.sceneSet()) SceneDriver.tick(System.currentTimeMillis());
        if (SceneDriver.autoContinue()) SceneDriver.autoContinueTick();
        if (RuntimeFixes.gcGuard.on) {
            if (Threads.main()) {
                try { RuntimeFixes.tick(System.nanoTime()); }
                catch (Throwable t) { RuntimeFixes.gcGuard.fail(t); }
            }
        }
        boolean timing = EntityTiming.on();
        boolean stream = StreamPatches.wanted();
        if (!timing && !ZombieStats.guard.on && !stream) return;
        if (!Threads.main()) return;
        long now = System.nanoTime();
        if (timing) {
            try { EntityTiming.frameEnd(now, System.currentTimeMillis(), FrameClock.frameNo); }
            catch (Throwable t) { EntityTiming.guard.fail(t); }
        }
        if (ZombieStats.guard.on) {
            try { ZombieStats.tick(now); }
            catch (Throwable t) { ZombieStats.guard.fail(t); }
        }
        if (stream) {   // the streaming minute lines (Plan 10): their own gate, not entityTiming's or zombieStats'
            try { StreamPatches.tick(now); }
            catch (Throwable t) { Log.say("stream stats failed: " + t); }
        }
    }

    /** MovingObjectUpdateScheduler.startFrame: sorts every object into its update tier (the classify phase). */
    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "startFrame")
    @Uses({"entityTiming", "schedulerClassifyParallel"})
    @On(Threads.Kind.MAIN)
    public static class SchedStart {
        /** True when schedulerClassifyParallel did the frame's start (the stock body is skipped; the timing still brackets it). */
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { ZombiePatches.onSchedEnter(EntityTiming.CLASSIFY); return PipeBatch.onStartFrame(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { ZombiePatches.onSchedExit(EntityTiming.CLASSIFY); }
    }

    /** MovingObjectUpdateScheduler.update: the four-step update of every due object. */
    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "update")
    @Uses({"entityTiming", "zombieStatsFold"})
    @On(Threads.Kind.MAIN)
    public static class SchedUpdate {
        @Patch.OnEnter
        public static void enter() { ZombiePatches.onSchedEnter(EntityTiming.UPDATE); ZombiePatches.statsBegin(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { ZombiePatches.statsEnd(); ZombiePatches.onSchedExit(EntityTiming.UPDATE); }
    }

    /** MovingObjectUpdateScheduler.postupdate: movement commit and animation of every due object. */
    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "postupdate")
    @Uses({"entityTiming", "animBonesParallel"})
    @On(Threads.Kind.MAIN)
    public static class SchedPost {
        @Patch.OnEnter
        public static void enter() { ZombiePatches.onSchedEnter(EntityTiming.POSTUPDATE); AnimBatch.begin(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { AnimBatch.flush(); ZombiePatches.onSchedExit(EntityTiming.POSTUPDATE); }
    }

    // ---- zombieAnimDistantSkip: far zombies refill bone matrices one update in N, staggered ----

    /** AnimationPlayer.updateAnimation_StandardAnimation entry (game thread): decides whether this player's matrix fill is skipped. */
    public static void onAnimEnter(Object self, long frameNo) {
        if (!AnimSkip.distGuard.on && !AnimSkip.offGuard.on) return;
        if (!Threads.main()) return;
        if (self == AnimSkip.decidedFor) {   // animBonesParallel decided this update in AnimBatch.defer: use it, count it once
            AnimSkip.skipFor = AnimSkip.decidedSkip ? self : null;
            AnimSkip.decidedFor = null;
            return;
        }
        AnimSkip.skipFor = decideSkip(self, frameNo) ? self : null;
    }

    /** Whether this update of this player skips its matrix fill, with the counters. Game thread; false on any failure. */
    static boolean decideSkip(Object self, long frameNo) {
        boolean offTriggered = false;   // which guard to blame on a failure
        AnimSkip.asked++;
        try {
            zombie.core.skinnedmodel.animation.AnimationPlayer ap =
                (zombie.core.skinnedmodel.animation.AnimationPlayer) self;
            if (ap.parentPlayer != null || ap.isBoneTransformsNeedFirstFrame()) return false;
            if (!(ap.getIsoGameCharacter() instanceof zombie.characters.IsoZombie z)) return false;
            int localPlayers = zombie.characters.IsoPlayer.numPlayers;
            boolean onScreen = true;
            if (AnimSkip.offGuard.on && localPlayers == 1) {
                try { onScreen = z.isOnScreen(); } catch (Throwable t) { onScreen = true; }
                offTriggered = !onScreen;
            }
            int distantEvery = 0;
            if (AnimSkip.distGuard.on) {
                zombie.characters.IsoPlayer[] ps = zombie.characters.IsoPlayer.players;
                float best = Float.MAX_VALUE;
                boolean found = false;
                for (int i = 0; i < localPlayers && ps != null && i < ps.length; i++) {
                    zombie.characters.IsoPlayer p = ps[i];
                    if (p == null) continue;
                    float dx = z.getX() - p.getX(), dy = z.getY() - p.getY();
                    float d2 = dx * dx + dy * dy;
                    if (d2 < best) best = d2;
                    found = true;
                }
                if (found) distantEvery = AnimSkip.distantCadence(best, AnimSkip.distTiles, AnimSkip.distEvery, AnimSkip.farTiles,
                    AnimSkip.farEvery, AnimSkip.underLoadOn && Quality.underLoad());
            }
            int every = AnimSkip.every(AnimSkip.distGuard.on, AnimSkip.offGuard.on, distantEvery > 0, onScreen, localPlayers, distantEvery, AnimSkip.offEvery);
            if (every == 0) return false;
            if (AnimSkip.busy(stateBusy(z, AnimSkip.chasing && distantEvery > 0), hitTime(z), attachedItems(z), held(z), aimedAt(z), modelFrames(z), every)) return false;
            int id = System.identityHashCode(z) & 0x7fffffff;
            long tick = AnimSkip.ownTick(frameNo, zombie.GameTime.getInstance().perObjectMultiplier);
            if (AnimSkip.cadenceSkip(id, tick, every)) { AnimSkip.skipped++; return true; }
            AnimSkip.rebuilt++;
            return false;
        } catch (Throwable t) {
            if (offTriggered) AnimSkip.offGuard.fail(t);
            else if (AnimSkip.distGuard.on) AnimSkip.distGuard.fail(t);
            else AnimSkip.offGuard.fail(t);
            return false;
        }
    }

    // busy inputs; a getter that throws counts as busy (the zombie rebuilds)
    private static boolean stateBusy(zombie.characters.IsoZombie z, boolean chaserMaySkip) {
        try {
            if (z.isRagdoll() || z.isDead() || z.isFakeDead() || z.isOnFloor() || z.isKnockedDown() || z.isAttacking()
                || z.isCrawling() || z.isOnFire() || z.getVehicle() != null || z.hasHitReaction()) return true;
            if (!chaserMaySkip && (z.getTarget() != null || z.getThumpTarget() != null)) return true;
            for (int i = 0; i < zombie.characters.IsoPlayer.numPlayers; i++) if (z.isOutlineHighlight(i)) return true;
            zombie.core.skinnedmodel.IGrappleable g = z.getGrappleable();
            return g != null && (g.isGrappling() || g.isBeingGrappled());
        } catch (Throwable t) { return true; }
    }

    private static int hitTime(zombie.characters.IsoZombie z) {
        try { return z.getHitTime(); } catch (Throwable t) { return 1; }
    }

    private static int attachedItems(zombie.characters.IsoZombie z) {
        try { zombie.characters.AttachedItems.AttachedItems a = z.getAttachedItems(); return a == null ? 0 : a.size(); }
        catch (Throwable t) { return 1; }
    }

    private static boolean held(zombie.characters.IsoZombie z) {
        try { return z.getPrimaryHandItem() != null; } catch (Throwable t) { return true; }
    }

    private static boolean aimedAt(zombie.characters.IsoZombie z) {
        try { return z.getBallisticsTarget() != null; } catch (Throwable t) { return true; }
    }

    private static int modelFrames(zombie.characters.IsoZombie z) {
        try {
            zombie.iso.sprite.IsoSprite s = z.legsSprite;
            return s == null || s.modelSlot == null ? Integer.MAX_VALUE : s.modelSlot.framesSinceStart;
        } catch (Throwable t) { return 0; }
    }

    /** updateAnimation_StandardAnimation exit, also on a throw: the decision ends with the call. Off: one field read, no write. */
    public static void onAnimExit(Object self) {
        if (AnimSkip.skipFor == self) AnimSkip.skipFor = null;
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "updateAnimation_StandardAnimation")
    @Uses({"zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    @On(Threads.Kind.MAIN)
    public static class AnimStandard {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { ZombiePatches.onAnimEnter(self, FrameClock.frameNo); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { ZombiePatches.onAnimExit(self); }
    }

    /**
     * The multi-track fill also refreshes the live track entries and blend weights that deferred movement reads, so a
     * skipped fill runs the game's own deferred-movement-only update instead (what stock does for model-less zombies).
     * If that throws, the full fill runs.
     */
    public static boolean onMultiTrackBones(Object self) {
        if (self != AnimSkip.skipFor) return false;
        try { ((zombie.core.skinnedmodel.animation.AnimationPlayer) self).updateMultiTrackBoneTransforms_DeferredMovementOnly(); return true; }
        catch (Throwable t) { AnimSkip.skipFor = null; AnimSkip.distGuard.fail(t); return false; }
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "updateMultiTrackBoneTransforms")
    @Uses({"zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    public static class AnimMultiTrackBones { @Patch.OnEnter(skipOn = true) public static boolean enter(@Patch.This Object self) { return ZombiePatches.onMultiTrackBones(self); } }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "updateTwistBone")
    @Uses({"zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    public static class AnimTwist { @Patch.OnEnter(skipOn = true) public static boolean enter(@Patch.This Object self) { return self == AnimSkip.skipFor; } }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "applyBoneReParenting")
    @Uses({"zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    public static class AnimReParent { @Patch.OnEnter(skipOn = true) public static boolean enter(@Patch.This Object self) { return self == AnimSkip.skipFor; } }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "updateModelTransforms")
    @Uses({"zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    public static class AnimModelTransforms { @Patch.OnEnter(skipOn = true) public static boolean enter(@Patch.This Object self) { return self == AnimSkip.skipFor; } }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "UpdateSkinTransforms")
    @Uses({"zombieAnimDistantSkip", "zombieBoneSkipOffscreen"})
    public static class AnimSkinTransforms { @Patch.OnEnter(skipOn = true) public static boolean enter(@Patch.This Object self) { return self == AnimSkip.skipFor; } }

    // ---- zombieVocalSet: vocal emitters tracked in a working set ----

    /** The per-frame whole-list churn (pool alloc + objects.add per in-range zombie) is opt-in; membership only while the key is on. */
    public static final Guard vocalsGuard = new Guard("zombieVocalSet");

    /** Test-only indirection for the qualification checks; production leaves it null. (self, zombie) -> qualifies. */
    public static volatile java.util.function.BiPredicate<Object, Object> VOCALS_QUALIFY;

    private static volatile Field fAdded, fObjects, fObjectPool, fUpdateMs, fOwCharacter;

    static void vocalsFields() throws Exception {
        if (fAdded != null) return;        Field a = zombie.characters.ZombieVocalsManager.class.getDeclaredField("added");
        Field o = zombie.characters.ZombieVocalsManager.class.getDeclaredField("objects");
        Field p = zombie.characters.ZombieVocalsManager.class.getDeclaredField("objectPool");
        Field u = zombie.characters.ZombieVocalsManager.class.getDeclaredField("updateMs");
        Field oc = Class.forName("zombie.characters.ZombieVocalsManager$ObjectWithDistance").getDeclaredField("character");
        a.setAccessible(true); o.setAccessible(true); p.setAccessible(true); u.setAccessible(true); oc.setAccessible(true);
        fAdded = a; fObjects = o; fObjectPool = p; fUpdateMs = u; fOwCharacter = oc;
    }

    /** addCharacter entry: set membership only; the pool alloc and the objects.add move to the 500 ms tick. */
    public static boolean vocalsAdd(Object self, zombie.characters.IsoZombie c) throws Exception {
        if (!vocalsGuard.on) return false;
        vocalsFields();
        java.util.Set<Object> added = (java.util.Set) fAdded.get(self);
        if (added.contains(c)) return true;
        added.add(c);
        return true;
    }

    /** update() entry, every frame: true when the 500 ms gate passes so the prefill runs; the stock body follows. */
    public static boolean vocalsTick(Object self) throws Exception {
        if (!vocalsGuard.on) return false;
        if (zombie.network.GameServer.server) return false;
        long now = System.currentTimeMillis();
        vocalsFields();
        if (now - fUpdateMs.getLong(self) < 500L) return false;
        java.util.List<Object> objects = (java.util.List<Object>) fObjects.get(self);
        zombie.popman.ObjectPool<Object> pool = (zombie.popman.ObjectPool<Object>) fObjectPool.get(self);
        for (Object z : (java.util.Set<?>) fAdded.get(self)) {
            zombie.characters.IsoZombie m = (zombie.characters.IsoZombie) z;
            if (!vocalsQualifies(self, m)) continue;
            Object ow = pool.alloc();
            fOwCharacter.set(ow, m);
            objects.add(ow);
        }
        return true;
    }

    /** Same qualification as IsoZombie.updateVocalProperties: alive, not fake-dead, and in listener range. */
    static boolean vocalsQualifies(Object self, zombie.characters.IsoZombie m) {
        java.util.function.BiPredicate<Object, Object> seam = VOCALS_QUALIFY;
        if (seam != null) {
            try { return seam.test(self, m); } catch (Throwable t) { return false; }
        }
        try {
            if (m.isDead() || m.isFakeDead() || m.isReanimatedForGrappleOnly()) return false;
            return zombie.SoundManager.instance.isListenerInRange(m.getX(), m.getY(), 70f);
        } catch (Throwable t) {
            return false;
        }
    }

    @Patch(className = "zombie.characters.ZombieVocalsManager", methodName = "addCharacter")
    @Uses({"zombieVocalSet"})
    public static class VocalsAdd {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) zombie.characters.IsoZombie c) {
            if (!vocalsGuard.on) return false;
            try { return vocalsAdd(self, c); }
            catch (Throwable t) { vocalsGuard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.characters.ZombieVocalsManager", methodName = "update")
    @Uses({"zombieVocalSet"})
    public static class VocalsTick {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!vocalsGuard.on) return;
            try { vocalsTick(self); }
            catch (Throwable t) { vocalsGuard.fail(t); }
        }
    }

    // ---- indexedHotLoops: StateMachine.getMinimumSimulationLevel without the iterator ----

    public static final Guard hotLoopsGuard = new Guard("indexedHotLoops");

    private static volatile java.lang.reflect.Field fCurrentState, fSubStates;

    private static void simFields() throws Exception {
        if (fCurrentState != null) return;
        java.lang.reflect.Field c = zombie.ai.StateMachine.class.getDeclaredField("currentState");
        c.setAccessible(true);
        java.lang.reflect.Field s = zombie.ai.StateMachine.class.getDeclaredField("subStates");
        s.setAccessible(true);
        fCurrentState = c;
        fSubStates = s;
    }

    /** indexedHotLoops: StateMachine.getMinimumSimulationLevel as an indexed loop (subStates is a plain ArrayList). */
    public static zombie.UpdateSchedulerSimulationLevel simLevel(Object self) throws Exception {
        if (!hotLoopsGuard.on) return null;
        simFields();
        zombie.ai.State cur = (zombie.ai.State) fCurrentState.get(self);
        zombie.UpdateSchedulerSimulationLevel level = cur == null
            ? zombie.UpdateSchedulerSimulationLevel.minimum()
            : cur.getMinimumSimulationLevel();
        java.util.List<?> subs = (java.util.List<?>) fSubStates.get(self);
        for (int i = 0, n = subs.size(); i < n; i++) {
            zombie.ai.StateMachine.SubstateSlot slot = (zombie.ai.StateMachine.SubstateSlot) subs.get(i);
            if (!slot.isEmpty()) {
                level = level.max(slot.getState().getMinimumSimulationLevel());
            }
        }
        return level;
    }

    @Patch(className = "zombie.ai.StateMachine", methodName = "getMinimumSimulationLevel")
    @Uses({"indexedHotLoops"})
    public static class HotSimLevel {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("r") Object r) {
            if (!hotLoopsGuard.on) return false;
            try {
                r = simLevel(self);
                return r != null;
            } catch (Throwable t) {
                hotLoopsGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) zombie.UpdateSchedulerSimulationLevel ret,
            @Patch.Local("r") Object r) {
            if (r != null) ret = (zombie.UpdateSchedulerSimulationLevel) r;
        }
    }

    // ---- isLocalFast (Plan 31 B2): single player only ----

    /** IsoGameCharacter.isLocal() entry: true answers true without the NetworkComponent lookup. */
    public static boolean onIsLocal() {
        if (!ZombieMemo.isLocalGuard.on) return false;
        try { return ZombieMemo.isLocalAnswer(zombie.network.GameClient.client, zombie.network.GameServer.server) == 1; }
        catch (Throwable t) { ZombieMemo.isLocalGuard.fail(t); return false; }
    }

    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "isLocal")
    @Uses({"isLocalFast"})
    public static class IsLocal {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("v") boolean v) {
            v = onIsLocal();
            return v;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") boolean v) {
            if (v) ret = true;
        }
    }

    /** updateEmitter's parameter-list update (call site rewritten by FastTransform): runs it unless nothing could use the values. */
    public static void onParams(zombie.audio.FMODParameterList list, zombie.characters.IsoGameCharacter c) {
        if (!ZombieMemo.paramGuard.on) { list.update(); return; }
        try {
            zombie.characters.BaseCharacterSoundEmitter e = c.emitter;
            if (e == null || ZombieMemo.paramsDue(!SoundPatches.skipTick(), e.hasSoundsToStart(), e.isClear())) list.update();
        } catch (Throwable t) { ZombieMemo.paramGuard.fail(t); list.update(); }
    }

    // ---- propIdCache (Plan 31 B17): the alias map was regenerated, cached property ids are stale ----

    public static void onAliasGenerate() {
        if (!ZombieMemo.propGuard.on) return;
        try { ZombieMemo.propGen++; } catch (Throwable t) { ZombieMemo.propGuard.fail(t); }
    }

    @Patch(className = "zombie.core.TilePropertyAliasMap", methodName = "Generate")
    @Uses({"propIdCache"})
    public static class AliasGenerate {
        @Patch.OnExit
        public static void exit() { onAliasGenerate(); }
    }

    // ---- zombieStatsFold (B14) ----

    /** The scheduler's update loop starts: travel statistics fold until it ends. Game thread only. */
    public static void statsBegin() {
        if (!ZombieMemo.statsGuard.on) return;
        try { if (Threads.main()) ZombieMemo.FOLD.begin(); } catch (Throwable t) { ZombieMemo.statsGuard.fail(t); }
    }

    /** The loop ended (or threw): each statistic that folded more than its first add is written back once and checked once. */
    public static void statsEnd() {
        ZombieMemo.Fold f = ZombieMemo.FOLD;
        if (!f.open) return;
        try {
            f.end();
            for (int w = 0; w < 3; w++) {
                if (!f.live[w] || f.extra[w] == 0) continue;
                zombie.statistics.Statistic st = (zombie.statistics.Statistic) f.stat[w];
                st.setValue(f.acc[w]);
                zombie.AchievementManager.getInstance().checkAchievementsOnStatisticChange(st);
            }
        } catch (Throwable t) { ZombieMemo.statsGuard.fail(t); }
    }

    /**
     * IsoZombie.updateMovementStatistics' increment (the rewrite calls this in place of StatisticsManager.incrementStatistic). While the
     * fold is open a zombie's distance is added to the frame's sum; the first one of each statistic runs stock and starts the sum.
     */
    public static void statsInc(zombie.statistics.StatisticsManager mgr, zombie.statistics.StatisticType type,
                                zombie.statistics.StatisticCategory cat, String name, float amount) {
        int w = -1;
        if (UpdateBatch.deferStat(() -> statsInc(mgr, type, cat, name, amount))) return;   // a batch task: the join replays it on the game thread
        if (!ZombieMemo.statsGuard.on && ZombieMemo.FOLD.open) statsEnd();   // the fold failed mid-loop: write back what it holds, then every add is stock
        if (ZombieMemo.statsGuard.on && ZombieMemo.FOLD.open) {
            try {
                w = Threads.main() ? ZombieMemo.statWhich(name) : -1;
                if (w >= 0 && ZombieMemo.FOLD.add(w, amount)) return;
            } catch (Throwable t) { ZombieMemo.statsGuard.fail(t); w = -1; }
        }
        mgr.incrementStatistic(type, cat, name, amount);
        if (w >= 0) {
            try {
                zombie.statistics.Statistic st = mgr.getStatistics().get(name);
                if (st != null) ZombieMemo.FOLD.start(w, st.getValue(), st);
            } catch (Throwable t) { ZombieMemo.statsGuard.fail(t); }
        }
    }

    // ---- nearVehicleGrid (B11) ----

    /**
     * Called first by IsoGameCharacter.getNearVehicle (r = 4) and isNearSirenVehicle (r = 5): true = no chunk in the stock loop's window
     * holds a vehicle, so the stock loop would find nothing. The table of vehicle chunks is rebuilt once per frame, on the first query;
     * a vehicle added to a chunk later in the same frame is seen one frame late. Main thread only; servers run stock.
     */
    public static boolean nearVehicleEmpty(zombie.characters.IsoGameCharacter c, int r) {
        if (!ZombieMemo.nearGuard.on) return false;
        try {
            if (zombie.network.GameServer.server || !Threads.main()) return false;
            ZombieMemo.VehicleGrid set = ZombieMemo.VEHICLE_CHUNKS;
            long frame = zombie.MovingObjectUpdateScheduler.instance.getFrameCounter();
            zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
            if (set.frame != frame || set.cell != cell) {   // a new world (cell) never reuses the old table, whatever the frame counter says
                set.clear();
                for (int i = 0; i < zombie.characters.IsoPlayer.numPlayers; i++) {
                    zombie.iso.IsoChunkMap map = cell.getChunkMap(i);
                    if (map.ignore) continue;
                    for (zombie.iso.IsoChunk ch : map.getChunks()) if (ch != null && !ch.vehicles.isEmpty()) set.add(ch.wx, ch.wy, ch);
                }
                set.build();
                set.frame = frame; set.cell = cell;
            }
            float x = c.getX(), y = c.getY();
            return set.emptyWindow(ZombieMemo.winLo(x, r), ZombieMemo.winLo(y, r), ZombieMemo.winHi(x, r), ZombieMemo.winHi(y, r));
        } catch (Throwable t) { ZombieMemo.nearGuard.fail(t); return false; }
    }

    /**
     * Stands where those two loops called {@code cell.getChunk(x, y)}; they read only the chunk's vehicle list, so a chunk without a
     * vehicle can come back null. The game's own checks run on what is left. The grid is this frame's, built by nearVehicleEmpty.
     */
    public static zombie.iso.IsoChunk vehicleChunk(zombie.iso.IsoCell cell, int cx, int cy) {
        if (ZombieMemo.nearGuard.on && Threads.main()) {
            try {
                ZombieMemo.VehicleGrid g = ZombieMemo.VEHICLE_CHUNKS;
                if (g.dense() && g.cell == cell && g.frame == zombie.MovingObjectUpdateScheduler.instance.getFrameCounter())
                    return (zombie.iso.IsoChunk) g.chunk(cx, cy);
            } catch (Throwable t) { ZombieMemo.nearGuard.fail(t); }
        }
        return cell.getChunk(cx, cy);
    }

    // ---- vehicleCull (B12) ----

    /**
     * Called by the rewritten IsoZombie.isVehicleBetween for each vehicle before its exact box test: true = the vehicle's bounding circle
     * cannot reach the segment a-b, skip the exact test. A vehicle without a script, or any failure, is never skipped. Hot path: no logging.
     */
    public static boolean vehicleMisses(zombie.vehicles.BaseVehicle v, float ax, float ay, float bx, float by) {
        if (!ZombieMemo.vehicleGuard.on) return false;
        try {
            zombie.scripting.objects.VehicleScript sc = v.getScript();
            if (sc == null) return false;
            org.joml.Vector3f e = sc.getExtents(), c = sc.getCenterOfMassOffset();
            return ZombieMemo.circleMissesSegment(v.getX(), v.getY(), ZombieMemo.vehicleRadius(e, c), ax, ay, bx, by);
        } catch (Throwable t) { ZombieMemo.vehicleGuard.fail(t); return false; }
    }

    // ---- actionConditionFast (B20) ----

    /**
     * The typed operand of an action condition's animation variable (the rewritten CharacterVariableCondition.resolveValue asks first):
     * a boolean or int slot is read by its typed getter, anything else returns null and takes the stock print-and-parse path.
     */
    public static Object operand(zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot slot) {
        if (!ZombieMemo.condGuard.on) return null;
        try {
            zombie.core.skinnedmodel.advancedanimation.AnimationVariableType t = slot.getType();
            if (t == zombie.core.skinnedmodel.advancedanimation.AnimationVariableType.Boolean) return ZombieMemo.typedOperand(1, slot.getValueBool(), 0);
            if (t == zombie.core.skinnedmodel.advancedanimation.AnimationVariableType.Int) return ZombieMemo.typedOperand(2, false, slot.getValueInt());
            return null;
        } catch (Throwable e) { ZombieMemo.condGuard.fail(e); return null; }
    }

    // ---- separateEdgeCache (B16) ----

    /**
     * IsoMovingObject.separate's `current.isBlockedTo(sq)` (the rewrite calls this instead): the answer for a square pair is kept for the
     * frame, so the zombies sharing a square ask the grid once. A door or wall that changes later in the same frame shows one frame late.
     * Game thread only; any other thread, or any failure, asks the grid.
     */
    public static boolean blockedTo(zombie.iso.IsoGridSquare a, zombie.iso.IsoGridSquare b) {
        if (!ZombieMemo.edgeGuard.on || a == null || b == null) return a.isBlockedTo(b);
        try {
            if (!Threads.main()) return a.isBlockedTo(b);
            // separateEdgeBits: the stamp is the change counter, so an answer outlives the frame; read before the grid is asked
            boolean keep = EdgeBits.keeping();
            long stamp = keep ? EdgeBits.epoch() : zombie.MovingObjectUpdateScheduler.instance.getFrameCounter();
            ZombieMemo.Edges e = ZombieMemo.EDGES;
            int i = ZombieMemo.edgeSlot(a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ());
            boolean hit = e.stamp[i] == stamp && e.a[i] == a && e.b[i] == b;
            if (hit && !(keep && EdgeBits.checking())) return e.blocked[i];
            boolean r = a.isBlockedTo(b);
            if (hit) EdgeBits.compared(r != e.blocked[i]);
            e.stamp[i] = stamp; e.a[i] = a; e.b[i] = b; e.blocked[i] = r;
            return r;
        } catch (Throwable t) { ZombieMemo.edgeGuard.fail(t); return a.isBlockedTo(b); }
    }
}
