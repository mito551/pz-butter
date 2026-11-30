package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;

/**
 * entityUpdateParallel (Plan 31 K1): the simulation bucket's update loop with the calm zombies run on the frame workers.
 * <ul>
 * <li>The bucket still walks its list in stock order. Dead bodies, reused zombies and everything not batchable run inline at
 * their place; a batchable entity is queued, and after the walk the queue runs as one {@link FrameBatch} (one entity per task),
 * the game thread joining.</li>
 * <li>GameTime's per-object multiplier is the bucket's frame mod from before the walk until after the join, as stock.</li>
 * <li>On a task thread (the workers and the joining game thread), a Lua event and the deferred calls of physicsDefer and
 * emitterDefer go to the task's {@link Slot}; {@link #joinPending} drains them on the game thread: ragdolls, ballistics,
 * emitters (under the bucket's multiplier), then the captured Lua events in queue order.</li>
 * <li>A throw in a task is logged once and the key latches off for the session; from the next frame the stock loop runs.</li>
 * </ul>
 */
public final class UpdateBatch {
    private UpdateBatch() {}

    static final Guard guard = new Guard("entityUpdateParallel");
    static boolean safeStates;                       // entityUpdateSafeStates
    static boolean emitterOn;                        // emitterDefer (inert without the batch)
    static long ballisticsDeferred, ragdollsDeferred, emittersDeferred;

    /** True from the dispatch to the end of the drain: a task thread's events and deferred calls are captured. */
    static volatile boolean batching;

    /** The running task's capture slot (null on any thread outside a task). */
    static final ThreadLocal<Slot> slot = new ThreadLocal<>();

    /** What one task defers. Lists are made on first use and kept with the slot across frames. */
    static final class Slot {
        int order;
        ArrayList<Runnable> ragdolls, ballistics, emitters;
        Throwable failed;

        void reset(int order) { this.order = order; failed = null; }
        void clear() { if (ragdolls != null) ragdolls.clear(); if (ballistics != null) ballistics.clear(); if (emitters != null) emitters.clear(); }
        boolean any() { return notEmpty(ragdolls) || notEmpty(ballistics) || notEmpty(emitters); }
        private static boolean notEmpty(ArrayList<Runnable> l) { return l != null && !l.isEmpty(); }
    }

    static final int INLINE = 0, BATCH = 1, REMOVE = 2, SKIP = 3;

    /** How the batch reaches the game. The real one is {@link Real}; tests use a fake. */
    interface Access {
        /** INLINE, BATCH, REMOVE (a dead body: goes to the cell's remove list) or SKIP (a reused zombie: debug line only). */
        int classify(Object o);
        /** Set the simulation level, pre-update, frame step, update. */
        void step(Object o, Object level);
        void remove(Object o);
        void reused(Object o);
        void multiplier(float m);
        /** x, y, z into out[at..at+2]. */
        void position(Object o, float[] out, int at);
        /** One captured Lua event: call[0] the name, the rest its arguments. Game thread. */
        void fire(Object[] call);
    }

    static volatile Access access;
    static long batches, queued, inline, failures;
    private static boolean failedOnce;

    static void init() {
        boolean wanted = Settings.enabled && Settings.flag("entityUpdateParallel");
        // 8b-2 F-SOUND: without emitterDefer the characters' sound tick would run on workers, which is not shown to be safe
        guard.on = wanted && Settings.flag("emitterDefer");
        if (wanted && !guard.on) Log.say("entityUpdateParallel: off, it needs emitterDefer=true");
        safeStates = Settings.flag("entityUpdateSafeStates");
        emitterOn = guard.on;
        access = null;
        batching = false;
        failedOnce = false;
        failures = 0;
    }

    static String status() {
        return String.format(java.util.Locale.ROOT, "entityUpdateParallel: %d batches, %d zombies on workers, %d inline, %d failures; deferred: %d ragdoll, %d ballistics, %d emitter",
            batches, queued, inline, failures, ragdollsDeferred, ballisticsDeferred, emittersDeferred);
    }

    /** Whether the bucket batches this frame: the key is on, the pool runs, this is the game thread, and the game is single player. */
    static boolean enabled() {
        return guard.on && gate(true, FrameBatch.width(), Threads.main(), Side.server(), Side.mpClient());   // read each frame: a client joins after the start
    }

    static boolean gate(boolean on, int width, boolean main, boolean server, boolean client) {
        return on && width > 1 && main && !server && !client;
    }

    /** True when the three line checks that share one checker object are synchronized (PipeRewrites.lineCheckLock). */
    static boolean linesLocked(Class<?> map) {
        int locked = 0;
        for (var m : map.getDeclaredMethods())
            if (PipeRewrites.LINE_CHECKS.containsKey(m.getName()) && java.lang.reflect.Modifier.isSynchronized(m.getModifiers())) locked++;
        return locked == PipeRewrites.LINE_CHECKS.size();
    }

    /** True when both path request methods of the pathfinder are synchronized (PipeRewrites.PATH_REQUESTS). */
    static boolean requestsLocked(Class<?> finder) {
        var found = new java.util.HashSet<String>();
        for (var m : finder.getDeclaredMethods())
            if (PipeRewrites.NATIVE_REQUESTS.containsKey(m.getName()) && java.lang.reflect.Modifier.isSynchronized(m.getModifiers())) found.add(m.getName());
        return found.size() == PipeRewrites.NATIVE_REQUESTS.size();
    }

    /** True when the class declares every named method and all of its overloads of them are synchronized. */
    static boolean methodsLocked(Class<?> c, String... names) {
        var want = java.util.Set.of(names);
        var found = new java.util.HashSet<String>();
        for (var m : c.getDeclaredMethods()) {
            if (!want.contains(m.getName())) continue;
            if (!java.lang.reflect.Modifier.isSynchronized(m.getModifiers())) return false;
            found.add(m.getName());
        }
        return found.size() == want.size();
    }

    /** True when the puddle computation is synchronized (PipeRewrites.puddleLock). */
    static boolean puddlesLocked(Class<?> compute) {
        for (var m : compute.getDeclaredMethods())
            if (m.getName().equals("computePuddle")) return java.lang.reflect.Modifier.isSynchronized(m.getModifiers());
        return false;
    }

    /** An exception the game catches and prints inside a task (StateMachine.stateExecute does) counts like one that leaves it. */
    public static void swallowed(Throwable t) {
        if (!batching) return;
        Slot s = slot.get();
        if (s != null && s.failed == null) s.failed = t;
    }

    /** Types that always stay on the game thread. */
    static boolean excludedType(Class<?> c) {
        return zombie.characters.IsoPlayer.class.isAssignableFrom(c) || zombie.characters.animals.IsoAnimal.class.isAssignableFrom(c)
            || zombie.vehicles.BaseVehicle.class.isAssignableFrom(c) || zombie.iso.IsoPhysicsObject.class.isAssignableFrom(c)
            || zombie.iso.objects.IsoDeadBody.class.isAssignableFrom(c) || !zombie.characters.IsoZombie.class.isAssignableFrom(c);
    }

    /** Whether this entity's update may run on a worker. */
    static boolean batchable(Object e) {
        Access a = access;
        return a != null && a.classify(e) == BATCH;
    }

    /** The calm-state whitelist (entityUpdateSafeStates): Calm's facts, with the player check at 12 squares. */
    static boolean calmOk(Calm.Facts f) { return Calm.test(f); }

    /** The filter with the key off: only a grappled, grappling or reanimated-player zombie stays on the game thread. */
    static boolean looseOk(boolean grappled, boolean grappling, boolean reanimatedPlayer) { return !grappled && !grappling && !reanimatedPlayer; }

    /** Whatever the filter: PathFindBehavior2 is not safe on a worker (its path changes under it). */
    static boolean stateAllowed(Object state) { return state != zombie.ai.states.PathFindState.instance(); }

    // ---- the bucket ----

    private static Slot[] slots = new Slot[0];
    private static Object[] items = new Object[256];
    private static float[] snap = new float[3 * 256];

    /** The position of queued entity i as it was when the batch was dispatched (x, y, z). Valid until the next batch. */
    static float snapX(int i) { return snap[3 * i]; }
    static float snapY(int i) { return snap[3 * i + 1]; }
    static float snapZ(int i) { return snap[3 * i + 2]; }

    /**
     * Replaces the bucket's update(frame) body. Returns true when it ran the frame (the stock body is skipped); false leaves
     * everything to stock. Game thread, never throws.
     */
    public static boolean onBucket(Object bucket, int frame) {
        try {
            if (!enabled()) return false;
            Access a = access;
            if (a == null) {
                if (!linesLocked(zombie.pathfind.PolygonalMap2.class)) {   // without the lock, workers corrupt the point pool for good
                    guard.on = false;
                    Log.say("entityUpdateParallel off: PolygonalMap2's line checks are not locked");
                    return false;
                }
                if (!requestsLocked(zombie.pathfind.PolygonalMap2.class) || !requestsLocked(zombie.pathfind.nativeCode.PathfindNative.class)) {
                    guard.on = false;
                    Log.say("entityUpdateParallel off: the path requests are not locked");
                    return false;
                }
                if (!puddlesLocked(zombie.iso.IsoPuddlesCompute.class)) {
                    guard.on = false;
                    Log.say("entityUpdateParallel off: the puddle computation is not locked");
                    return false;
                }
                if (!methodsLocked(zombie.core.properties.PropertyContainer.class, "initSurface")
                        || !methodsLocked(zombie.iso.IsoGridSquare.class, "isFree", "isNotBlocked")
                        || !methodsLocked(zombie.iso.areas.isoregion.data.DataRoot.class, "getSquareFlags", "getIsoChunkRegion", "getIsoWorldRegion")) {
                    guard.on = false;
                    Log.say("entityUpdateParallel off: the surface, is-free and region lookups are not locked");
                    return false;
                }
                // calm zombies walk; with entityUpdateSafeStates off, the other states with shared temporaries run on workers too
                for (String state : safeStates ? java.util.Set.of(PipeRewrites.WALK) : PipeRewrites.STATE_TEMPS.keySet()) {
                    Class.forName(state.replace('/', '.'), true, UpdateBatch.class.getClassLoader());   // defined: its rewrite has run or never will
                    if (!FastTransform.applied.contains("entityUpdateParallel|" + state)) {
                        guard.on = false;
                        Log.say("entityUpdateParallel off: the temporaries of " + state + " are not per worker");
                        return false;
                    }
                }
                access = a = new Real();
            }
            if (!(a instanceof Real r)) return false;
            List<?> list = r.list(bucket, frame);
            if (list == null) return false;
            int fm = r.frameMod(bucket);
            Object lv = r.level(bucket);
            try {
                run(list, fm, lv, a);
            } catch (Throwable t) {
                // the walk has begun: stock must not run the bucket a second time
                try { a.multiplier(1.0f); } catch (Throwable ignore) { }
                guard.on = false;
                Log.say("entityUpdateParallel off: " + t);
            }
            return true;
        } catch (Throwable t) {
            guard.on = false;
            Log.say("entityUpdateParallel off: " + t);
            return false;
        }
    }

    /**
     * The loop. frameMod is the bucket's multiplier; level its simulation level, handed to every step. The walk may not change
     * the list (stock reads size() each turn too, so an inline entity that does is read as stock reads it).
     */
    static void run(List<?> list, int frameMod, Object level, Access a) {
        a.multiplier((float) frameMod);
        int n = 0;
        for (int i = 0; i < list.size(); i++) {
            Object o = list.get(i);
            switch (a.classify(o)) {
                case REMOVE -> a.remove(o);
                case SKIP -> a.reused(o);
                case BATCH -> {
                    if (n == items.length) items = java.util.Arrays.copyOf(items, n << 1);
                    items[n++] = o;
                }
                default -> { a.step(o, level); inline++; }
            }
        }
        if (n > 0) dispatch(n, level, frameMod, a);
        a.multiplier(1.0f);
    }

    private static void dispatch(int n, Object level, int frameMod, Access a) {
        if (snap.length < 3 * n) snap = new float[3 * Math.max(n, snap.length / 3 * 2)];
        if (slots.length < n) {
            int old = slots.length;
            slots = java.util.Arrays.copyOf(slots, Math.max(n, old * 2));
            for (int i = old; i < slots.length; i++) slots[i] = new Slot();
        }
        for (int i = 0; i < n; i++) { a.position(items[i], snap, 3 * i); slots[i].reset(i); slots[i].clear(); }
        final Object[] its = items;
        final Slot[] sl = slots;
        batching = true;
        try {
            FrameBatch.run(n, i -> {
                Slot s = sl[i];
                slot.set(s);
                try { a.step(its[i], level); }
                catch (Throwable t) { s.failed = t; }
                finally { slot.remove(); }
            });
        } catch (Throwable t) {
            sl[0].failed = sl[0].failed == null ? t : sl[0].failed;
        } finally {
            try { drain(n, frameMod, a); } finally { batching = false; java.util.Arrays.fill(its, 0, n, null); }
        }
        batches++;
        queued += n;
        Throwable bad = null;
        for (int i = 0; i < n && bad == null; i++) bad = sl[i].failed;
        if (bad != null) fail(bad);
    }

    /** Ragdoll contacts, then ballistics, then emitters, in queue order under the bucket's multiplier; then the Lua events. */
    private static void drain(int n, int frameMod, Access a) {
        try {
            for (int i = 0; i < n; i++) runAll(slots[i].ragdolls);
            for (int i = 0; i < n; i++) runAll(slots[i].ballistics);
            for (int i = 0; i < n; i++) runAll(slots[i].emitters);
        } finally {
            for (int i = 0; i < n; i++) slots[i].clear();
            batching = false;
            LuaReplay.replay(a::fire);
        }
    }

    private static void runAll(ArrayList<Runnable> l) {
        if (l == null) return;
        for (int i = 0; i < l.size(); i++) {
            try { l.get(i).run(); } catch (Throwable t) { fail(t); }
        }
    }

    private static void fail(Throwable t) {
        failures++;
        guard.on = false;
        if (failedOnce) return;
        failedOnce = true;
        Log.say("entityUpdateParallel off for the session: a task threw " + t);
        try { zombie.core.logger.ExceptionLogger.logException(t); } catch (Throwable ignored) { }
    }

    // ---- capture (events and deferred calls on a task thread) ----

    /** True on a task thread while a batch runs: the caller should capture instead of acting. */
    public static boolean capturing() { return batching && slot.get() != null; }

    /** A Lua event fired on a task thread: call[0] the name, the rest its arguments. */
    public static void capture(Object[] call) {
        Slot s = slot.get();
        LuaReplay.capture(s == null ? 0 : s.order, call);
    }

    static final int RAGDOLL = 0, BALLISTICS = 1, EMITTER = 2;

    /** Queues r on the running task's slot under kind; false (nothing queued) off a task. */
    static boolean defer(int kind, Runnable r) {
        if (!batching) return false;
        Slot s = slot.get();
        if (s == null) return false;
        ArrayList<Runnable> l = switch (kind) {
            case RAGDOLL -> s.ragdolls != null ? s.ragdolls : (s.ragdolls = new ArrayList<>(2));
            case BALLISTICS -> s.ballistics != null ? s.ballistics : (s.ballistics = new ArrayList<>(2));
            default -> s.emitters != null ? s.emitters : (s.emitters = new ArrayList<>(1));
        };
        l.add(r);
        return true;
    }

    // ---- physicsDefer (K2): Bullet is not thread-safe, so a task's ballistics update and ragdoll-vehicle test wait for the join. Forced on with the batch ----

    private static final java.lang.invoke.MethodHandle BALLISTICS_CALL =
        Game.method(zombie.characters.IsoGameCharacter.class, "updateBallisticsTarget", java.lang.invoke.MethodType.methodType(void.class));

    /** IsoGameCharacter.updateBallisticsTarget entry: true when the call was queued on the task's slot (the stock body is skipped). */
    public static boolean deferBallistics(Object character) {
        try {
            if (!capturing()) return false;
            boolean q = defer(BALLISTICS, () -> {
                try { BALLISTICS_CALL.invoke((zombie.characters.IsoGameCharacter) character); }
                catch (Throwable t) { throw t instanceof RuntimeException r ? r : new RuntimeException(t); }
            });
            if (q) ballisticsDeferred++;
            return q;
        } catch (Throwable t) { return false; }
    }

    /** RagdollController.vehicleCollision entry: true when the contact test was queued on the task's slot. */
    public static boolean deferRagdollVehicle(Object controller, Object zombie, Object vehicle) {
        try {
            if (!capturing()) return false;
            boolean q = defer(RAGDOLL, () -> ((zombie.core.physics.RagdollController) controller)
                .vehicleCollision((zombie.characters.IsoZombie) zombie, (zombie.vehicles.BaseVehicle) vehicle));
            if (q) ragdollsDeferred++;
            return q;
        } catch (Throwable t) { return false; }
    }

    // ---- emitterDefer (K3): a task's emitter update runs at the join, in queue order, under the bucket's multiplier ----

    /** IsoGameCharacter.updateEmitter entry, after the idle skip: true when the character was queued on the task's slot. */
    public static boolean deferEmitter(Object character) {
        try {
            if (!emitterOn || !capturing()) return false;
            boolean q = defer(EMITTER, () -> ((zombie.characters.IsoGameCharacter) character).updateEmitter());
            if (q) emittersDeferred++;
            return q;
        } catch (Throwable t) { return false; }
    }

    /** A statistic increment fired on a task thread: replayed on the game thread at the join (the statistics map is not thread-safe). */
    public static boolean deferStat(Runnable r) {
        try { return capturing() && defer(EMITTER, r); }
        catch (Throwable t) { return false; }
    }

    // ---- the game ----

    static final class Real implements Access {
        private static final VarHandle LEVEL = Game.field(zombie.MovingObjectUpdateSchedulerUpdateBucket.class, "simulationLevel", zombie.UpdateSchedulerSimulationLevel.class);
        private static final VarHandle MOD = Game.field(zombie.MovingObjectUpdateSchedulerUpdateBucket.class, "frameMod", int.class);

        List<?> list(Object bucket, int frame) { return ((zombie.MovingObjectUpdateSchedulerUpdateBucket) bucket).getBucket(frame); }
        int frameMod(Object bucket) { return (int) MOD.get((zombie.MovingObjectUpdateSchedulerUpdateBucket) bucket); }
        Object level(Object bucket) { return LEVEL.get((zombie.MovingObjectUpdateSchedulerUpdateBucket) bucket); }

        public int classify(Object o) {
            if (o instanceof zombie.iso.objects.IsoDeadBody) return REMOVE;
            if (!(o instanceof zombie.characters.IsoZombie z)) return INLINE;
            if (zombie.VirtualZombieManager.instance.isReused(z)) return SKIP;
            if (excludedType(z.getClass())) return INLINE;
            return ok(z) ? BATCH : INLINE;
        }

        private static boolean ok(zombie.characters.IsoZombie z) {
            try {
                if (z.isFakeDead() || z.getBallisticsTarget() != null || z.isFalling() || !stateAllowed(z.getCurrentState())) return false;
                if (!safeStates) {
                    boolean gl = false, gd = false;
                    var g = z.getGrappleable();
                    if (g != null) { gl = g.isGrappling(); gd = g.isBeingGrappled(); }
                    return looseOk(gd, gl, z.isReanimatedPlayer());
                }
                return calmOk(Calm.of(z));
            } catch (Throwable t) { return false; }
        }

        public void step(Object o, Object level) {
            zombie.iso.IsoMovingObject m = (zombie.iso.IsoMovingObject) o;
            m.setCurrentSimulationLevel((zombie.UpdateSchedulerSimulationLevel) level);
            m.preupdate();
            m.frameStep();
            m.update();
        }

        public void remove(Object o) { zombie.iso.IsoWorld.instance.getCell().getRemoveList().add((zombie.iso.IsoMovingObject) o); }
        public void reused(Object o) { zombie.debug.DebugLog.log(zombie.debug.DebugType.Zombie, "reused zombie " + o); }
        public void multiplier(float m) { zombie.GameTime.getInstance().perObjectMultiplier = m; }

        public void position(Object o, float[] out, int at) {
            zombie.iso.IsoMovingObject m = (zombie.iso.IsoMovingObject) o;
            out[at] = m.getX(); out[at + 1] = m.getY(); out[at + 2] = m.getZ();
        }

        public void fire(Object[] c) {
            String e = (String) c[0];
            switch (c.length) {
                case 1 -> zombie.Lua.LuaEventManager.triggerEvent(e);
                case 2 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1]);
                case 3 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2]);
                case 4 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2], c[3]);
                case 5 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2], c[3], c[4]);
                case 6 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2], c[3], c[4], c[5]);
                case 7 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2], c[3], c[4], c[5], c[6]);
                case 8 -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2], c[3], c[4], c[5], c[6], c[7]);
                default -> zombie.Lua.LuaEventManager.triggerEvent(e, c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8]);
            }
        }
    }
}
