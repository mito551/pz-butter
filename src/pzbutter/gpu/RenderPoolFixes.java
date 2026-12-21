package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.function.Consumer;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * renderPoolLeakFix (audit M-08, M-10): RenderList's RenderData pool keeps the last frame's slot data, instance data and
 * mesh on every pooled entry until reused; they are dropped on world exit. FBORenderCorpses builds a throwaway BodyParams
 * for each body whose pooled bone transforms are cloned again into the render job and never released: they go back to
 * the pool right after the copy. (RenderList's texture-array pool is bounded and reused, so it is left alone.)
 */
@On(Threads.Kind.ANY)
public final class RenderPoolFixes {
    public static final Guard guard = new Guard("renderPoolLeakFix");

    @Guarded("guard")
    public static void init() { if (guard.arm()) WorldExitCleanup.register(RenderPoolFixes::scrubRenderDataPool); }   // the hook runs with worldExitCleanupFix off too: only when this key is on

    /** Nulls the three references of every pooled entry (world exit: no model is drawn then; a racing draw's exception is caught by the hook runner). */
    public static void scrubRenderDataPool() {
        try {
            Object pool = Game.peek(Class.forName("zombie.core.rendering.RenderList"), "RDPool", null);
            if (pool instanceof Iterable<?> it) scrub(it, "mesh", "slotData", "instData");
        } catch (ClassNotFoundException | IllegalStateException e) { /* absent: stock */ }
    }

    static void scrub(Iterable<?> entries, String... names) {
        for (Object e : entries) {
            if (e == null) continue;
            for (String n : names) { try { Game.poke(e.getClass(), n, e, null); } catch (IllegalStateException x) { /* skip */ } }
        }
    }

    /** RenderJob.init(BodyParams) exit: the params are a throwaway whose transforms were copied. Stock while the key is off. */
    @Guarded(value = "guard", check = true)
    public static void releaseTempBodyParams(Object bodyParams) {
        if (bodyParams == null) return;
        VarHandle h = died(bodyParams.getClass());
        if (h != null && h.get(bodyParams) instanceof Object[] arr) {
            releaseAll(arr, o -> { if (o instanceof zombie.util.IPooledObject p && !p.isFree()) p.release(); });
            h.set(bodyParams, null);
        }
    }

    private static Class<?> diedOwner;
    private static VarHandle diedHandle;

    /** The BodyParams field, bound once per class (one class in the game): no reflection per corpse job. */
    private static synchronized VarHandle died(Class<?> c) {
        if (c != diedOwner) {
            diedHandle = null;
            try { diedHandle = Game.field(c, "diedBoneTransforms", Game.fieldOf(c, "diedBoneTransforms").getType()); } catch (IllegalStateException e) { /* absent: stock */ }
            diedOwner = c;
        }
        return diedHandle;
    }

    static void releaseAll(Object[] arr, Consumer<Object> release) {
        for (Object o : arr) if (o != null) release.accept(o);
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCorpses$RenderJob", methodName = "init")
    @Uses({"renderPoolLeakFix"})
    public static class CorpseJobInit {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) Object bodyParams) { RenderPoolFixes.releaseTempBodyParams(bodyParams); }
    }
}
