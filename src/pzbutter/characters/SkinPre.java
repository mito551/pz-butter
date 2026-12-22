package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;

/**
 * Phase K11, {@code skinTransformsPrecompute}: after a zombie's bones were rebuilt on a frame worker, the same worker also computes the
 * skin-transform sets of the models that zombie drew last frame (body, hair, each clothing item). The player's pool still holds
 * exactly those sets (the animation update moves the active list onto the pool); the worker asks the game's own
 * {@code getSkinTransforms(skinningData)} for each, which re-uses a pooled set, marks it dirty and multiplies it, so the render phase on
 * the game thread finds the set clean. Same matrices as stock, earlier and on another thread. A model new this frame is computed on the
 * game thread as stock; a set no longer drawn costs a few multiplies. At most 16 sets per player.
 * <p>Needs {@code animBonesParallel} (the worker job is its batch). A throw is counted on the key's guard and the stock render computes the set.
 */
public final class SkinPre {
    private SkinPre() {}

    static final Guard guard = new Guard("skinTransformsPrecompute");
    static final int MAX = 16;
    static final LongAdder players = new LongAdder(), sets = new LongAdder();

    /** How the pool of one player is read and one set computed. The real one is {@link Real}; tests use a fake. */
    interface Pool {
        /** The skinning data of the player's pooled sets into {@code into} (at most its length); returns how many. */
        int sets(Object player, Object[] into);
        void compute(Object player, Object skinningData);
    }

    static volatile Pool pool;
    private static final ThreadLocal<Object[]> work = ThreadLocal.withInitial(() -> new Object[MAX]);

    static void init() {
        guard.on = Settings.enabled && Settings.flag("skinTransformsPrecompute") && Settings.flag("animBonesParallel");
        Features.run("SkinPalette", SkinPalette::init);   // reads guard.on
    }

    static String status() { return "skinTransformsPrecompute: " + players.sum() + " players, " + sets.sum() + " sets"; }

    /** AnimBatch worker job, after the bones of {@code player} were rebuilt. Any thread; never throws. */
    public static void after(Object player) {
        if (!guard.on) return;
        Object[] w = work.get();
        try {
            Pool k = pool;
            if (k == null) pool = k = new Real();
            int n = Math.min(k.sets(player, w), MAX);
            for (int i = 0; i < n; i++) k.compute(player, w[i]);
            players.increment();
            sets.add(n);
        } catch (Throwable t) {
            guard.fail(t);
        } finally {
            java.util.Arrays.fill(w, null);
        }
    }

    /**
     * The set whose transforms array is {@code ts}, on the active list from {@code head}. The game's pool hands out the first pooled set with
     * the right bone count, not the set that was listed for that skinning data, so the set must be found from the array getSkinTransforms
     * returned: stamping the wrong set let a palette outlive a recompute of the array's real owner (stretched limbs, C-197).
     */
    static <S> S owner(S head, java.util.function.UnaryOperator<S> next, java.util.function.Function<S, Object> transforms, Object ts) {
        for (S sd = head; sd != null; sd = next.apply(sd)) if (transforms.apply(sd) == ts) return sd;
        return null;
    }

    static final class Real implements Pool {
        private final VarHandle head, active, next, skinnedTo, transforms;

        Real() throws ReflectiveOperationException {
            Class<?> ap = zombie.core.skinnedmodel.animation.AnimationPlayer.class;
            Class<?> std = Class.forName("zombie.core.skinnedmodel.animation.AnimationPlayer$SkinTransformData", false, ap.getClassLoader());
            head = Game.lookup(ap).findVarHandle(ap, "skinTransformDataPool", std);
            MethodHandles.Lookup l = Game.lookup(std);
            active = Game.lookup(ap).findVarHandle(ap, "skinTransformData", std);
            next = l.findVarHandle(std, "next", std);
            transforms = l.findVarHandle(std, "transforms", org.lwjgl.util.vector.Matrix4f[].class);
            skinnedTo = l.findVarHandle(std, "skinnedTo", zombie.core.skinnedmodel.model.SkinningData.class);
        }

        @Override public int sets(Object player, Object[] into) {
            int n = 0;
            synchronized (player) {   // the same monitor the game's getSkinTransformData takes
                for (Object sd = head.get((zombie.core.skinnedmodel.animation.AnimationPlayer) player); sd != null && n < into.length; sd = next.get(sd)) {
                    Object to = skinnedTo.get(sd);
                    if (to != null) into[n++] = to;
                }
            }
            return n;
        }

        @Override public void compute(Object player, Object skinningData) {
            var p = (zombie.core.skinnedmodel.animation.AnimationPlayer) player;
            var ts = p.getSkinTransforms((zombie.core.skinnedmodel.model.SkinningData) skinningData);
            if (!SkinPalette.on) return;
            Object set;
            synchronized (player) { set = owner(active.get(p), sd -> next.get(sd), sd -> transforms.get(sd), ts); }
            if (set != null) SkinPalette.store(set, ts);
        }
    }
}
