package pzbutter;

import java.io.InputStream;
import java.util.HashMap;

/** Plan 33 G1: the write counter on the real KahluaTableImpl, and the read set that uses it. */
final class UiWritesTest {
    private UiWritesTest() {}

    static void run() throws Exception {
        counter();
        readSetSkips();
    }

    /** Defines the rewritten KahluaTableImpl in a loader of its own; every other class comes from the parent. */
    static final class Loader extends ClassLoader {
        final byte[] bytes;
        Loader(byte[] b) { super(UiWritesTest.class.getClassLoader()); bytes = b; }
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

    static void counter() throws Exception {
        byte[] stock;
        try (InputStream in = ClassLoader.getSystemResourceAsStream("se/krka/kahlua/j2se/KahluaTableImpl.class")) {
            if (in == null) { System.out.println("[test] UiWrites: KahluaTableImpl not on the class path, skipped"); return; }
            stock = in.readAllBytes();
        }
        byte[] out = LuaRewrites.writeCounter(stock, UiWritesTest.class.getClassLoader());
        assert out != null : "the rewrite applies to the game's KahluaTableImpl";
        assert LuaRewrites.writeCounter(out, UiWritesTest.class.getClassLoader()) == null : "a class that has the field is left alone";
        Class<?> c = new Loader(out).loadClass("se.krka.kahlua.j2se.KahluaTableImpl");
        Object t = c.getConstructor(java.util.Map.class).newInstance(new HashMap<>());
        var set = c.getMethod("rawset", Object.class, Object.class);
        var w = c.getField("pzb$writes");
        assert (int) w.get(t) == 0;
        set.invoke(t, "a", 1.0);                       assert (int) w.get(t) == 1 : "a new key";
        set.invoke(t, "a", 1.0);                       assert (int) w.get(t) == 1 : "the same value again changes nothing";
        set.invoke(t, "a", 2.0);                       assert (int) w.get(t) == 2 : "a different value";
        set.invoke(t, "zz", null);                     assert (int) w.get(t) == 2 : "removing an absent key changes nothing";
        set.invoke(t, "a", null);                      assert (int) w.get(t) == 3 : "removing a present key";
        c.getMethod("rawset", int.class, Object.class).invoke(t, 5, "x");
                                                       assert (int) w.get(t) == 4 : "the int overload goes through the same path";
        c.getMethod("wipe").invoke(t);                 assert (int) w.get(t) == 5 : "wipe";
        c.getMethod("setMetatable", Class.forName("se.krka.kahlua.vm.KahluaTable")).invoke(t, new Object[] { null });
                                                       assert (int) w.get(t) == 6 : "setMetatable";
        assert c.getMethod("rawget", Object.class).invoke(t, 5.0) == null && (int) w.get(t) == 6 : "a read bumps nothing";
    }

    static void readSetSkips() {
        boolean active = UiWrites.active;
        var was = UiWrites.reader;
        try {
            UiWrites.active = true;
            int[] count = { 7 };
            UiWrites.reader = t -> count[0];
            var rs = new UiRetain.ReadSet();
            Object table = new Object();
            rs.add(table, "k", "v");
            int[] reads = { 0 };
            java.util.function.BiFunction<Object, Object, Object> read = (t, k) -> { reads[0]++; return "v"; };
            assert rs.stillSame(read) && reads[0] == 0 : "the table's count is unchanged: no re-read";
            count[0] = 8;
            assert rs.stillSame(read) && reads[0] == 1 : "the count moved: re-read, same value";
            assert !rs.stillSame((t, k) -> "other") : "the count moved and the value changed";
            UiWrites.reader = t -> -1;
            var rs2 = new UiRetain.ReadSet();
            rs2.add(table, "k", "v");
            reads[0] = 0;
            rs2.stillSame(read);
            assert reads[0] == 1 : "an uncounted table is always re-read";
        } finally { UiWrites.active = active; UiWrites.reader = was; }
    }
}
