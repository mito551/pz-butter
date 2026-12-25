package pzbutter;

import se.krka.kahlua.converter.JavaToLuaConverter;
import se.krka.kahlua.converter.KahluaConverterManager;

/**
 * C4 luaJavaConvertCache: ReturnValues.push converts a Java result with KahluaConverterManager.fromJavaToLua, which looks the result's
 * class up in a HashMap on every call. toLua keeps the converter per class (ClassValue) and drops it when the manager adds a
 * converter (the stock cache is cleared there; the rewrite of addJavaConverter calls bump). Results are the stock ones: a converter
 * that answers null leaves the object as it is, and a stack overflow becomes the same RuntimeException.
 */
public final class LuaConvert {
    private LuaConvert() {}

    private static volatile int epoch;
    private static volatile boolean ok = true;
    /** Set when the addJavaConverter rewrite applied: without it a converter added later would not drop the cache. */
    static volatile boolean armed;

    private record Entry(Class<?> cls, KahluaConverterManager mgr, int epoch, JavaToLuaConverter conv) {}

    private static final class Slot { volatile Entry e; }

    private static final ClassValue<Slot> SLOTS = new ClassValue<>() { @Override protected Slot computeValue(Class<?> c) { return new Slot(); } };
    private static final int FAST_MASK = 63;
    private static final Entry[] FAST = new Entry[FAST_MASK + 1];

    private static final java.lang.invoke.MethodHandle LOOKUP = find();
    private static final JavaToLuaConverter NULL_CONV = findNullConv();

    private static java.lang.invoke.MethodHandle find() {
        try {
            var m = KahluaConverterManager.class.getDeclaredMethod("getJavaCache", Class.class);
            m.setAccessible(true);
            return java.lang.invoke.MethodHandles.lookup().unreflect(m);
        } catch (Throwable t) {
            ok = false;
            return null;
        }
    }

    private static JavaToLuaConverter findNullConv() {
        try {
            var f = KahluaConverterManager.class.getDeclaredField("NULL_CONVERTER");
            f.setAccessible(true);
            return (JavaToLuaConverter) f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Current converter epoch (read by LuaFastCall for direct int->Double / boolean returns). */
    static int epoch() { return epoch; }

    /** The manager changed its converters (called at the start and before every return of addJavaConverter). */
    public static void bump() { epoch++; }

    /** Replaces mgr.fromJavaToLua(obj) in ReturnValues.push (the rewrite is only applied while luaJavaConvertCache is on). */
    public static Object toLua(KahluaConverterManager mgr, Object obj) {
        if (obj == null) return null;
        if (!ok || !armed) return mgr.fromJavaToLua(obj);
        Class<?> cls = obj.getClass();
        int idx = (cls.hashCode() >>> 4) & FAST_MASK;
        Entry e = FAST[idx];
        int ep = epoch;
        if (e != null && e.cls == cls && e.mgr == mgr && e.epoch == ep) {
            JavaToLuaConverter c = e.conv;
            if (c == null) return obj;
            try {
                Object r = c.fromJavaToLua(obj);
                return r == null ? obj : r;
            } catch (StackOverflowError so) {
                throw new RuntimeException("Could not convert " + obj + ": it contained recursive elements.");
            }
        }
        try {
            return convertSlow(mgr, obj, cls, idx, ep);
        } catch (StackOverflowError so) {
            throw new RuntimeException("Could not convert " + obj + ": it contained recursive elements.");
        }
    }

    static Object convert(KahluaConverterManager mgr, Object obj) {
        Class<?> cls = obj.getClass();
        int idx = (cls.hashCode() >>> 4) & FAST_MASK;
        Entry e = FAST[idx];
        int ep = epoch;
        if (e != null && e.cls == cls && e.mgr == mgr && e.epoch == ep) {
            JavaToLuaConverter c = e.conv;
            if (c == null) return obj;
            Object r = c.fromJavaToLua(obj);
            return r == null ? obj : r;
        }
        return convertSlow(mgr, obj, cls, idx, ep);
    }

    private static Object convertSlow(KahluaConverterManager mgr, Object obj, Class<?> cls, int idx, int ep) {
        Slot s = SLOTS.get(cls);
        Entry e = s.e;
        if (e == null || e.mgr != mgr || e.epoch != ep) {
            JavaToLuaConverter c;
            try {
                c = (JavaToLuaConverter) LOOKUP.invoke(mgr, cls);
            } catch (Throwable t) {   // this call only: the handle itself is fine
                return mgr.fromJavaToLua(obj);
            }
            JavaToLuaConverter stored = (c == NULL_CONV) ? null : c;
            e = new Entry(cls, mgr, ep, stored);
            s.e = e;
        }
        FAST[idx] = e;
        JavaToLuaConverter c = e.conv;
        if (c == null) return obj;
        Object r = c.fromJavaToLua(obj);
        return r == null ? obj : r;
    }
}
