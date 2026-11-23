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

    private record Entry(KahluaConverterManager mgr, int epoch, JavaToLuaConverter conv) {}

    private static final class Slot { volatile Entry e; }

    private static final ClassValue<Slot> SLOTS = new ClassValue<>() { @Override protected Slot computeValue(Class<?> c) { return new Slot(); } };

    private static final java.lang.invoke.MethodHandle LOOKUP = find();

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

    /** The manager changed its converters (called at the start and before every return of addJavaConverter). */
    public static void bump() { epoch++; }

    /** Replaces mgr.fromJavaToLua(obj) in ReturnValues.push (the rewrite is only applied while luaJavaConvertCache is on). */
    public static Object toLua(KahluaConverterManager mgr, Object obj) {
        if (obj == null) return null;
        if (!ok || !armed) return mgr.fromJavaToLua(obj);
        try {
            return convert(mgr, obj);
        } catch (StackOverflowError so) {
            throw new RuntimeException("Could not convert " + obj + ": it contained recursive elements.");
        }
    }

    static Object convert(KahluaConverterManager mgr, Object obj) {
        Slot s = SLOTS.get(obj.getClass());
        Entry e = s.e;
        int ep = epoch;
        if (e == null || e.mgr != mgr || e.epoch != ep) {
            JavaToLuaConverter c;
            try {
                c = (JavaToLuaConverter) LOOKUP.invoke(mgr, obj.getClass());
            } catch (Throwable t) {   // this call only: the handle itself is fine
                return mgr.fromJavaToLua(obj);
            }
            e = new Entry(mgr, ep, c);
            s.e = e;
        }
        Object r = e.conv.fromJavaToLua(obj);
        return r == null ? obj : r;
    }
}
