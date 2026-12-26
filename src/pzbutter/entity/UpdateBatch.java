package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;

// TODO: Variant rounds (V-008, V-030)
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

    /** What one task defers. Flat pre-allocated arrays avoid per-call lambda closures and megamorphic dispatch (F-001). */
    static final class Slot {
        int order;
        // Flat SoA arrays for the three hot concrete deferrals (zero lambda allocation)
        Object[] emitterChars;
        int emitterN;
        Object[] ballisticsChars;
        int ballisticsN;
        Object[] ragdollCtrls, ragdollZombies, ragdollVehicles;
        int ragdollN;
        // Generic fallback lists (deferStat and legacy defer(kind, Runnable) tests)
        ArrayList<Runnable> ragdolls, ballistics, emitters;
        Throwable failed;
        /** Deferrals counted by the owning task thread only; the game thread adds them into the totals at the drain (no shared increment). */
        int ballisticsCount, ragdollsCount, emittersCount, emittersFilteredCount;

        void reset(int order) { this.order = order; failed = null; ballisticsCount = ragdollsCount = emittersCount = emittersFilteredCount = 0; }
        void clear() {
            ballisticsCount = ragdollsCount = emittersCount = emittersFilteredCount = 0;
            if (emitterN > 0) { java.util.Arrays.fill(emitterChars, 0, emitterN, null); emitterN = 0; }
            if (ballisticsN > 0) { java.util.Arrays.fill(ballisticsChars, 0, ballisticsN, null); ballisticsN = 0; }
            if (ragdollN > 0) {
                java.util.Arrays.fill(ragdollCtrls, 0, ragdollN, null);
                java.util.Arrays.fill(ragdollZombies, 0, ragdollN, null);
                java.util.Arrays.fill(ragdollVehicles, 0, ragdollN, null);
                ragdollN = 0;
            }
            if (ragdolls != null) ragdolls.clear();
            if (ballistics != null) ballistics.clear();
            if (emitters != null) emitters.clear();
        }
        void addEmitter(Object ch) {
            if (emitterChars == null) emitterChars = new Object[2];
            else if (emitterN == emitterChars.length) emitterChars = java.util.Arrays.copyOf(emitterChars, emitterN << 1);
            emitterChars[emitterN++] = ch;
        }
        void addBallistics(Object ch) {
            if (ballisticsChars == null) ballisticsChars = new Object[2];
            else if (ballisticsN == ballisticsChars.length) ballisticsChars = java.util.Arrays.copyOf(ballisticsChars, ballisticsN << 1);
            ballisticsChars[ballisticsN++] = ch;
        }
        void addRagdoll(Object ctrl, Object zombie, Object vehicle) {
            if (ragdollCtrls == null) { ragdollCtrls = new Object[2]; ragdollZombies = new Object[2]; ragdollVehicles = new Object[2]; }
            else if (ragdollN == ragdollCtrls.length) {
                int cap = ragdollN << 1;
                ragdollCtrls = java.util.Arrays.copyOf(ragdollCtrls, cap);
                ragdollZombies = java.util.Arrays.copyOf(ragdollZombies, cap);
                ragdollVehicles = java.util.Arrays.copyOf(ragdollVehicles, cap);
            }
            ragdollCtrls[ragdollN] = ctrl; ragdollZombies[ragdollN] = zombie; ragdollVehicles[ragdollN] = vehicle;
            ragdollN++;
        }
        boolean any() {
            return emitterN > 0 || ballisticsN > 0 || ragdollN > 0
                || notEmpty(ragdolls) || notEmpty(ballistics) || notEmpty(emitters);
        }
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
        WorldExit.join("entityUpdateParallel", () -> java.util.Arrays.fill(items, null)).holds(() -> WorldExit.filled(items));
        boolean wanted = Settings.enabled && Settings.flag("entityUpdateParallel");
        // 8b-2 F-SOUND: without emitterDefer the characters' sound tick would run on workers, which is not shown to be safe
        // with -debug, IsoZombie.updateInternal asks for the outfit name, which dresses a zombie in the middle of its update;
        // HumanVisual dresses through a static list, so two workers break each other (IndexOutOfBoundsException, 2026-12-26)
        guard.on = wanted && Settings.flag("emitterDefer") && !zombie.core.Core.debug;
        if (wanted && !guard.on) Log.say("entityUpdateParallel: off, " + (zombie.core.Core.debug ? "not with -debug" : "it needs emitterDefer=true"));
        safeStates = Settings.flag("entityUpdateSafeStates");
        attackHooked = guard.on && hooksAttack(ModCompat.theirs());
        if (attackHooked) Log.say("entityUpdateParallel: another mod hooks zombie attacks, attacking zombies stay on the game thread");
        emitterOn = guard.on;
        pipeGuard.on = guard.on && Settings.flag("entityUpdatePipeline");
        combined = false;
        fN = iN = 0;
        access = null;
        batching = false;
        failedOnce = false;
        failures = 0;
        check = guard.on && Settings.flag("devEntityUpdateCheck");
        timing = guard.on && Settings.flag("devEntityUpdateTime");
        beTiming = Settings.flag("devEntityBE");
        eventTiming = Settings.flag("devEntityEvents");
        if (eventStats != null) eventStats.clear();
        eventCalls.reset(); eventNs.reset();
        waitTiming = Settings.flag("devEntityWait");
        reasons = guard.on && Settings.flag("devEntityReasons") ? new long[R_CALM + Calm.REASONS.length] : null;
        waitFrames = 0;
        waitStartNs.reset(); waitInlineNs.reset(); waitHelpNs.reset(); waitTailNs.reset(); waitTaskNs.reset();
        firstStart = 0;
        taskNs.reset(); wallNs = drainNs = inlineNs = 0;
        beBallNs.reset(); beEmNs.reset(); beBallCalls.reset(); beEmCalls.reset();
        checkBad = checked = 0;
        nextCheckLogNs = 0;
    }

    static String status() {
        if (pipeGuard.on) return pipeStatus() + "; " + base();
        return base();
    }

    private static String base() {
        return String.format(java.util.Locale.ROOT, "entityUpdateParallel: %d batches, %d zombies on workers, %d inline, %d failures; deferred: %d ragdoll, %d ballistics, %d emitter",
            batches, queued, inline, failures, ragdollsDeferred, ballisticsDeferred, emittersDeferred)
            + (timing && !pipeGuard.on ? String.format(java.util.Locale.ROOT, "; time (game thread): %.1f ms in the fork-join (workers' summed step time %.1f ms), %.1f ms in the deferred replay",
                wallNs / 1e6, taskNs.sum() / 1e6, drainNs / 1e6) : "");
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

    /** Whatever the filter: PathFindBehavior2 is not safe on a worker (its path changes under it), nor another mod's hook on an attack. */
    static boolean stateAllowed(Object state) {
        if (state == zombie.ai.states.PathFindState.instance()) return false;
        return !attackHooked || state != zombie.ai.states.AttackState.instance() && state != zombie.vehicles.AttackVehicleState.instance();
    }

    /**
     * Another mod hooks what an attacking zombie does to its victim (Modern Attack's grab escape keeps plain static fields and sets the
     * player's reaction there). A zombie changes state after its update, on the game thread, so its state now is the one the task would run.
     */
    static boolean attackHooked;

    static boolean hooksAttack(java.util.List<ModCompat.Target> theirs) {
        if (theirs == null) return false;
        for (ModCompat.Target t : theirs)
            if (t.className().equals("zombie.ai.states.AttackState") || t.className().equals("zombie.vehicles.AttackVehicleState")) return true;
        return ModCompat.hooks(theirs, "zombie.characters.IsoGameCharacter", "testDefense")
            || ModCompat.hooks(theirs, "zombie.characters.BodyDamage.BodyDamage", "AddRandomDamageFromZombie");
    }

    // ---- the bucket ----

    private static Slot[] slots = new Slot[0];
    private static Object[] items = new Object[256];
    private static float[] snap = new float[3 * 256];

    /** The position of queued entity i as it was when the batch was dispatched (x, y, z). Valid until the next batch. */
    static float snapX(int i) { return snap[3 * i]; }
    static float snapY(int i) { return snap[3 * i + 1]; }
    static float snapZ(int i) { return snap[3 * i + 2]; }

    /** The access, made on first use after every safety check passed; null (and the key latched off) when one did not. */
    static Access ready() {
        Access a = access;
        if (a != null) return a;
        try {
            if (!linesLocked(zombie.pathfind.PolygonalMap2.class)) {   // without the lock, workers corrupt the point pool for good
                guard.on = false;
                Log.say("entityUpdateParallel off: PolygonalMap2's line checks are not locked");
                return null;
            }
            if (!requestsLocked(zombie.pathfind.PolygonalMap2.class) || !requestsLocked(zombie.pathfind.nativeCode.PathfindNative.class)) {
                guard.on = false;
                Log.say("entityUpdateParallel off: the path requests are not locked");
                return null;
            }
            if (!puddlesLocked(zombie.iso.IsoPuddlesCompute.class)) {
                guard.on = false;
                Log.say("entityUpdateParallel off: the puddle computation is not locked");
                return null;
            }
            if (!methodsLocked(zombie.core.properties.PropertyContainer.class, "initSurface")
                    || !methodsLocked(zombie.iso.IsoGridSquare.class, "isFree", "isNotBlocked")
                    || !methodsLocked(zombie.iso.areas.isoregion.data.DataRoot.class, "getSquareFlags", "getIsoChunkRegion", "getIsoWorldRegion")) {
                guard.on = false;
                Log.say("entityUpdateParallel off: the surface, is-free and region lookups are not locked");
                return null;
            }
            // calm zombies walk; with entityUpdateSafeStates off, the other states with shared temporaries run on workers too
            for (String state : safeStates ? PipeRewrites.CALM_TEMPS : PipeRewrites.STATE_TEMPS.keySet()) {
                Class.forName(state.replace('/', '.'), true, UpdateBatch.class.getClassLoader());   // defined: its rewrite has run or never will
                if (!FastTransform.applied.contains("entityUpdateParallel|" + state)) {
                    guard.on = false;
                    Log.say("entityUpdateParallel off: the temporaries of " + state + " are not per worker");
                    return null;
                }
            }
            access = new Real();
            return access;
        } catch (Throwable t) {
            guard.on = false;
            Log.say("entityUpdateParallel off: " + t);
            return null;
        }
    }

    /**
     * Replaces the bucket's update(frame) body. Returns true when it ran the frame (the stock body is skipped); false leaves
     * everything to stock. Game thread, never throws.
     */
    public static boolean onBucket(Object bucket, int frame) {
        try {
            if (!enabled()) return false;
            Access a = ready();
            if (a == null) return false;
            if (combined && a instanceof Real r0) return queue(r0, bucket, frame);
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

    /** Room for n slots and snapshots; each queued entity's start position and a fresh slot. */
    private static void prep(int n, Object[] its, Access a) {
        if (snap.length < 3 * n) snap = new float[3 * Math.max(n, snap.length / 3 * 2)];
        if (slots.length < n) {
            int old = slots.length;
            slots = java.util.Arrays.copyOf(slots, Math.max(n, old * 2));
            for (int i = old; i < slots.length; i++) slots[i] = new Slot();
        }
        for (int i = 0; i < n; i++) { a.position(its[i], snap, 3 * i); slots[i].reset(i); slots[i].clear(); }
    }

    private static void dispatch(int n, Object level, int frameMod, Access a) {
        prep(n, items, a);
        final Object[] its = items;
        final Slot[] sl = slots;
        batching = true;
        long w0 = timing ? System.nanoTime() : 0;
        try {
            FrameBatch.run(n, i -> {
                Slot s = sl[i];
                slot.set(s);
                long t0 = timing ? System.nanoTime() : 0;
                try { a.step(its[i], level); }
                catch (Throwable t) { s.failed = t; }
                finally { slot.remove(); if (timing) taskNs.add(System.nanoTime() - t0); }
            });
        } catch (Throwable t) {
            sl[0].failed = sl[0].failed == null ? t : sl[0].failed;
        } finally {
            long d0 = 0;
            if (timing) { d0 = System.nanoTime(); wallNs += d0 - w0; }
            try { drain(n, null, a); } finally {
                if (timing) drainNs += System.nanoTime() - d0;
                batching = false;
                if (check) { try { verify(n, frameMod, its, a); } catch (Throwable t) { /* dev check only */ } }
                java.util.Arrays.fill(its, 0, n, null);
            }
        }
        batches++;
        queued += n;
        Throwable bad = null;
        for (int i = 0; i < n && bad == null; i++) bad = sl[i].failed;
        if (bad != null) fail(bad);
    }

    // ---- devEntityUpdateCheck (Stage 3 S3-1): invariants after the join; a serial re-run is not possible (it would act twice) ----

    static boolean check;
    static long checkBad, checked, nextCheckLogNs;
    /** devEntityUpdateTime (C-204): task = summed time of the zombie steps (all threads), wall = game thread in FrameBatch.run (work + waiting), drain = the deferred replay. */
    static boolean timing;
    static final java.util.concurrent.atomic.LongAdder taskNs = new java.util.concurrent.atomic.LongAdder();
    static long wallNs, drainNs, inlineNs;   // inlineNs: the game thread's own steps inside a combined frame (pipeline)
    /** devEntityEvents: per-event fire counts and ns at the replay fire (game thread). Fires may nest (a Lua handler firing another event), so a nested fire is counted inside its parent's span too. */
    static boolean eventTiming;
    static final java.util.concurrent.atomic.LongAdder eventCalls = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder eventNs = new java.util.concurrent.atomic.LongAdder();
    /** Per event name {calls, ns}; fires and the drain are the game thread, so a plain map is fine. */
    static java.util.HashMap<String, long[]> eventStats;
    /** devEntityWait: pipeline flight decomposition per pipe frame (game thread): dispatch -> first task start, inline, help, help end -> finish, workers' summed step. */
    static boolean waitTiming;
    static long waitFrames;
    static final java.util.concurrent.atomic.LongAdder waitStartNs = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder waitInlineNs = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder waitHelpNs = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder waitTailNs = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder waitTaskNs = new java.util.concurrent.atomic.LongAdder();
    /** First task start stamp of the current pipe frame, 0 until one runs. A lost race only picks a slightly later start. */
    static volatile long firstStart;

    static void eventFire(String name, long ns) {
        eventCalls.increment();
        eventNs.add(ns);
        if (eventStats == null) eventStats = new java.util.HashMap<>();
        long[] s = eventStats.get(name);
        if (s == null) { s = new long[2]; eventStats.put(name, s); }
        s[0]++; s[1] += ns;
    }

    /** Total fires and ns, then the top 16 event names by fire time as name=calls/ms. */
    static String eventStatus() {
        long calls = eventCalls.sum();
        if (calls == 0) return "";
        StringBuilder b = new StringBuilder(256);
        b.append(String.format(java.util.Locale.ROOT, "devEntityEvents: %d events, %.1f ms in the fires", calls, eventNs.sum() / 1e6));
        eventStats.entrySet().stream()
            .sorted((x, y) -> Long.compare(y.getValue()[1], x.getValue()[1]))
            .limit(16)
            .forEach(e -> b.append(String.format(java.util.Locale.ROOT, "; %s=%d/%.1fms", e.getKey(), e.getValue()[0], e.getValue()[1] / 1e6)));
        if (eventStats.size() > 16) b.append("; ...");
        return b.toString();
    }

    // ---- devEntityReasons (F-001): why each zombie stays inline; index 0 = batched ----
    static final int R_FAKEDEAD = 1, R_BALLISTICS = 2, R_FALLING = 3, R_PATHFIND = 4, R_LIMBS = 5, R_GRAPPLE = 6, R_THREW = 7, R_CALM = 8;
    static final String[] R_NAMES = {"batched", "fakeDead", "ballistics", "falling", "pathFind", "limbs", "grapple", "threw"};
    /** Counts by reason (R_CALM + Calm.reason for the calm facts); null while the key is off. Game thread only. */
    static long[] reasons;

    static String reasonName(int i) { return i < R_CALM ? R_NAMES[i] : "calm." + Calm.REASONS[i - R_CALM]; }

    static String reasonStatus() {
        long[] r = reasons;
        if (r == null) return "";
        long total = 0;
        for (long v : r) total += v;
        if (total == 0) return "";
        StringBuilder b = new StringBuilder("devEntityReasons: ").append(total).append(" zombie classifications");
        for (int i = 0; i < r.length; i++) if (r[i] > 0) b.append(String.format(java.util.Locale.ROOT, "; %s %.1f %%", reasonName(i), 100.0 * r[i] / total));
        return b.toString();
    }

    static String waitStatus() {
        long f = waitFrames;
        if (f == 0) return "";
        return String.format(java.util.Locale.ROOT,
            "devEntityWait: %d pipe frames; dispatch->first task start %.3f ms, inline %.1f ms, help %.1f ms, help->finish %.3f ms, workers' summed step %.1f ms",
            f, waitStartNs.sum() / f / 1e6, waitInlineNs.sum() / f / 1e6, waitHelpNs.sum() / f / 1e6,
            waitTailNs.sum() / f / 1e6, waitTaskNs.sum() / f / 1e6);
    }
    /** The most a zombie may move in one frame step per unit of the bucket's multiplier, in squares (generous: a sprinter covers about a fifth of that). */
    static final float MAX_STEP = 1.0f;

    /**
     * Invariants over the n queued entities after their join: none moved further than MAX_STEP x frameMod from the position snapshot taken at
     * dispatch, and none is queued twice. Returns the number of violations; the first 10 are logged, and one summary line a minute.
     */
    static int verify(int n, int frameMod, Object[] its, Access a) {
        float[] now = new float[3];
        int bad = 0;
        java.util.IdentityHashMap<Object, Boolean> seen = new java.util.IdentityHashMap<>();
        for (int i = 0; i < n; i++) {
            checked++;
            if (seen.put(its[i], Boolean.TRUE) != null) { bad++; report("a zombie is queued twice"); continue; }
            a.position(its[i], now, 0);
            float dx = now[0] - snapX(i), dy = now[1] - snapY(i);
            if (Math.abs(dx) > MAX_STEP * frameMod || Math.abs(dy) > MAX_STEP * frameMod || now[2] != snapZ(i) && Math.abs(now[2] - snapZ(i)) > 1.01f) {
                bad++;
                report("a zombie moved (" + dx + ", " + dy + ", " + (now[2] - snapZ(i)) + ") in one step at multiplier " + frameMod);
            }
        }
        long t = System.nanoTime();
        if (nextCheckLogNs == 0) nextCheckLogNs = t + 60_000_000_000L;
        else if (t >= nextCheckLogNs) {
            nextCheckLogNs = t + 60_000_000_000L;
            Log.say("devEntityUpdateCheck: " + checked + " zombie steps checked, " + checkBad + " violations");
        }
        return bad;
    }

    private static void report(String what) { if (checkBad++ < 10) Log.say("devEntityUpdateCheck: " + what); }

    // ---- devEntityBE: wall time of the stock ballistics/emitter bodies on the game thread, stock OFF path and the deferred replay
    // both, so the replay's drain cost can be netted against the same work without the batch (F-001) ----

    static boolean beTiming;
    static final java.util.concurrent.atomic.LongAdder beBallNs = new java.util.concurrent.atomic.LongAdder(),
            beEmNs = new java.util.concurrent.atomic.LongAdder(), beBallCalls = new java.util.concurrent.atomic.LongAdder(),
            beEmCalls = new java.util.concurrent.atomic.LongAdder();
    /** Enter stamp of the innermost timed body on this thread, 0 = none. Worker threads stamp too but their exits discard the
     * sample (capturing); a nested body hides its parent's span, so nesting slightly undercounts (rare; accepted). */
    private static final ThreadLocal<Long> beT0 = ThreadLocal.withInitial(() -> 0L);

    public static void beBallEnter() { if (beTiming) beT0.set(System.nanoTime()); }

    public static void beEmEnter() { if (beTiming) beT0.set(System.nanoTime()); }

    public static void beBallExit() {
        if (!beTiming) return;
        long t0 = beT0.get();
        beT0.set(0L);
        if (t0 != 0 && Threads.main()) { beBallNs.add(System.nanoTime() - t0); beBallCalls.increment(); }
    }

    public static void beEmExit() {
        if (!beTiming) return;
        long t0 = beT0.get();
        beT0.set(0L);
        if (t0 != 0 && Threads.main()) { beEmNs.add(System.nanoTime() - t0); beEmCalls.increment(); }
    }

    static String beStatus() {
        return String.format(java.util.Locale.ROOT,
            "devEntityBE: %.1f ms ballistics in %d calls, %.1f ms emitter in %d calls (game thread, since start)",
            beBallNs.sum() / 1e6, beBallCalls.sum(), beEmNs.sum() / 1e6, beEmCalls.sum());
    }

    /**
     * Ragdoll contacts, then ballistics, then emitters, in queue order; then the Lua events. pom null: the per-bucket path, whose
     * multiplier is already set. Else each slot runs under its own bucket's multiplier (pom[i]), the events likewise.
     */
    private static void drain(int n, float[] pom, Access a) {
        for (int i = 0; i < n; i++) {   // the task threads' own counts, summed here on the game thread
            Slot s = slots[i];
            ragdollsDeferred += s.ragdollsCount; ballisticsDeferred += s.ballisticsCount; emittersDeferred += s.emittersCount; emittersFiltered += s.emittersFilteredCount;
        }
        try {
            for (int i = 0; i < n; i++) {
                Slot s = slots[i];
                if (s.ragdollN > 0 || (s.ragdolls != null && !s.ragdolls.isEmpty())) { if (pom != null) a.multiplier(pom[i]); drainRagdolls(s); }
            }
            for (int i = 0; i < n; i++) {
                Slot s = slots[i];
                if (s.ballisticsN > 0 || (s.ballistics != null && !s.ballistics.isEmpty())) { if (pom != null) a.multiplier(pom[i]); drainBallistics(s); }
            }
            for (int i = 0; i < n; i++) {
                Slot s = slots[i];
                if (s.emitterN > 0 || (s.emitters != null && !s.emitters.isEmpty())) { if (pom != null) a.multiplier(pom[i]); drainEmitters(s); }
            }
        } finally {
            for (int i = 0; i < n; i++) slots[i].clear();
            batching = false;
            if (pom == null) LuaReplay.replay(a::fire);
            else {
                LuaReplay.replay(c -> { int k = LuaReplay.current; if (k >= 0 && k < n) a.multiplier(pom[k]); a.fire(c); });
                a.multiplier(1.0f);
            }
        }
    }

    private static void drainRagdolls(Slot s) {
        for (int j = 0; j < s.ragdollN; j++) {
            try {
                ((zombie.core.physics.RagdollController) s.ragdollCtrls[j])
                    .vehicleCollision((zombie.characters.IsoZombie) s.ragdollZombies[j], (zombie.vehicles.BaseVehicle) s.ragdollVehicles[j]);
            } catch (Throwable t) { fail(t); }
        }
        runAll(s.ragdolls);
    }

    private static void drainBallistics(Slot s) {
        for (int j = 0; j < s.ballisticsN; j++) {
            try { BALLISTICS_CALL.invoke((zombie.characters.IsoGameCharacter) s.ballisticsChars[j]); }
            catch (Throwable t) { fail(t); }
        }
        runAll(s.ballistics);
    }

    private static void drainEmitters(Slot s) {
        for (int j = 0; j < s.emitterN; j++) {
            try { ((zombie.characters.IsoGameCharacter) s.emitterChars[j]).updateEmitter(); }
            catch (Throwable t) { fail(t); }
        }
        runAll(s.emitters);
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

    // ---- entityUpdatePipeline (Plan 33 A1): one combined flight per frame ----
    //
    // At the scheduler's update entry the frame is latched "combined" (never re-read mid-frame). Every bucket then only queues:
    // a batchable zombie goes to the frame queue with its bucket's multiplier and level next to it, everything else (players,
    // vehicles, animals, non-calm zombies) to the inline queue in walk order. At the scheduler's update exit the frame queue
    // flies on the workers (FrameBatch.startPipe) while the game thread runs the inline queue, each entity under its own bucket's
    // multiplier; then the join and the drain, in queue order, each slot under its own bucket's multiplier.
    // A worker reads its task's multiplier from its Worker.pom through the rewritten GameTime/IsoZombie/FrameDelay reads ({@link #pom});
    // the game thread keeps using GameTime's shared field, as stock.
    // After the inline queue the game thread claims any task no worker has started (FrameBatch.Pipe.help). Not built: devEntityOrderCheck.

    static final Guard pipeGuard = new Guard("entityUpdatePipeline");
    private static volatile boolean combined;                        // latched by begin(), cleared by end(); game thread
    private static Object[] fItems = new Object[256], fLevel = new Object[256], iItems = new Object[256], iLevel = new Object[256];
    private static float[] fPom = new float[256], iPom = new float[256];
    private static int fN, iN;
    static long combinedFrames, stockFrames, flown, inlineFlown;

    static String pipeStatus() {
        return String.format(java.util.Locale.ROOT, "entityUpdatePipeline: %d combined frames, %d on the flight, %d inline in them, %d frames stock (a player aims or attacks)",
            combinedFrames, flown, inlineFlown, stockFrames)
            + (timing ? String.format(java.util.Locale.ROOT, "; time (game thread): %.1f ms in the flight frames (%.1f ms of it its own inline steps; workers' summed step time %.1f ms), %.1f ms in the deferred replay",
                wallNs / 1e6, inlineNs / 1e6, taskNs.sum() / 1e6, drainNs / 1e6) : "");
    }

    /** The per-object multiplier the calling thread's update should see: a worker's task value, else GameTime's shared field. Rewritten reads call this. */
    public static float pom(zombie.GameTime g) {
        return Thread.currentThread() instanceof LuaGate.Worker w && w.pom != 0f ? w.pom : g.perObjectMultiplier;
    }

    /** No local player aims or attacks: calm zombies stay 12 squares off, but a firearm hit is not bound by that, so such a frame runs stock. */
    static boolean playersQuiet() {
        zombie.characters.IsoPlayer[] ps = zombie.characters.IsoPlayer.players;
        int n = zombie.characters.IsoPlayer.numPlayers;
        for (int i = 0; ps != null && i < n && i < ps.length; i++) {
            zombie.characters.IsoPlayer p = ps[i];
            if (p != null && (p.isAiming() || p.isAttacking())) return false;
        }
        return true;
    }

    /** MovingObjectUpdateScheduler.update entry (game thread, never throws): latches the frame combined or stock. */
    public static void begin() {
        try {
            combined = false;
            fN = iN = 0;
            if (!pipeGuard.on) return;
            if (!enabled() || ready() == null) return;
            if (!playersQuiet()) { stockFrames++; return; }
            combined = true;
        } catch (Throwable t) { combined = false; pipeGuard.fail(t); }
    }

    private static boolean queue(Real a, Object bucket, int frame) {
        List<?> list = a.list(bucket, frame);
        if (list == null) return false;   // stock runs this bucket; the queue so far still flies at the exit
        float fm = a.frameMod(bucket);
        Object lv = a.level(bucket);
        for (int i = 0; i < list.size(); i++) {
            Object o = list.get(i);
            switch (a.classify(o)) {
                case REMOVE -> a.remove(o);
                case SKIP -> a.reused(o);
                case BATCH -> {
                    if (fN == fItems.length) { fItems = java.util.Arrays.copyOf(fItems, fN << 1); fLevel = java.util.Arrays.copyOf(fLevel, fN << 1); fPom = java.util.Arrays.copyOf(fPom, fN << 1); }
                    fItems[fN] = o; fLevel[fN] = lv; fPom[fN++] = fm;
                }
                default -> {
                    if (iN == iItems.length) { iItems = java.util.Arrays.copyOf(iItems, iN << 1); iLevel = java.util.Arrays.copyOf(iLevel, iN << 1); iPom = java.util.Arrays.copyOf(iPom, iN << 1); }
                    iItems[iN] = o; iLevel[iN] = lv; iPom[iN++] = fm;
                }
            }
        }
        return true;
    }

    /** MovingObjectUpdateScheduler.update exit (game thread, never throws): flies the frame queue, runs the inline queue, joins, drains. */
    public static void end() {
        if (!combined) return;
        combined = false;
        Access a = access;
        try {
            if (a == null) return;
            fly(a, fN, fItems, fLevel, fPom, iN, iItems, iLevel, iPom);
            combinedFrames++;
        } catch (Throwable t) {
            pipeGuard.on = false;
            Log.say("entityUpdatePipeline off: " + t);
        } finally {
            java.util.Arrays.fill(fItems, 0, fN, null);
            java.util.Arrays.fill(iItems, 0, iN, null);
            try { if (a != null) a.multiplier(1.0f); } catch (Throwable ignored) { }
            fN = iN = 0;
        }
    }

    /** The combined frame: n queued zombies fly while the game thread runs the m inline entities; package-private for the tests. */
    static void fly(Access a, int n, Object[] its, Object[] lv, float[] pom, int m, Object[] inl, Object[] inlLv, float[] inlPom) {
        prep(n, its, a);
        final Slot[] sl = slots;
        java.util.function.IntConsumer task = i -> {
            Slot s = sl[i];
            slot.set(s);
            LuaGate.Worker w = Thread.currentThread() instanceof LuaGate.Worker x ? x : null;
            if (w != null) w.pom = pom[i]; else a.multiplier(pom[i]);   // the game thread running a task (pool busy) uses the shared field
            if (waitTiming && firstStart == 0) firstStart = System.nanoTime();
            long t0 = timing || waitTiming ? System.nanoTime() : 0;
            try { a.step(its[i], lv[i]); }
            catch (Throwable t) { s.failed = t; }
            finally {
                if (w != null) w.pom = 0f;
                slot.remove();
                long t1 = System.nanoTime();
                if (timing) taskNs.add(t1 - t0);
                if (waitTiming) waitTaskNs.add(t1 - t0);
            }
        };
        FrameBatch.Pipe pipe = null;
        batching = true;
        long w0 = timing ? System.nanoTime() : 0;
        long disp = waitTiming ? System.nanoTime() : 0;
        if (waitTiming) firstStart = 0;
        long h1 = 0;
        try {
            if (n > 0) {
                pipe = FrameBatch.startPipe(n, task);
                if (pipe == null) FrameBatch.run(n, task);   // the pool is busy: fly the old way, then the inline queue
            }
            long i0 = timing || waitTiming ? System.nanoTime() : 0;
            for (int k = 0; k < m; k++) { a.multiplier(inlPom[k]); a.step(inl[k], inlLv[k]); inline++; inlineFlown++; }
            long i1 = System.nanoTime();
            if (timing) inlineNs += i1 - i0;
            if (waitTiming) waitInlineNs.add(i1 - i0);
            a.multiplier(1.0f);
            long h0 = waitTiming ? System.nanoTime() : 0;
            if (pipe != null) pipe.help();   // the workers' tail: tasks nobody has started run here, under the shared field
            h1 = waitTiming ? System.nanoTime() : 0;
            if (waitTiming) waitHelpNs.add(h1 - h0);
            a.multiplier(1.0f);
        } catch (Throwable t) {
            sl[0].failed = sl[0].failed == null ? t : sl[0].failed;
        } finally {
            try { if (pipe != null) pipe.finish(); }
            catch (Throwable t) { if (n > 0) sl[0].failed = sl[0].failed == null ? t : sl[0].failed; }
            if (waitTiming && pipe != null) {
                if (firstStart != 0) waitStartNs.add(firstStart - disp);
                if (h1 != 0) waitTailNs.add(System.nanoTime() - h1);
                waitFrames++;
            }
            long d0 = 0;
            if (timing) { d0 = System.nanoTime(); wallNs += d0 - w0; }
            try { drain(n, pom, a); } finally { batching = false; if (timing) drainNs += System.nanoTime() - d0; }
        }
        if (check && n > 0) {   // C-382: the flown zombies get the same check as the per-bucket path, bounded by the largest multiplier
            float most = 1f;
            for (int i = 0; i < n; i++) most = Math.max(most, pom[i]);
            try { verify(n, (int) Math.ceil(most), its, a); } catch (Throwable t) { /* dev check only */ }
        }
        batches++;
        queued += n;
        flown += n;
        Throwable bad = null;
        for (int i = 0; i < n && bad == null; i++) bad = sl[i].failed;
        if (bad != null) fail(bad);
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
            if (!batching) return false;
            Slot s = slot.get();
            if (s == null) return false;
            s.addBallistics(character);
            s.ballisticsCount++;
            return true;
        } catch (Throwable t) { return false; }
    }

    /** RagdollController.vehicleCollision entry: true when the contact test was queued on the task's slot. */
    public static boolean deferRagdollVehicle(Object controller, Object zombie, Object vehicle) {
        try {
            if (!batching) return false;
            Slot s = slot.get();
            if (s == null) return false;
            s.addRagdoll(controller, zombie, vehicle);
            s.ragdollsCount++;
            return true;
        } catch (Throwable t) { return false; }
    }

    // ---- emitterDefer (K3): a task's emitter update runs at the join, in queue order, under the bucket's multiplier ----

    static long emittersFiltered;

    /** IsoGameCharacter.updateEmitter entry, after the idle skip: true when handled (silent-filtered or queued on the task's slot). */
    public static boolean deferEmitter(Object character) {
        try {
            if (!emitterOn || !batching) return false;
            Slot s = slot.get();
            if (s == null) return false;
            // Pre-filter silent non-listener emitters on the worker thread: avoids queueing ~85% of calm zombies onto game-thread replay.
            if (character instanceof zombie.characters.IsoZombie z) {
                var em = z.getEmitter();
                if (em != null && em.isClear() && !em.hasSoundsToStart()) {
                    s.emittersFilteredCount++;
                    return true;
                }
            }
            s.addEmitter(character);
            s.emittersCount++;
            return true;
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
            if (reasons != null) return okCounted(z);
            try {
                if (z.isFakeDead() || z.getBallisticsTarget() != null || z.isFalling() || !stateAllowed(z.getCurrentState())) return false;
                if (LimbsCoord.ownsNow(z)) return false;
                if (!safeStates) {
                    boolean gl = false, gd = false;
                    var g = z.getGrappleable();
                    if (g != null) { gl = g.isGrappling(); gd = g.isBeingGrappled(); }
                    return looseOk(gd, gl, z.isReanimatedPlayer());
                }
                return calmOk(Calm.of(z));
            } catch (Throwable t) { return false; }
        }

        /** devEntityReasons: the same filter, counting the first reason a zombie stays inline (game thread only). */
        private static boolean okCounted(zombie.characters.IsoZombie z) {
            int r;
            try {
                if (z.isFakeDead()) r = R_FAKEDEAD;
                else if (z.getBallisticsTarget() != null) r = R_BALLISTICS;
                else if (z.isFalling()) r = R_FALLING;
                else if (!stateAllowed(z.getCurrentState())) r = R_PATHFIND;
                else if (LimbsCoord.ownsNow(z)) r = R_LIMBS;
                else if (!safeStates) {
                    boolean gl = false, gd = false;
                    var g = z.getGrappleable();
                    if (g != null) { gl = g.isGrappling(); gd = g.isBeingGrappled(); }
                    r = looseOk(gd, gl, z.isReanimatedPlayer()) ? 0 : R_GRAPPLE;
                } else {
                    int c = Calm.reason(Calm.of(z));
                    r = c == 0 ? 0 : R_CALM + c;
                }
            } catch (Throwable t) { r = R_THREW; }
            reasons[r]++;
            return r == 0;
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
            if (UpdateBatch.eventTiming) {
                long t0 = System.nanoTime();
                fireStock(c);
                UpdateBatch.eventFire((String) c[0], System.nanoTime() - t0);
            } else fireStock(c);
        }

        private static void fireStock(Object[] c) {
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
