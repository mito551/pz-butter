package pzbutter;

import java.lang.reflect.Field;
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
    public static void init() { guard.arm(); WorldExitCleanup.register(RenderPoolFixes::scrubRenderDataPool); }

    private static Field field(Class<?> c, String name) {
        try { Field f = c.getDeclaredField(name); f.setAccessible(true); return f; }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Nulls the three references of every pooled entry. */
    public static void scrubRenderDataPool() {
        try {
            Object pool = field(Class.forName("zombie.core.rendering.RenderList"), "RDPool").get(null);
            if (pool instanceof Iterable<?> it) scrub(it, "mesh", "slotData", "instData");
        } catch (ClassNotFoundException | IllegalAccessException | IllegalStateException e) { /* absent: stock */ }
    }

    static void scrub(Iterable<?> entries, String... names) {
        for (Object e : entries) {
            if (e == null) continue;
            for (String n : names) { try { field(e.getClass(), n).set(e, null); } catch (IllegalAccessException | IllegalStateException x) { /* skip */ } }
        }
    }

    /** RenderJob.init(BodyParams) exit: the params are a throwaway whose transforms were copied. */
    @Guarded("guard")
    public static void releaseTempBodyParams(Object bodyParams) {
        if (bodyParams == null) return;
        Field f = field(bodyParams.getClass(), "diedBoneTransforms");
        try {
            if (f.get(bodyParams) instanceof Object[] arr) { releaseAll(arr, o -> { if (o instanceof zombie.util.IPooledObject p && !p.isFree()) p.release(); }); f.set(bodyParams, null); }
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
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
