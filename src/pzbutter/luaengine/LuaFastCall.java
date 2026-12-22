package pzbutter;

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
        volatile Plan plan;
        volatile boolean none;
    }

    /** Lock-free read, copy-on-write grow identity table: eliminates global synchronizedMap monitor on every Lua->Java call. */
    private static final class IdentityTable {
        final Object[] keys;
        final State[] vals;
        final int mask;
        int size;

        IdentityTable(int cap) {
            keys = new Object[cap];
            vals = new State[cap];
            mask = cap - 1;
        }

        State get(Object key) {
            Object[] ks = keys;
            int m = mask;
            int i = (System.identityHashCode(key) * 0x9E3779B9) & m;
            for (;;) {
                Object k = ks[i];
                if (k == key) return vals[i];
                if (k == null) return null;
                i = (i + 1) & m;
            }
        }
    }

    private static final Object[] EMPTY_ARGS = new Object[0];

    private record Plan(KahluaConverterManager manager, Class<?> clazz, Class<?>[] types, boolean hasSelf, KahluaRuntime.Invoker inv,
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

    /** Identity keyed: lock-free reads, rare synchronized insert/grow. */
    private static volatile IdentityTable states = new IdentityTable(256);

    static volatile boolean inlineNumbers, stubs;
    /** Invokers that got a generated stub (the test reads it). */
    static volatile int stubbed;

    static void init() {
        guard.arm();
        inlineNumbers = Settings.flag("luaJavaFastNumbers");
        stubs = Settings.flag("luaJavaFastStubs");
    }

    static synchronized void reset() { states = new IdentityTable(256); }

    private static synchronized State getOrCreate(Object inv) {
        IdentityTable t = states;
        State existing = t.get(inv);
        if (existing != null) return existing;
        // Copy-on-write resize before publishing if load exceeds 50% (readers never see an inconsistent slot)
        if ((t.size + 1) * 2 > t.keys.length) {
            IdentityTable nt = new IdentityTable(t.keys.length * 2);
            for (int j = 0; j < t.keys.length; j++) {
                Object k = t.keys[j];
                if (k != null) {
                    int idx = (System.identityHashCode(k) * 0x9E3779B9) & nt.mask;
                    while (nt.keys[idx] != null) idx = (idx + 1) & nt.mask;
                    nt.keys[idx] = k;
                    nt.vals[idx] = t.vals[j];
                    nt.size++;
                }
            }
            t = nt;
            states = nt;
        }
        State s = new State();
        int i = (System.identityHashCode(inv) * 0x9E3779B9) & t.mask;
        while (t.keys[i] != null) i = (i + 1) & t.mask;
        t.vals[i] = s;      // publish value before key so lock-free reader seeing keys[i]==inv always sees non-null vals[i]
        java.lang.invoke.VarHandle.storeStoreFence();
        t.keys[i] = inv;
        t.size++;
        return s;
    }

    /** Null when the invoker is not of the covered shape. */
    private static Plan planOf(LuaJavaInvoker inv) throws Exception {
        Object caller = KahluaRuntime.invokerCaller(inv);
        if (!(caller instanceof MethodCaller mc)) return null;
        if (KahluaRuntime.invokerHasVarargs(inv) || KahluaRuntime.invokerNeedsReturnValues(inv)) return null;
        KahluaRuntime.Invoker target = KahluaRuntime.invokerOf(mc);
        KahluaConverterManager mgr = KahluaRuntime.invokerManager(inv);
        Class<?>[] types = KahluaRuntime.invokerParameterTypes(inv).clone();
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
            if (ok) stub = LuaStubs.build(KahluaRuntime.methodOf(mc), rounding);
            if (stub != null) stubbed++;
        }
        return new Plan(mgr, KahluaRuntime.invokerClazz(inv), types, KahluaRuntime.invokerHasSelf(inv), target, conv, bool, stub);
    }

    /** The number of results of the call, or -1 when stock must run it. Never throws. */
    @Guarded(value = "guard", orElse = "-1")
    public static int fast(LuaJavaInvoker inv, LuaCallFrame f, int n) {
        if (!guard.on) return -1;
        State s = states.get(inv);
        if (s == null) s = getOrCreate(inv);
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
            catch (Throwable t) { KahluaRuntime.logCallerError(t); return 0; }
            if (r == LuaStubs.FALL) return -1;
            return p.inv.hasRet ? f.push(p.manager.fromJavaToLua(r)) : 0;
        }
        Object[] a = np == 0 ? EMPTY_ARGS : new Object[np];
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
            KahluaRuntime.logCallerError(t);
            return 0;
        }
        return p.inv.hasRet ? f.push(p.manager.fromJavaToLua(r)) : 0;
    }
}
