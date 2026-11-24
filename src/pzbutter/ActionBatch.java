package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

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
    }

    static volatile Access access;
    private static volatile Set<String> pure;
    static boolean collecting;
    private static Object[] zs = new Object[256], cs = new Object[256];
    private static byte[] state = new byte[256];
    private static int n;
    private static final java.util.IdentityHashMap<Object, Boolean> stamps = new java.util.IdentityHashMap<>();

    static final byte OK = 1, BAILED = 2, FAILED = 3;

    static void init() {
        guard.on = Settings.enabled && Settings.flag("actionEvalParallel");
        dev = guard.on && Settings.flag("devActionEvalCheck");
        collecting = false;
        failures = 0;
    }

    static String status() {
        return "actionEvalParallel: " + buckets + " buckets, " + queued + " queued, " + ok + " evaluated on workers, " + bailed + " bailed, " + failed + " failed"
            + (dev ? ", " + mismatches + " differ from stock" : "") + (failures > 0 ? ", " + failures + " failures" : "");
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
                    for (Map.Entry<String, Boolean> e : CallbackPurity.classify(in.readAllBytes()).entrySet()) (e.getValue() ? out : impure).add(e.getKey());
                }
            }
        } catch (Throwable t) {
            Log.say("actionEvalParallel: callback classification failed, every callback counts as not pure: " + t);
            out.clear();
        }
        out.removeAll(impure);
        pure = out;
        return out;
    }

    static void pureForTest(Set<String> p) { pure = p; }

    // ---- the pass ----

    /** Bucket post-update loop entry (game thread). */
    public static void begin() {
        collecting = false;
        try {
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

    /** IsoGameCharacter.postUpdateAnimating, after the first part: true when the zombie was queued (the second part runs after the loop). */
    public static boolean queue(Object character) {
        try {
            if (!collecting || !Threads.main() || !(character instanceof zombie.characters.IsoZombie)) return false;
            Access a = access;
            Object c = a.context(character);
            if (c == null) return false;
            if (n == zs.length) { zs = Arrays.copyOf(zs, n * 2); cs = Arrays.copyOf(cs, n * 2); state = Arrays.copyOf(state, n * 2); }
            zs[n] = character;
            cs[n++] = c;
            queued++;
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
        int count = n;
        if (count == 0) return;
        Access a = access;
        boolean ran = false;
        try {
            buckets++;
            a.ensure(count);
            Arrays.fill(state, 0, count, (byte) 0);
            final Object[] c = cs;
            final byte[] st = state;
            int tasks = (count + chunk - 1) / chunk;
            FrameBatch.run(tasks, t -> {
                int to = Math.min(count, (t + 1) * chunk);
                for (int i = t * chunk; i < to; i++) {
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
                }
            });
            ran = true;
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
        }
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
            stamps.clear();
            Arrays.fill(zs, 0, count, null);
            Arrays.fill(cs, 0, count, null);
            n = 0;
        }
    }

    /** ActionContext.updateInternal entry: true when a worker evaluated this context in this flush (consumed). Game thread. */
    public static boolean stamped(Object ctx) {
        return !stamps.isEmpty() && stamps.remove(ctx) != null;
    }

    /** The callback slots' value getters: on a batch task, a callback that is not a plain read ends the task. */
    public static void callback(Object slot) {
        if (!PostBatch.inTask()) return;
        String k = ((zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlot) slot).getKey();
        if (!pure().contains(k)) throw PostBatch.BAIL;
    }

    // ---- test seams ----
    static void queueForTest(Object z, Object ctx) {
        if (n == zs.length) { zs = Arrays.copyOf(zs, n * 2); cs = Arrays.copyOf(cs, n * 2); state = Arrays.copyOf(state, n * 2); }
        zs[n] = z; cs[n++] = ctx;
    }
    static int queuedForTest() { return n; }

    // ---- the real access ----

    static final class Real implements Access {
        private final MethodHandle eval, rest;
        private final VarHandle next;
        private java.util.concurrent.ConcurrentHashMap<Integer, Object> copies = new java.util.concurrent.ConcurrentHashMap<>();

        Real() {
            eval = Game.method(zombie.characters.action.ActionContext.class, ActionRewrites.EVAL, MethodType.methodType(void.class));
            rest = Game.method(zombie.characters.IsoGameCharacter.class, ActionRewrites.REST, MethodType.methodType(void.class));
            next = Game.field(zombie.characters.action.ActionContext.class, "nextActionStateContainer", zombie.characters.action.ActionStateContainer.class);
            if (eval == null || rest == null || next == null) throw new IllegalStateException("actionEvalParallel: no pzb$ members (the classes were not rewritten)");
        }

        @Override public Object context(Object zombie) {
            zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) zombie;
            if (z.isAnimationRecorderActive()) return null;
            return z.getActionContext();
        }

        @Override public void eval(Object c) throws Throwable { eval.invoke((zombie.characters.action.ActionContext) c); }

        @Override public void rest(Object z) throws Throwable { rest.invoke((zombie.characters.IsoGameCharacter) z); }

        @Override public void ensure(int n) { }

        @Override public void keep(Object c, int slot) {
            zombie.characters.action.ActionStateContainer copy = new zombie.characters.action.ActionStateContainer();
            copy.set((zombie.characters.action.ActionStateContainer) next.get((zombie.characters.action.ActionContext) c));
            copies.put(slot, copy);
        }

        @Override public boolean sameAsKept(Object c, int slot) {
            zombie.characters.action.ActionStateContainer copy = (zombie.characters.action.ActionStateContainer) copies.remove(slot);
            return copy == null || copy.equalTo((zombie.characters.action.ActionStateContainer) next.get((zombie.characters.action.ActionContext) c));
        }
    }
}
