package pzbutter;

import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Map;

import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.expose.LuaJavaInvoker;
import se.krka.kahlua.integration.expose.caller.MethodCaller;
import se.krka.kahlua.vm.LuaCallFrame;

/**
 * luaJavaFast (Plan 33 G3 Parity, inspired by PZO's call stubs): once a LuaJavaInvoker has been called 64 times, a call of the plain shape
 * (a MethodCaller, fixed arity, no ReturnValues parameter, and as many Lua arguments as the method has parameters) skips the pooled
 * MethodArguments and ReturnValues: the arguments are read off the Lua frame, checked and converted exactly as LuaJavaInvoker.prepareCall does
 * (Class.isInstance, else the invoker's own converter manager, null stays null), the target is called through the MethodHandle luaCallInvoker
 * builds, and the result is pushed the way ReturnValues.push does. Anything stock would fail, report or treat differently returns -1 before any
 * side effect and stock runs from the start. An exception of the target is logged the way MethodCaller logs it, and the call returns 0 results.
 * ponytail: arguments still go through the manager when they are not already the parameter's class (the converter call is most of
 * what is left); inlining numbers needs a probe of the manager's rules.
 */
public final class LuaFastCall {
    private LuaFastCall() {}

    public static final Guard guard = new Guard("luaJavaFast");
    static final int AFTER = 64;

    private static final class State {
        int calls;
        Plan plan;
        boolean none;
    }

    private record Plan(KahluaConverterManager manager, Class<?> clazz, Class<?>[] types, boolean hasSelf, LuaPatches.Invoker inv) {}

    /** Identity keyed: LuaJavaInvoker.equals and hashCode walk the caller, which would cost what the stub saves. */
    private static final Map<Object, State> states = java.util.Collections.synchronizedMap(new IdentityHashMap<>());

    static void init() { guard.arm(); }

    static void reset() { states.clear(); }

    private static Object field(Object o, String name) throws Exception {
        Field f = LuaJavaInvoker.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    /** Null when the invoker is not of the covered shape. */
    private static Plan planOf(LuaJavaInvoker inv) throws Exception {
        Object caller = field(inv, "caller");
        if (!(caller instanceof MethodCaller mc)) return null;
        if ((Boolean) field(inv, "hasVarargs") || (Boolean) field(inv, "needsReturnValues")) return null;
        LuaPatches.Invoker target = LuaPatches.invokerOf(mc);
        return new Plan((KahluaConverterManager) field(inv, "manager"), (Class<?>) field(inv, "clazz"),
            ((Class<?>[]) field(inv, "parameterTypes")).clone(), (Boolean) field(inv, "hasSelf"), target);
    }

    /** The number of results of the call, or -1 when stock must run it. Never throws. */
    public static int fast(LuaJavaInvoker inv, LuaCallFrame f, int n) {
        try {
            if (!guard.on) return -1;
            State s = states.computeIfAbsent(inv, k -> new State());
            Plan p = s.plan;
            if (p == null) {
                if (s.none || ++s.calls < AFTER) return -1;
                try { p = planOf(inv); } catch (Throwable t) { p = null; }
                if (p == null) { s.none = true; return -1; }
                s.plan = p;
            }
            int off = p.hasSelf ? 1 : 0, np = p.types.length;
            if (n - off != np) return -1;                                  // too few or too many: stock reports or tolerates it
            Object self = null;
            if (p.hasSelf) {
                self = n > 0 ? f.get(0) : null;
                if (self == null || !p.clazz.isInstance(self)) return -1;  // stock's syntax error
            }
            Object[] a = new Object[np];
            for (int i = 0; i < np; i++) {
                Object v = f.get(off + i);
                Class<?> t = p.types[i];
                Object c = v;
                if (!t.isInstance(v)) {
                    if (v == null) { if (t.isPrimitive()) return -1; }     // a null into a primitive: stock's exception
                    else {
                        c = p.manager.fromLuaToJava(v, t);
                        if (c == null) return -1;                           // stock's "expected argument of type"
                    }
                }
                a[i] = c;
            }
            Object recv = p.hasSelf ? self : p.inv.owner;
            Object r;
            try {
                r = p.inv.apply(recv, a);
            } catch (Throwable t) {
                LuaPatches.logCallerError(t);
                return 0;
            }
            return p.inv.hasRet ? f.push(p.manager.fromJavaToLua(r)) : 0;
        } catch (Throwable t) {
            guard.fail(t);
            return -1;
        }
    }
}
