package ves.perf;

import me.zed_0xff.zombie_buddy.Patch;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Bridge's two reflection helpers answer from Lookup after the first success. Every advice body swallows failures: it never reaches Bridge's code. */
public final class Patches {
    private Patches() {}

    @Patch(className = "maeiro.viewpointextendedsupport.Bridge", methodName = "field")
    public static class BridgeField {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String cls, @Patch.Argument(1) String name, @Patch.Local("f") Field f) {
            try { f = Lookup.field(cls, name); } catch (Throwable ignored) { f = null; }
            return f != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String cls, @Patch.Argument(1) String name,
                                @Patch.Return(readOnly = false) Field ret, @Patch.Local("f") Field f) {
            try {
                if (f != null) ret = f;
                else Lookup.storeField(cls, name, ret);
            } catch (Throwable ignored) { }
        }
    }

    @Patch(className = "maeiro.viewpointextendedsupport.Bridge", methodName = "method")
    public static class BridgeMethod {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String cls, @Patch.Argument(1) String name,
                                    @Patch.Argument(2) Class<?>[] params, @Patch.Local("m") Method m) {
            try { m = Lookup.method(cls, name, params); } catch (Throwable ignored) { m = null; }
            return m != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String cls, @Patch.Argument(1) String name, @Patch.Argument(2) Class<?>[] params,
                                @Patch.Return(readOnly = false) Method ret, @Patch.Local("m") Method m) {
            try {
                if (m != null) ret = m;
                else Lookup.storeMethod(cls, name, params, ret);
            } catch (Throwable ignored) { }
        }
    }
}
