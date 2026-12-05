package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * luaStringPool: string.find/match/gmatch/gsub clone a StringPointer at nearly every pattern step,
 * and the engine hands each clone out of a synchronized pool that also tracks and releases them per
 * call. During load (until StringLib.onLoadingFinished, the first IngameState) a clone is a plain
 * object the GC reclaims, so the pool stays empty. Play is untouched: the engine's own pool runs
 * from onLoadingFinished on. A fresh pointer is indistinguishable to the matcher because the pooled
 * one is only reused after the call that held it released it.
 */
public final class StringPool {
    public static final Guard guard = new Guard("luaStringPool");

    static volatile boolean broken;
    private static volatile boolean inPlay;
    /** Racy on purpose: a status figure, not a gate. */
    static long unpooled;

    private static final VarHandle OWNER = ownerHandle();

    private StringPool() {}

    private static VarHandle ownerHandle() {
        try {
            return MethodHandles.privateLookupIn(se.krka.kahlua.stdlib.StringLib.StringPointer.class, MethodHandles.lookup())
                    .findVarHandle(se.krka.kahlua.stdlib.StringLib.StringPointer.class, "allocations",
                                   Class.forName("se.krka.kahlua.stdlib.StringLib$Allocations"));
        } catch (Throwable t) {
            Log.say("luaStringPool disabled, engine path resumes: StringPointer.allocations unreadable: " + t);
            broken = true;
            return null;
        }
    }

    public static void init() { guard.arm(); }

    /** True = the engine's pooled allocation is skipped and the advice supplies a fresh pointer. */
    public static boolean skip() { return guard.on && !broken && !inPlay; }

    /** From StringLib.onLoadingFinished on, the engine's own pool is in play. */
    public static void loadingFinished() { inPlay = true; }

    /** Owner set as the engine sets it: getClone() allocates through it. */
    @Guarded(value = "StringPool.guard", orElse = "null")
    public static se.krka.kahlua.stdlib.StringLib.StringPointer fresh(Object allocations) {
        se.krka.kahlua.stdlib.StringLib.StringPointer pointer = new se.krka.kahlua.stdlib.StringLib.StringPointer();
        try { OWNER.set(pointer, allocations); } catch (ClassCastException e) { /* stub in tests; engine passes a real Allocations */ }
        unpooled++;
        return pointer;
    }

    static void resetForTest() { broken = false; inPlay = false; unpooled = 0; guard.rearm(); }
}
