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

    private record Plan(KahluaConverterManager manager, Class<?> clazz, Class<?>[] types, boolean hasSelf, LuaPatches.Invoker inv,
                        java.util.function.Function<Object, Object>[] conv, boolean[] bool, LuaStubs.Stub stub) {}

    // ---- inline number conversion: only where the invoker's own manager is seen to answer the same ----

    private static final double[] PROBE = { 0, 1, -1, 0.4, 0.5, 0.6, 1.5, 2.5, -0.4, -0.5, -0.6, -1.5, 100.7, 255.9, 65536.2, -32768.7, 1e9, 3e9, -3e9,
        1e19, -1e19, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY };

    /** What a Lua double becomes for each numeric parameter type, as candidates; the first one the manager agrees with on every probe is used. */
    @SuppressWarnings("unchecked")
    private static java.util.function.Function<Object, Object>[] candidates(Class<?> t) {
        java.util.function.Function<Object, Object>[] none = new java.util.function.Function[0];
        if (t == int.class || t == Integer.class) return new java.util.function.Function[] { d -> (int) (double) (Double) d, d -> (int) Math.round((Double) d) };
        if (t == long.class || t == Long.class) return new java.util.function.Function[] { d -> (long) (double) (Double) d, d -> Math.round((Double) d) };
        if (t == float.class || t == Float.class) return new java.util.function.Function[] { d -> (float) (double) (Double) d };
        if (t == double.class) return new java.util.function.Function[] { d -> d };
        if (t == short.class || t == Short.class) return new java.util.function.Function[] { d -> (short) (int) (double) (Double) d, d -> (short) (long) (double) (Double) d };
        if (t == byte.class || t == Byte.class) return new java.util.function.Function[] { d -> (byte) (int) (double) (Double) d, d -> (byte) (long) (double) (Double) d };
        return none;
    }

    /** The conversion of a Double into t that equals the manager's on the whole probe set, or null (the manager then does it). */
    static java.util.function.Function<Object, Object> probeNumber(KahluaConverterManager m, Class<?> t) {
        int i = probeIdx(m, t);
        return i < 0 ? null : candidates(t)[i];
    }

    /** Which candidate (0 = the Java cast, 1 = Math.round) agrees with the manager, or -1. */
    static int probeIdx(KahluaConverterManager m, Class<?> t) {
        int idx = -1;
        for (var cand : candidates(t)) {
            idx++;
            boolean ok = true;
            for (double d : PROBE) {
                Object want;
                try { want = m.fromLuaToJava(d, t); } catch (Throwable e) { ok = false; break; }
                Object got;
                try { got = cand.apply(d); } catch (Throwable e) { ok = false; break; }
                if (!java.util.Objects.equals(want, got)) { ok = false; break; }
            }
            if (ok) return idx;
        }
        return -1;
    }

    /** A Boolean into a boolean parameter: the manager's answer must be the value itself. */
    static boolean probeBoolean(KahluaConverterManager m, Class<?> t) {
        if (t != boolean.class) return false;
        try { return Boolean.TRUE.equals(m.fromLuaToJava(Boolean.TRUE, t)) && Boolean.FALSE.equals(m.fromLuaToJava(Boolean.FALSE, t)); }
        catch (Throwable e) { return false; }
    }

    /** Identity keyed: LuaJavaInvoker.equals and hashCode walk the caller, which would cost what the stub saves. */
    private static final Map<Object, State> states = java.util.Collections.synchronizedMap(new IdentityHashMap<>());

    static volatile boolean inlineNumbers, stubs;
    /** Invokers that got a generated stub (the test reads it). */
    static volatile int stubbed;

    static void init() {
        guard.arm();
        inlineNumbers = Settings.flag("luaJavaFastNumbers");
        stubs = Settings.flag("luaJavaFastStubs");
    }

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
        KahluaConverterManager mgr = (KahluaConverterManager) field(inv, "manager");
        Class<?>[] types = ((Class<?>[]) field(inv, "parameterTypes")).clone();
        @SuppressWarnings("unchecked") java.util.function.Function<Object, Object>[] conv = new java.util.function.Function[types.length];
        boolean[] bool = new boolean[types.length];
        if (inlineNumbers) for (int i = 0; i < types.length; i++) {
            conv[i] = probeNumber(mgr, types[i]);
            bool[i] = probeBoolean(mgr, types[i]);
        }
        LuaStubs.Stub stub = null;
        if (stubs && inlineNumbers) {
            int[] rounding = new int[types.length];
            boolean ok = true;
            for (int i = 0; i < types.length && ok; i++) {
                Class<?> t = types[i];
                if (t == boolean.class) { ok = bool[i]; rounding[i] = -1; }
                else if (t == int.class || t == long.class || t == float.class || t == double.class || t == short.class || t == byte.class) { rounding[i] = probeIdx(mgr, t); ok = rounding[i] >= 0; }
                else { ok = conv[i] == null && !bool[i] && !(Number.class.isAssignableFrom(t) || t == Boolean.class || t == Character.class || t == char.class); rounding[i] = -1; }
            }
            if (ok) stub = LuaStubs.build(LuaPatches.methodOf(mc), rounding);
            if (stub != null) stubbed++;
        }
        return new Plan(mgr, (Class<?>) field(inv, "clazz"), types, (Boolean) field(inv, "hasSelf"), target, conv, bool, stub);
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
            if (p.stub != null) {
                Object r;
                try { r = p.stub.call(p.hasSelf ? self : p.inv.owner, f, off); }   // FALL comes back before the method ran
                catch (Throwable t) { LuaPatches.logCallerError(t); return 0; }
                if (r == LuaStubs.FALL) return -1;
                return p.inv.hasRet ? f.push(p.manager.fromJavaToLua(r)) : 0;
            }
            Object[] a = new Object[np];
            for (int i = 0; i < np; i++) {
                Object v = f.get(off + i);
                Class<?> t = p.types[i];
                Object c = v;
                var nc = p.conv[i];
                if (nc != null && v instanceof Double) c = nc.apply(v);        // a probed number, no manager call
                else if (p.bool[i] && v instanceof Boolean) c = v;             // a boolean into a boolean parameter: the value itself, as probed
                else if (!t.isInstance(v)) {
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
