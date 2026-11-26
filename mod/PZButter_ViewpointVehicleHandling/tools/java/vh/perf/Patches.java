package vh.perf;

import java.util.Objects;
import me.zed_0xff.zombie_buddy.Patch;

/** One advice class per item; nothing else. Every body is swallowed on failure. */
public final class Patches {
    private Patches() {}

    /** P2. Until proven the original runs and its answer is compared; "s" carries the skip so a gate change mid-call cannot lose the answer. */
    @Patch(className = "wt.immersive.Access", methodName = "field")
    public static class AccessField {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object o, @Patch.Argument(1) String name,
                                    @Patch.Local("v") Object v, @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (!FieldCache.gate.on) return false;
                v = FieldCache.read(o, name);
                p = v != FieldCache.MISS;
                s = p && FieldCache.check.proven();
                return s;
            } catch (Throwable t) { FieldCache.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret,
                                @Patch.Local("v") Object v, @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (s) ret = v;
                else if (p) FieldCache.check.observe(Objects.equals(v, ret));
            } catch (Throwable t) { FieldCache.gate.fail(t); }
        }
    }

    /** P3. No Java caller; the Lua sender skips a null. */
    @Patch(className = "wt.immersive.StructuralNetwork", methodName = "capture")
    public static class Capture {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object car, @Patch.Return(readOnly = false) String ret) {
            try {
                if (StateDedup.gate.on && ret != null && car != null) ret = StateDedup.filter(car, ret, System.currentTimeMillis());
            } catch (Throwable t) { StateDedup.gate.fail(t); }
        }
    }
}
