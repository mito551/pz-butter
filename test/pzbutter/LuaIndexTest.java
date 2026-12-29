package pzbutter;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.HashMap;

/** Plan 34 L-INDEX: the cached __index walk answers as stock's loop does, across every kind of change to the chain. */
final class LuaIndexTest {
    private LuaIndexTest() {}

    static Class<?> c;
    static Method rawset, setMeta, wipe, rawget;

    static Object table() throws Exception { return c.getConstructor(java.util.Map.class).newInstance(new HashMap<>()); }
    static void set(Object t, Object k, Object v) throws Exception { rawset.invoke(t, k, v); }
    static void meta(Object t, Object m) throws Exception { setMeta.invoke(t, m); }

    /** Stock's loop for tables only (no function __index): KahluaThread.tableget. */
    static Object stock(Object t, Object key) throws Exception {
        Object cur = t;
        for (int i = 0; i < 100; i++) {
            Object v = rawget.invoke(cur, key);
            if (v != null) return v;
            Object m = c.getMethod("getMetatable").invoke(cur);
            if (m == null) return null;
            cur = rawget.invoke(m, "__index");
            if (cur == null) return null;
        }
        throw new AssertionError("loop");
    }

    static void same(Object t, String key, String why) throws Exception {
        Object got = LuaIndex.get(t, key), want = stock(t, key);
        assert got != LuaIndex.UNHANDLED : why + ": handled";
        assert java.util.Objects.equals(got, want) : why + ": stock " + want + " cached " + got;
    }

    /** A class loader that defines the rewritten KahluaTableImpl; everything else comes from the class path. */
    static final class Loader extends ClassLoader {
        final byte[] bytes;
        Loader(byte[] b) { super(LuaIndexTest.class.getClassLoader()); bytes = b; }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals("se.krka.kahlua.j2se.KahluaTableImpl")) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) c = defineClass(name, bytes, 0, bytes.length);
                    return c;
                }
            }
            return super.loadClass(name, resolve);
        }
    }

    static void run() throws Exception {
        byte[] stock;
        try (InputStream in = ClassLoader.getSystemResourceAsStream("se/krka/kahlua/j2se/KahluaTableImpl.class")) {
            if (in == null) { System.out.println("[test] LuaIndex: KahluaTableImpl not on the class path, skipped"); return; }
            stock = in.readAllBytes();
        }
        byte[] out = LuaRewrites.indexMarks(stock, LuaIndexTest.class.getClassLoader());
        assert out != null : "the rewrite applies to the game's KahluaTableImpl";
        assert LuaRewrites.indexMarks(out, LuaIndexTest.class.getClassLoader()) == null : "a class that has the field is left alone";
        c = new Loader(out).loadClass("se.krka.kahlua.j2se.KahluaTableImpl");
        Class<?> kt = Class.forName("se.krka.kahlua.vm.KahluaTable");
        rawset = c.getMethod("rawset", Object.class, Object.class);
        rawget = c.getMethod("rawget", Object.class);
        setMeta = c.getMethod("setMetatable", kt);
        wipe = c.getMethod("wipe");
        LuaIndex.resetForTest();
        LuaIndex.bind(c);
        try {
            Object base = table(), cls = table(), inst = table(), inst2 = table();
            set(base, "__index", base);
            set(base, "hello", "base hello");
            set(cls, "__index", cls);
            set(cls, "own", "cls own");
            meta(cls, base);                              // Class derives from Base
            meta(inst, cls);                              // constructors: setmetatable(o, Class)
            meta(inst2, cls);
            same(inst, "own", "class method");
            same(inst, "hello", "inherited method");
            same(inst, "missing", "nil through the whole chain");
            same(inst, "own", "again, from the cache");
            // a write to the class: the entry of that key moves, others stay valid
            set(cls, "own", "cls own v2");
            same(inst, "own", "class method rewritten");
            same(inst2, "own", "another instance of the class");
            set(cls, "hello", "cls hello");
            same(inst, "hello", "inherited method overridden");
            set(cls, "hello", null);
            same(inst, "hello", "override removed");
            set(base, "late", "added later");
            same(inst, "late", "key added to the base after a nil was cached");
            // a write to another key flushes neither the entry nor the answer
            int[] b0 = bucketSnapshot();
            set(cls, "counter", 1.0);
            int moved = 0;
            int[] b1 = bucketSnapshot();
            for (int i = 0; i < b0.length; i++) if (b0[i] != b1[i]) moved++;
            assert moved == 1 : "a write to a class key moves one bucket: " + moved;
            // metatable changes and wipe move the global version
            Object other = table();
            set(other, "__index", other);
            set(other, "own", "other own");
            meta(cls, other);
            same(inst, "hello", "the class got another base (hello is gone)");
            same(inst, "own", "own still the class's");
            meta(cls, null);
            same(inst, "late", "the class lost its base");
            set(cls, "__index", base);
            same(inst, "late", "__index repointed");
            wipe.invoke(cls);
            assert LuaIndex.get(inst, "own") == null || LuaIndex.get(inst, "own") == LuaIndex.UNHANDLED : "the class was wiped";
            // an instance's own value wins and a constructor changes nothing
            set(cls, "__index", cls);
            set(cls, "own", "x");
            Object fresh = table();
            long g0 = LuaIndex.globalForTest();
            meta(fresh, cls);
            assert LuaIndex.globalForTest() == g0 : "setmetatable on an unmarked table bumps nothing";
            set(fresh, "own", "mine");
            same(fresh, "own", "own map first");
            // a function __index and a non-table value are the stock walk's
            Object fnMt = table();
            set(fnMt, "__index", "not a table nor a function: a string");
            Object f = table();
            meta(f, fnMt);
            assert LuaIndex.get(f, "x") == LuaIndex.UNHANDLED : "a string __index is the stock walk's";
            assert LuaIndex.get(f, 1.0) == LuaIndex.UNHANDLED : "number keys are not cached";
            assert LuaIndex.get("a string", "x") == LuaIndex.UNHANDLED : "not a table";
            Object bare = table();
            assert LuaIndex.get(bare, "x") == LuaIndex.UNHANDLED : "no metatable: stock decides";
        } finally { LuaIndex.resetForTest(); }
    }

    static int[] bucketSnapshot() { return LuaIndex.bucketsForTest(); }
}
