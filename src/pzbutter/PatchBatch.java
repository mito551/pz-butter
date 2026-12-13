package pzbutter;

import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.List;

/**
 * zbPatchBatch (C-294): ZombieBuddy rewrites each patch class's annotations (its own to ByteBuddy's) and redefines the class,
 * one redefineClasses call per patch class, from inside its transformer (R-293: ~1600 calls, ~46 s; each call walks every
 * loaded class). Here the rewrite runs for a whole collectPatches list at once: ZombieBuddy's own transformPatchClass with an
 * Instrumentation that records the new bytes, then ONE redefineClasses for all. Its later calls find no annotation of its own
 * left and return the class as it is. The class-level @Patch is not touched (applyPatches reads it). A failed batch changes
 * nothing: ZombieBuddy's own calls redo it one by one.
 */
public final class PatchBatch {
    private PatchBatch() {}

    static final Guard guard = new Guard("zbPatchBatch");

    public static boolean on() { return guard.on; }

    /** WovenJar.patches: the list ZombieBuddy's collectPatches answers. */
    public static void prepare(List<Class<?>> classes) {
        if (!guard.on || classes == null || classes.isEmpty()) return;
        try {
            Instrumentation real = ZbAccess.instrumentation();
            if (real != null) prepare(classes, real);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The number of classes redefined (in one call). */
    static int prepare(List<Class<?>> classes, Instrumentation real) throws Exception {
        if (!guard.on) return 0;
        Recording rec = new Recording(real);
        for (Class<?> c : classes) {
            Boolean delegates = ZbAccess.patchDelegates(c);
            if (delegates != null) ZbAccess.transformPatchClass(c, rec, 0, delegates);
        }
        if (rec.defs.isEmpty()) return 0;
        long t0 = System.nanoTime();
        real.redefineClasses(rec.defs.toArray(ClassDefinition[]::new));
        Log.say("zbPatchBatch: " + rec.defs.size() + " patch classes in one redefine, " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        return rec.defs.size();
    }

    /** Records ZombieBuddy's redefinitions instead of making them. */
    static final class Recording extends InstrumentationProxy {
        final List<ClassDefinition> defs = new ArrayList<>();
        Recording(Instrumentation d) { super(d); }
        @Override public void redefineClasses(ClassDefinition... ds) { defs.addAll(List.of(ds)); }
    }
}
