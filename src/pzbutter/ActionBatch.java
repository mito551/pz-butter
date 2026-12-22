package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

// TODO: Variant rounds (V-003)
/**
 * Phase K9, {@code actionEvalParallel}: a zombie's action-state transitions ({@code ActionContext.updateInternal}'s evaluation half) on
 * the frame workers. Inside a zombie post-update bucket loop an eligible zombie runs the first part of {@code postUpdateAnimating}
 * (forward direction, aim angle, turning flags: the inputs the conditions read) and is queued; at the end of the loop the workers
 * evaluate every queued context into its own "next" container, and the game thread then runs each zombie's second part in queue
 * order (state change with history and enter/exit hooks, the animator, the model slot), now finding its context stamped, so only the
 * state transfer is left of the update. A context whose evaluation read a callback that is not a plain read ({@link CallbackPurity}),
 * ran a Lua condition or threw is evaluated by the game thread as stock in its second part.
 * <p>Not exact: a queued zombie's second part runs after the whole bucket loop, not at its place in it. {@code devActionEvalCheck}
 * leaves the contexts unstamped, lets stock evaluate and compares it with the worker's result. Client single player only.
 */
public final class ActionBatch {
    private ActionBatch() {}

    static final Guard guard = new Guard("actionEvalParallel");
    static final Guard animGuard = new Guard("animatorParallel");
    /** animatorPipeline: the game thread dispatches each zombie's recorded events in queue order while the workers still run the later ones. */
    static volatile boolean pipeOn;
    static long animRan, animInline, animFailed, eventsDispatched;
    /** Impure callbacks the vanilla zombie animation sets read, snapshotted on the game thread for an animator task. Any other impure callback read on a task fails the task. */
    /** Zombies whose animation conditions include a value that writes when read (crawlers, getting up, attacking a vehicle). */
    static boolean animatesOnWorker(boolean crawler, String state) {
        return !crawler && !(state != null && (state.equals("getup") || state.startsWith("attackvehicle")));
    }

    /** bHasTarget and shouldSprint call setTarget(null) when read while the target has a reanimated corpse, and the snapshot reads
     * them whether or not a condition names them: such a zombie animates on the game thread, as stock. */
    static boolean targetReadWrites(Object target) {
        return target instanceof zombie.characters.IsoGameCharacter t && t.getReanimatedCorpse() != null;
    }

    static final String[] SNAP_KEYS = {"bHasTarget", "shouldSprint",
        // the other callbacks the zombie animation files name that the purity check refuses although their code writes nothing
        // (traced through every call, 2026-11-29); the six that do write are kept off workers by animatesOnWorker
        "attacktype", "bbeinggrappled", "bhardfall", "bhardfall2", "bknockeddown", "blandlight", "hitforce", "previousstate",
        "sharedgrappleanimnode", "sprint", "stateeventdelaytimer",
        // these two lazily create objects when read: the first read has to happen on the game thread
        "canragdoll", "useragdollvehiclecollision"};
    static final java.util.IdentityHashMap<Object, Object> SNAP = new java.util.IdentityHashMap<>();

    /** The animator task's own state (per thread). */
    private static final class AnimCtx { boolean on; ArrayList<Object[]> events; }
    private static final FrameBatch.Phase<AnimCtx> ANIM = new FrameBatch.Phase<>(AnimCtx::new);
    /** Active animator worker count: avoids ThreadLocal.get() on every callback/event outside animator batches. */
    private static final java.util.concurrent.atomic.AtomicInteger activeAnimTasks = new java.util.concurrent.atomic.AtomicInteger();
    /** A task read an impure callback that has no snapshot. */
    static final class AnimFail extends RuntimeException { AnimFail(String key) { super("impure callback read on an animator task: " + key); } }
    static boolean dev;
    static long buckets, queued, ok, bailed, failed, mismatches, failures;
    static int chunk = 8;

    /** How the batch reaches a zombie's context. The real one is {@link Real}; tests use a fake. */
    interface Access {
        /** The zombie's action context, or null when the zombie must not be queued. */
        Object context(Object zombie);
        /** The evaluation half; may throw {@link PostBatch#BAIL}. */
        void eval(Object context) throws Throwable;
        /** The second part of postUpdateAnimating. Game thread. */
        void rest(Object zombie) throws Throwable;
        /** Dev check: a copy of the worker's result, and whether the context's next container equals it now. */
        void keep(Object context, int slot);
        boolean sameAsKept(Object context, int slot);
        void ensure(int n);
        // K10 (animatorParallel)
        /** The pieces of the second part. Game thread. */
        void restA(Object zombie) throws Throwable;
        void anim(Object zombie) throws Throwable;
        void restB(Object zombie) throws Throwable;
        /** Whether the zombie's animator may run on a worker. */
        boolean armed(Object zombie);
        /** Reads the impure callbacks the animator may ask for (on the game thread) into {@link #SNAP}. */
        void snapshot(Object zombie);
        /** The recorded event call on the game thread. */
        void dispatch(Object[] event) throws Throwable;
        /** The rest of IsoGameCharacter.postUpdateInternal that stock runs right after the animating step. Game thread. */
        void tail(Object zombie) throws Throwable;
    }

    static volatile Access access;
    private static volatile Set<String> pure;
    private static volatile String[] pureTable;

    private static String[] buildTable(Set<String> set) {
        if (set == null || set.isEmpty()) return new String[0];
        int cap = Math.max(16, Integer.highestOneBit(set.size() * 4 - 1) << 1);
        String[] tbl = new String[cap];
        int mask = cap - 1;
        for (String s : set) {
            int i = s.hashCode() & mask;
            while (tbl[i] != null) i = (i + 1) & mask;
            tbl[i] = s;
        }
        return tbl;
    }

    private static boolean pureContains(String k) {
        if (k == null) return false;
        String[] tbl = pureTable;
        if (tbl == null) { pure(); tbl = pureTable; }
        int len = tbl.length;
        if (len == 0) return false;
        int mask = len - 1;
        int i = k.hashCode() & mask;
        for (;;) {
            String s = tbl[i];
            if (s == null) return false;
            if (s == k || s.equals(k)) return true;
            i = (i + 1) & mask;
        }
    }
    static boolean collecting;
    private static Object[] zs = new Object[256], cs = new Object[256];
    private static byte[] state = new byte[256];
    private static int n;
    private static final java.util.IdentityHashMap<Object, Boolean> stamps = new java.util.IdentityHashMap<>();

    static final byte OK = 1, BAILED = 2, FAILED = 3;

    static void init() {
        guard.on = Settings.enabled && Settings.flag("actionEvalParallel");
        animGuard.on = guard.on && Settings.flag("animatorParallel");
        pipeOn = animGuard.on && Settings.flag("animatorPipeline");
        animRan = animInline = animFailed = eventsDispatched = 0;
        ActionGuards.ready = null;
        dev = guard.on && Settings.flag("devActionEvalCheck");
        collecting = false;
        failures = 0;
    }

    static String status() {
        return "actionEvalParallel: " + buckets + " buckets, " + queued + " queued, " + ok + " evaluated on workers, " + bailed + " bailed, " + failed + " failed"
            + (dev ? ", " + mismatches + " differ from stock" : "") + (failures > 0 ? ", " + failures + " failures" : "")
            + (animGuard.on ? "; animator: " + animRan + " on workers, " + animInline + " inline, " + animFailed + " failed, " + eventsDispatched + " events replayed" : "");
    }

    // ---- the pure set ----

    static Set<String> pure() {
        Set<String> p = pure;
        if (p != null) return p;
        java.util.HashSet<String> out = new java.util.HashSet<>();
        java.util.HashSet<String> impure = new java.util.HashSet<>();
        try {
            ClassLoader l = ActionBatch.class.getClassLoader();
            for (String c : new String[] {"zombie/characters/IsoGameCharacter", "zombie/characters/IsoZombie"}) {
                try (var in = l.getResourceAsStream(c + ".class")) {
                    for (Map.Entry<String, Boolean> e : CallbackPurity.classify(in.readAllBytes()).entrySet())   // keyed as the slot's getKey() is
                        (e.getValue() ? out : impure).add(e.getKey().toLowerCase(java.util.Locale.ROOT).trim());
                }
            }
        } catch (Throwable t) {
            Log.say("actionEvalParallel: callback classification failed, every callback counts as not pure: " + t);
            out.clear();
        }
        out.removeAll(impure);
        if (!out.isEmpty()) out.addAll(TRACED_READS);   // empty = classification failed: nothing counts as pure
        pureTable = buildTable(out);
        pure = out;
        return out;
    }

    /** Getters the check refuses although every call they make writes nothing (traced through the bytecode 2026-11-29; mostly
     * methods the check cannot follow into another class). The values of the zombie transition rules that do write run only behind {@link ActionGuards}. */
    private static final java.util.List<String> TRACED_READS = java.util.List.of("bonfloor", "bknockeddown", "bmovingnetwork", "idle",
        "realstate", "reanimatetimer", "previousstate", "stateeventdelaytimer", "bbeinggrappled", "sharedgrappleanimnode");

    static void pureForTest(Set<String> p) { pureTable = p == null ? null : buildTable(p); pure = p; }

    // ---- the pass ----

    /** Bucket post-update loop entry (game thread). */
    public static void begin(Object bucket) {
        collecting = false;
        justQueued = null;
        try {
            mod = PostBatch.frameMod(bucket);
            nq(0);
            if (!guard.on || FrameBatch.width() <= 1 || !Threads.main()) return;
            if (zombie.network.GameServer.server || zombie.network.GameClient.client) return;
            if (access == null) access = new Real();
            collecting = true;
        } catch (Throwable t) {
            collecting = false;
            failures++;
            guard.fail(t);
        }
    }

    private static void nq(int v) { n = v; }

    /** The bucket's frame mod (GameTime's per-object multiplier while its objects update). */
    private static float mod = 1f;
    private static Object justQueued;

    /** IsoGameCharacter.postUpdateInternal after postUpdateAnimating: true when the character was just queued (its tail runs after its second part). */
    public static boolean deferredTail(Object character) {
        if (justQueued != character) return false;
        justQueued = null;
        return true;
    }

    /** IsoGameCharacter.postUpdateAnimating, after the first part: true when the zombie was queued (the second part runs after the loop). */
    public static boolean queue(Object character) {
        justQueued = null;
        try {
            if (!collecting || !Threads.main() || !(character instanceof zombie.characters.IsoZombie) || LimbsCoord.owns(character)) return false;
            Access a = access;
            Object c = a.context(character);
            if (c == null) return false;
            if (n == zs.length) { zs = Arrays.copyOf(zs, n * 2); cs = Arrays.copyOf(cs, n * 2); state = Arrays.copyOf(state, n * 2); }
            zs[n] = character;
            cs[n++] = c;
            queued++;
            justQueued = character;
            return true;
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
            return false;
        }
    }

    /**
     * Bucket post-update loop exit, also on a throw (game thread): evaluates the queue on the workers, then runs every queued zombie's
     * second part in queue order. Every queued zombie gets its second part, whatever happens.
     */
    public static void flush() {
        collecting = false;
        if (n == 0) return;
        try {
            PostBatch.setMultiplier(mod);   // the second parts and the workers see the bucket's multiplier, as in stock (the bucket body has put it back to 1 by now)
            flush0();
        } finally {
            PostBatch.setMultiplier(1.0f);
        }
    }

    /** The tail of postUpdateInternal (hit info, attack variables, ballistics) of every queued zombie, after its second part. */
    private static void tails(Access a, int count) {
        for (int i = 0; i < count; i++) {
            try { a.tail(zs[i]); } catch (Throwable t) { logTask("the tail of the post-update failed", t); }
        }
    }

    private static void flush0() {
        int count = n;
        Access a = access;
        boolean ran = false;
        try {
            buckets++;
            a.ensure(count);
            Arrays.fill(state, 0, count, (byte) 0);
            final Object[] c = cs;
            final byte[] st = state;
            ANIM.runChunked(count, chunk, (x, i) -> {
                PostBatch.enterTask();
                try {
                    a.eval(c[i]);
                    if (dev) a.keep(c[i], i);
                    st[i] = OK;
                } catch (PostBatch.Bail b) {
                    st[i] = BAILED;
                } catch (Throwable e) {
                    st[i] = FAILED;
                } finally { PostBatch.leaveTask(); }
            });
            ran = true;
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
        }
        if (animGuard.on) { animated(a, count, ran); return; }   // it runs the tails and empties the queue itself
        try {
            for (int i = 0; i < count; i++) {
                byte s = ran ? state[i] : 0;
                if (s == OK) ok++; else if (s == BAILED) bailed++; else failed++;
                if (s == OK && !dev) stamps.put(cs[i], Boolean.TRUE);
                try {
                    a.rest(zs[i]);
                } catch (Throwable t) {
                    try { zombie.core.logger.ExceptionLogger.logException(t); } catch (Throwable ignore) { }
                } finally {
                    stamps.remove(cs[i]);
                }
                if (dev && s == OK && !a.sameAsKept(cs[i], i)) {
                    if (mismatches++ == 0) Log.say("devActionEvalCheck: a zombie's state evaluated on a worker differs from the stock evaluation");
                }
            }
        } finally {
            try { tails(a, count); } finally {
                stamps.clear();
                Arrays.fill(zs, 0, count, null);
                Arrays.fill(cs, 0, count, null);
                n = 0;
            }
        }
    }

    private static void logTask(String what, Throwable t) {
        try { zombie.core.logger.ExceptionLogger.logException(t); } catch (Throwable ignore) { }
        if (animFailed <= 3) Log.say("animatorParallel: " + what + ": " + t);
    }

    /**
     * Phase K10, {@code animatorParallel}, the second parts in queue order with the animator in the middle: (1) every zombie's first
     * piece (state change, history, hooks) on the game thread; (2) the impure callbacks the animation sets read are read on the game
     * thread for every armed zombie; (3) the armed zombies' animator runs on the workers with its animation events recorded; (4) in
     * queue order the game thread runs the animator of a zombie that was not armed, replays the recorded events, then runs the last
     * piece (clear events, deltas, bones, model, light). A task that fails leaves its zombie as an exception would in stock (the last
     * piece is skipped); five failures switch the key off.
     */
    private static void animated(Access a, int count, boolean ran) {
        final byte SKIP = 1, FAILED = 2;
        byte[] st = new byte[count];
        boolean[] armed = new boolean[count];
        Throwable[] err = new Throwable[count];
        @SuppressWarnings("unchecked") ArrayList<Object[]>[] ev = new ArrayList[count];
        int[] kOf = new int[count];
        FrameBatch.Pipe pipe = null;
        try {
            for (int i = 0; i < count; i++) {
                byte s = ran ? state[i] : 0;
                if (s == OK) ok++; else if (s == BAILED) bailed++; else failed++;
                if (s == OK && !dev) stamps.put(cs[i], Boolean.TRUE);
                try {
                    a.restA(zs[i]);
                } catch (Throwable t) {
                    logTask("the first piece failed", t);
                    st[i] = SKIP;
                } finally {
                    stamps.remove(cs[i]);
                }
                if (dev && s == OK && !a.sameAsKept(cs[i], i) && mismatches++ == 0) Log.say("devActionEvalCheck: a zombie's state evaluated on a worker differs from the stock evaluation");
            }
            if (!SNAP.isEmpty()) SNAP.clear();
            int[] work = new int[count];
            int nw = 0;
            for (int i = 0; i < count; i++) {
                if (st[i] == SKIP || !a.armed(zs[i])) continue;
                try {
                    a.snapshot(zs[i]);
                    armed[i] = true;
                    work[nw++] = i;
                } catch (Throwable t) {
                    logTask("snapshot failed, the zombie runs its animator itself", t);
                }
            }
            final int total = nw;
            final java.util.function.IntConsumer body = k -> {
                int i = work[k];
                AnimCtx c = ANIM.ctx();
                activeAnimTasks.incrementAndGet();
                c.on = true;
                c.events = ev[i] = new ArrayList<>();
                PostBatch.enterTask();
                try {
                    a.anim(zs[i]);
                } catch (Throwable e) {
                    err[i] = e;
                    st[i] = FAILED;
                } finally {
                    PostBatch.leaveTask();
                    c.on = false;
                    c.events = null;
                    activeAnimTasks.decrementAndGet();
                }
            };
            if (pipeOn && total > 0) {
                for (int k = 0; k < total; k++) kOf[work[k]] = k;
                pipe = FrameBatch.startPipe(total, body);
            }
            if (pipe == null && total > 0) {
                int tasks = (total + 3) / 4;
                FrameBatch.run(tasks, t -> { for (int k = t * 4, to = Math.min(total, k + 4); k < to; k++) body.accept(k); });
            }
            if (pipe == null && !SNAP.isEmpty()) SNAP.clear();
            for (int i = 0; i < count; i++) {
                if (st[i] == SKIP) continue;
                if (armed[i] && pipe != null) pipe.await(kOf[i]);   // animatorPipeline: this zombie's events go out as soon as its task ended
                if (armed[i]) {
                    if (st[i] == FAILED) {
                        animFailed++;
                        logTask("an animator task failed, the zombie's last piece is skipped as an exception would in stock", err[i]);
                        if (animFailed >= 5) { animGuard.on = false; Log.say("animatorParallel off after repeated failures"); }
                        continue;
                    }
                    animRan++;
                    for (Object[] e : ev[i]) {
                        try { a.dispatch(e); eventsDispatched++; } catch (Throwable t) { logTask("a recorded animation event failed", t); }
                    }
                } else {
                    try { a.anim(zs[i]); animInline++; } catch (Throwable t) { logTask("the animator failed", t); continue; }
                }
                try { a.restB(zs[i]); } catch (Throwable t) { logTask("the last piece failed", t); }
            }
        } finally {
            if (pipe != null) { try { pipe.finish(); } catch (Throwable t) { logTask("the animator pipeline ended badly", t); } }
            if (!SNAP.isEmpty()) SNAP.clear();
            try { tails(a, count); } finally {
                stamps.clear();
                Arrays.fill(zs, 0, count, null);
                Arrays.fill(cs, 0, count, null);
                n = 0;
            }
        }
    }

    /** ActionContext.updateInternal entry: true when a worker evaluated this context in this flush (consumed). Game thread. */
    public static boolean stamped(Object ctx) {
        return !stamps.isEmpty() && stamps.remove(ctx) != null;
    }

    /** The callback slots' value getters: on a batch task, a callback that is not a plain read ends the task. */
    public static void callback(Object slot) {
        if (!PostBatch.inTask() || (activeAnimTasks.get() != 0 && ANIM.ctx().on)) return;   // an animator task is served by snapshot()
        String k = ((zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlot) slot).getKey();
        if (!mayRun(k)) {
            PostBatch.note("callback " + k);
            throw PostBatch.BAIL;
        }
    }

    /** Whether an evaluation task may read this callback: a plain read, or a guarded value with its guards in place. */
    static boolean mayRun(String k) { return pureContains(k) || ActionGuards.GUARDED.contains(k) && ActionGuards.ready(); }

    /** AnimationVariableSlotCallback.getValue(): on an animator task, the game thread's snapshot of an impure callback; null runs the callback. */
    public static Object snapshot(Object slot) {
        if (activeAnimTasks.get() == 0) return null;
        AnimCtx c = ANIM.ctx();
        if (!c.on) return null;
        Object v = SNAP.get(slot);
        if (v != null) return v;
        String k = ((zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlot) slot).getKey();
        if (!pureContains(k)) throw new AnimFail(k);
        return null;
    }

    /** IsoGameCharacter.OnAnimEvent: on an animator task the call is recorded (true), to be run on the game thread in queue order. */
    public static boolean captureEvent(Object character, Object layer, Object track, Object event) {
        if (activeAnimTasks.get() == 0) return false;
        AnimCtx c = ANIM.ctx();
        if (!c.on || c.events == null) return false;
        c.events.add(new Object[] {character, layer, track, event});
        return true;
    }

    // ---- test seams ----
    static void queueForTest(Object z, Object ctx) {
        if (n == zs.length) { zs = Arrays.copyOf(zs, n * 2); cs = Arrays.copyOf(cs, n * 2); state = Arrays.copyOf(state, n * 2); }
        zs[n] = z; cs[n++] = ctx;
    }
    static int queuedForTest() { return n; }

    // ---- the real access ----

    static final class Real implements Access {
        private static final MethodHandle REST = Game.method(zombie.characters.IsoGameCharacter.class, ActionRewrites.REST, MethodType.methodType(void.class));
        private static final VarHandle NEXT = Game.field(zombie.characters.action.ActionContext.class, "nextActionStateContainer", zombie.characters.action.ActionStateContainer.class);
        private static final VarHandle CURRENT = Game.field(zombie.characters.action.ActionContext.class, "actionStateContainer", zombie.characters.action.ActionStateContainer.class);
        private static final MethodHandle REST_A = Game.method(zombie.characters.IsoGameCharacter.class, ActionRewrites.REST_A, MethodType.methodType(void.class));
        private static final MethodHandle ANIM_H = Game.method(zombie.characters.IsoGameCharacter.class, ActionRewrites.ANIM, MethodType.methodType(void.class));
        private static final MethodHandle REST_B = Game.method(zombie.characters.IsoGameCharacter.class, ActionRewrites.REST_B, MethodType.methodType(void.class));
        private static final MethodHandle TAIL = Game.method(zombie.characters.IsoGameCharacter.class, ActionRewrites.TAIL, MethodType.methodType(void.class));
        private java.util.concurrent.ConcurrentHashMap<Integer, Object> copies = new java.util.concurrent.ConcurrentHashMap<>();

        Real() {
            if (REST == null) throw new IllegalStateException("actionEvalParallel: no IsoGameCharacter.pzb$rest (the class was not rewritten)");
            if (NEXT == null || CURRENT == null) throw new IllegalStateException("actionEvalParallel: ActionContext has no state container fields");
        }

        @Override public Object context(Object zombie) {
            zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) zombie;
            if (z.isAnimationRecorderActive() || z.getCurrentSquare() == null || z.getReanimatedPlayer() != null) return null;   // the zombie's own post-update tail removes or copies these before the second part would run
            return z.getActionContext();
        }

        /** The evaluation half of updateInternal: copy the current state container into the next one and evaluate its transitions. */
        @Override public void eval(Object c) throws Throwable {
            var ctx = (zombie.characters.action.ActionContext) c;
            var n = (zombie.characters.action.ActionStateContainer) NEXT.get(ctx);
            n.set((zombie.characters.action.ActionStateContainer) CURRENT.get(ctx));
            n.evaluateCurrentState(ctx);
        }

        @Override public void rest(Object z) throws Throwable { REST.invokeExact((zombie.characters.IsoGameCharacter) z); }

        @Override public void ensure(int n) { }

        @Override public void tail(Object z) throws Throwable { TAIL.invokeExact((zombie.characters.IsoGameCharacter) z); }

        @Override public void restA(Object z) throws Throwable { REST_A.invokeExact((zombie.characters.IsoGameCharacter) z); }
        @Override public void anim(Object z) throws Throwable { ANIM_H.invokeExact((zombie.characters.IsoGameCharacter) z); }
        @Override public void restB(Object z) throws Throwable { REST_B.invokeExact((zombie.characters.IsoGameCharacter) z); }

        @Override public boolean armed(Object who) {
            zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) who;
            return z.getCurrentSquare() != null && z.getAdvancedAnimator() != null && !z.isBeingGrappled() && !z.isGrappling() && !z.isAnimationRecorderActive()
                && animatesOnWorker(z.isCrawling(), z.getCurrentActionContextStateName())
                && !targetReadWrites(z.getTarget());
        }

        // the pool never drops a handle and alloc() takes a global lock, so resolve each key and index once
        private static final zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle[] SNAP_HANDLES = java.util.Arrays.stream(SNAP_KEYS)
            .map(zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle::alloc).toArray(zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle[]::new);
        private static final int[] SNAP_INDICES = java.util.Arrays.stream(SNAP_HANDLES)
            .mapToInt(zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle::getVariableIndex).toArray();
        private static final VarHandle GV_SLOTS = Game.field(
            zombie.core.skinnedmodel.advancedanimation.AnimationVariableSource.class,
            "cachedGameVariableSlots",
            zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot[].class);

        @Override public void snapshot(Object who) {
            zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) who;
            zombie.core.skinnedmodel.animation.AnimationPlayer ap = z.getAnimationPlayer();
            if (ap != null) ap.isReady();   // runs initSkinningData: a changed model is set up here, not in the animator task
            zombie.characters.action.ActionContext ac = z.getActionContext();
            boolean hasStateVars = ac != null && ac.hasStateVariables();
            zombie.core.skinnedmodel.advancedanimation.AnimationVariableSource gv = z.getGameVariablesInternal();
            if (!hasStateVars && gv != null && GV_SLOTS != null) {
                var slots = (zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot[]) GV_SLOTS.get(gv);
                if (slots != null) {
                    int len = slots.length;
                    for (int idx : SNAP_INDICES) {
                        if (idx >= 0 && idx < len && slots[idx] instanceof zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotCallback<?> cb) {
                            Object v = cb.getValue();   // the slot's own value type; every typed getter reads through it
                            if (v != null) SNAP.put(cb, v);
                        }
                    }
                    return;
                }
            }
            for (zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle h : SNAP_HANDLES) {
                zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot slot = hasStateVars ? z.getVariable(h) : gv.getVariable(h);
                if (slot instanceof zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotCallback<?> cb) {
                    Object v = cb.getValue();   // the slot's own value type; every typed getter reads through it
                    if (v != null) SNAP.put(slot, v);
                }
            }
        }

        @Override public void dispatch(Object[] e) {
            ((zombie.characters.IsoGameCharacter) e[0]).OnAnimEvent((zombie.core.skinnedmodel.advancedanimation.AnimLayer) e[1],
                (zombie.core.skinnedmodel.animation.AnimationTrack) e[2], (zombie.core.skinnedmodel.advancedanimation.AnimEvent) e[3]);
        }

        @Override public void keep(Object c, int slot) {
            zombie.characters.action.ActionStateContainer copy = new zombie.characters.action.ActionStateContainer();
            copy.set((zombie.characters.action.ActionStateContainer) NEXT.get((zombie.characters.action.ActionContext) c));
            copies.put(slot, copy);
        }

        @Override public boolean sameAsKept(Object c, int slot) {
            zombie.characters.action.ActionStateContainer copy = (zombie.characters.action.ActionStateContainer) copies.remove(slot);
            return copy == null || copy.equalTo((zombie.characters.action.ActionStateContainer) NEXT.get((zombie.characters.action.ActionContext) c));
        }
    }
}
