package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/**
 * uiWriteCounter (Plan 33 G1): KahluaTableImpl gets an int field pzb$writes (see LuaRewrites.writeCounter) that every value-changing
 * write bumps: rawset of a different value, removal of a present key, wipe, load, setMetatable. uiRetained's read set records each read
 * with the table's count at that moment, and a replay check skips re-reading a table whose count is unchanged: no write changed
 * anything it read, and a write that put the same value back (or an A, B, A sequence) only costs the re-read stock would do anyway.
 * Public: the rewritten class calls changed() and removed(). Never throws.
 */
public final class UiWrites {
    private UiWrites() {}

    /** True once the key is on and the class carries the field; read by ReadSet.add. */
    static volatile boolean active;
    private static final MethodHandle GET = getter();
    private static final MethodHandle WATCH = watcher();
    /** Bumped by every value-changing write to a table a retained window has read (a quiet epoch: none of those tables changed). */
    public static int epoch;
    /** uiQuietEpoch: a window whose reads were all verified at the current epoch is not verified again until it moves. */
    static volatile boolean epochOn;

    private static MethodHandle watcher() {
        try {
            var f = se.krka.kahlua.j2se.KahluaTableImpl.class.getField("pzb$watched");
            return MethodHandles.publicLookup().unreflectSetter(f).asType(java.lang.invoke.MethodType.methodType(void.class, Object.class, int.class));
        } catch (Throwable t) { return null; }
    }

    /** Called by the rewritten write paths when the table is watched. */
    public static void dirty() { epoch++; }

    /** Marks a table as read by a retained window; false when it cannot be tracked (not a counted table). */
    static java.util.function.Predicate<Object> watcher = UiWrites::watch;   // test seam

    static boolean watch(Object table) {
        if (WATCH == null || !(table instanceof se.krka.kahlua.j2se.KahluaTableImpl)) return false;
        try { WATCH.invokeExact(table, 1); return true; } catch (Throwable t) { return false; }
    }

    private static MethodHandle getter() {
        try {
            var f = se.krka.kahlua.j2se.KahluaTableImpl.class.getField("pzb$writes");
            return MethodHandles.publicLookup().unreflectGetter(f).asType(java.lang.invoke.MethodType.methodType(int.class, Object.class));
        } catch (Throwable t) { return null; }
    }

    static void init() {
        active = Settings.flag("uiWriteCounter") && GET != null;
        epochOn = active && Settings.flag("uiQuietEpoch") && WATCH != null;
    }

    /** Called by the rewritten rawset after Map.put: the old value against the new one. */
    public static boolean changed(Object old, Object val) { return old == null ? val != null : !old.equals(val); }

    /** Called by the rewritten rawset after Map.remove: only a present key changed anything. */
    public static boolean removed(Object old) { return old != null; }

    /** Test seam: the count of a table; -1 for none. */
    static final java.util.function.ToIntFunction<Object> DEFAULT_READER = UiWrites::read;
    static java.util.function.ToIntFunction<Object> reader = DEFAULT_READER;

    static int read(Object t) {
        if (GET == null || !(t instanceof se.krka.kahlua.j2se.KahluaTableImpl)) return -1;
        try { return (int) GET.invokeExact(t); } catch (Throwable e) { return -1; }
    }

    static int readFast(Object t) {
        return reader == DEFAULT_READER ? read(t) : reader.applyAsInt(t);
    }

    /** The count to store with a read, -1 when the counter is off (then the read set never skips a re-read). */
    static int snapshot(Object table) { return active ? readFast(table) : -1; }
}
