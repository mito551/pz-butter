package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.ConcurrentHashMap;

import se.krka.kahlua.vm.KahluaTable;

/**
 * luaIndexCache + luaMetaKeyVersion (Plan 34 L-INDEX): a miss in an instance's own map walks the {@code __index} chain through the class tables
 * (stock KahluaThread.tableget). The answer of that walk depends only on the instance's metatable, so it is kept on the metatable (a
 * ConcurrentHashMap key -> entry in the injected field pzb$icache). An entry is valid while neither the global meta version nor the key's bucket
 * version moved. Every table the walk reads is marked (pzb$meta) first; the rewritten write paths of a marked table bump: a write to key K the
 * bucket of K (1,024 buckets), a write to "__index", a wipe, a load or a setMetatable the global version. setmetatable on an unmarked table (every
 * constructor) bumps nothing, and a class that keeps a counter flushes only its counter's bucket. A function {@code __index} or anything that is not
 * a plain table ends the cacheable chain: the stock walk runs ({@link #UNHANDLED}). String keys only. Core.debug keeps the stock walk.
 */
public final class LuaIndex {
    private LuaIndex() {}

    public static final Guard guard = new Guard("luaIndexCache");
    /** get() answer: the stock code must run. */
    public static final Object UNHANDLED = new Object();
    /** Standing for a cached nil. */
    public static final Object NIL = new Object();
    static final int BUCKETS = 1024, LIMIT = 100;
    public static volatile boolean on;

    private static final int[] bucket = new int[BUCKETS];
    private static final VarHandle B = MethodHandles.arrayElementVarHandle(int[].class);
    private static volatile int global;
    private static final VarHandle G;
    static {
        try { G = MethodHandles.lookup().findStaticVarHandle(LuaIndex.class, "global", int.class); }
        catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    /** Static-final handles for the live game KahluaTableImpl so C2 constant-folds without VarHandleGuards. */
    private static final class Live {
        static final VarHandle META, ICACHE;
        static {
            VarHandle m = null, c = null;
            try {
                var lookup = MethodHandles.publicLookup();
                m = lookup.unreflectVarHandle(se.krka.kahlua.j2se.KahluaTableImpl.class.getField("pzb$meta"));
                c = lookup.unreflectVarHandle(se.krka.kahlua.j2se.KahluaTableImpl.class.getField("pzb$icache"));
            } catch (Throwable ignored) {}
            META = m;
            ICACHE = c;
        }
    }

    /** Fallback handles when a test binds a synthetic rewritten KahluaTableImpl class. */
    private static VarHandle testMeta, testIcache;
    private static volatile boolean live;

    private record Entry(int g, int b, Object v) {}

    /** Lock-free direct-mapped front cache for (metatable, String key) -> resolved value (final fields: safe publication without CHM lookup). */
    private record FastEntry(Object mt, String key, int g, int b, int bIdx, Object v) {}
    private static final FastEntry[] FAST = new FastEntry[4096];
    static { WorldExit.join("luaIndexCache", () -> java.util.Arrays.fill(FAST, null)); }

    private static int fastSlot(Object mt, int keyHash) {
        return ((System.identityHashCode(mt) * 31 + keyHash) * 0x9E3779B9) >>> 20;
    }

    // ---- called by the rewritten KahluaTableImpl (marked tables only) ----

    /** A write to key k of a marked table. */
    public static void touch(Object k) {
        if (k instanceof String s) {
            if (s.equals("__index")) bump();
            else B.getAndAdd(bucket, s.hashCode() & (BUCKETS - 1), 1);
        }
    }

    /** wipe, load or setMetatable of a marked table. */
    public static void bump() { G.getAndAdd(1); }

    // ---- the lookup ----

    static void bind(Class<?> table) throws ReflectiveOperationException {
        var lookup = MethodHandles.publicLookup();
        klass = null;
        live = false;
        if (table == se.krka.kahlua.j2se.KahluaTableImpl.class) {
            if (Live.META == null || Live.ICACHE == null) throw new NoSuchFieldException("pzb$meta / pzb$icache");
            testMeta = Live.META;
            testIcache = Live.ICACHE;
            live = true;
        } else {
            testMeta = lookup.unreflectVarHandle(table.getField("pzb$meta"));
            testIcache = lookup.unreflectVarHandle(table.getField("pzb$icache"));
        }
        klass = table;
    }

    static void init() {
        guard.arm();
        on = false;
        if (!guard.on) return;
        try { bind(se.krka.kahlua.j2se.KahluaTableImpl.class); on = true; }
        catch (Throwable t) { guard.on = false; Log.say("luaIndexCache off: the table class has no index fields (the rewrite did not apply)"); }
    }

    private static Class<?> klass;

    private static boolean plain(Object t) { return t != null && t.getClass() == klass; }

    private static void mark(Object t) {
        if (live) Live.META.set((se.krka.kahlua.j2se.KahluaTableImpl) t, 1);
        else testMeta.set(t, 1);
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentHashMap<String, Entry> cacheOf(Object mt) {
        if (live) {
            var impl = (se.krka.kahlua.j2se.KahluaTableImpl) mt;
            var cache = (ConcurrentHashMap<String, Entry>) Live.ICACHE.get(impl);
            if (cache == null) {
                cache = new ConcurrentHashMap<>();
                Live.META.set(impl, 1);
                if (!Live.ICACHE.compareAndSet(impl, null, cache)) cache = (ConcurrentHashMap<String, Entry>) Live.ICACHE.get(impl);
            }
            return cache;
        }
        var cache = (ConcurrentHashMap<String, Entry>) testIcache.get(mt);
        if (cache == null) {
            cache = new ConcurrentHashMap<>();
            testMeta.set(mt, 1);
            if (!testIcache.compareAndSet(mt, null, cache)) cache = (ConcurrentHashMap<String, Entry>) testIcache.get(mt);
        }
        return cache;
    }

    /** The value of {@code key} through the {@code __index} chain of {@code table}'s metatable, or UNHANDLED. */
    public static Object get(Object table, Object key) {
        if (!(key instanceof String sk)) return UNHANDLED;
        Object mt;
        if (live) {
            if (!(table instanceof se.krka.kahlua.j2se.KahluaTableImpl impl)) return UNHANDLED;
            Object v = impl.rawget(sk);
            if (v != null) return v;
            mt = impl.getMetatable();
            if (mt == null) return UNHANDLED;
        } else {
            if (table == null || table.getClass() != klass) return UNHANDLED;
            KahluaTable o = (KahluaTable) table;
            Object v = o.rawget(sk);
            if (v != null) return v;
            mt = o.getMetatable();
            if (mt == null) return UNHANDLED;
        }
        int kh = sk.hashCode();
        int fslot = fastSlot(mt, kh);
        FastEntry fe = FAST[fslot];
        int g = global;
        if (fe != null && fe.mt == mt && fe.key == sk && fe.g == g && fe.b == (int) B.getVolatile(bucket, fe.bIdx)) {
            return fe.v;
        }
        if (live) {
            if (!(mt instanceof se.krka.kahlua.j2se.KahluaTableImpl)) return UNHANDLED;
        } else if (mt.getClass() != klass) {
            return UNHANDLED;
        }
        int bIdx = kh & (BUCKETS - 1);
        int b = (int) B.getVolatile(bucket, bIdx);
        ConcurrentHashMap<String, Entry> cache = cacheOf(mt);
        Entry e = cache.get(sk);
        if (e != null && e.g == g && e.b == b) {
            Object res = e.v == NIL ? null : e.v;
            FAST[fslot] = new FastEntry(mt, sk, g, b, bIdx, res);
            return res;
        }
        Object r = walk((KahluaTable) mt, sk);
        cache.put(sk, new Entry(g, b, r == null ? NIL : r));
        FAST[fslot] = new FastEntry(mt, sk, g, b, bIdx, r);
        return r;
    }

    /** What stock does after the instance's own miss: tables only, marking every one it reads before reading it. */
    static Object walk(KahluaTable mt, Object key) {
        mark(mt);
        Object cur = mt.rawget("__index");
        for (int i = 1; i < LIMIT; i++) {
            if (cur == null) return null;                             // no __index: a table answers nil
            if (!(cur instanceof KahluaTable ct) || !plain(cur)) return UNHANDLED;   // a function or a foreign object: stock calls it
            mark(cur);
            Object v = ct.rawget(key);
            if (v != null) return v;
            Object m2 = ct.getMetatable();
            if (m2 == null) return null;
            if (!(m2 instanceof KahluaTable mt2) || !plain(m2)) return UNHANDLED;
            mark(m2);
            cur = mt2.rawget("__index");
        }
        return UNHANDLED;                                             // stock's "loop in gettable"
    }

    static long globalForTest() { return (int) G.getVolatile(); }

    static int[] bucketsForTest() { return bucket.clone(); }

    static void resetForTest() {
        java.util.Arrays.fill(bucket, 0);
        java.util.Arrays.fill(FAST, null);
        G.setVolatile(0);
        testMeta = testIcache = null;
        live = false;
        klass = null;
    }
}
