package pzbutter;

import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * Plan P2 (F4): shelfcontents.Tracker.check hashes every item of every tracked container four times a second. It now runs only
 * after a scan (new shelves), after a container changed, or when 2 s have passed since it last ran.
 */
public final class ShelfCheckGate {
    private ShelfCheckGate() {}

    static final long BACKSTOP_NS = 2_000_000_000L;
    static java.util.function.LongSupplier clock = System::nanoTime;
    private static volatile boolean dirty = true;
    private static long ranAt;
    public static long ran, skipped;

    /** A container changed, or a scan is about to rebuild the list. */
    @LuaMethod(name = "pzbShelfDirty", global = true)
    public static void mark() { dirty = true; }

    /** Tracker.check's entry: true skips this call. */
    public static boolean skip() {
        try { return skipNow(); }
        catch (Throwable t) { Log.say("shelf: check gate failed: " + t); return false; }
    }

    private static boolean skipNow() {
        if (!ShelfGateConfig.GATE.on) return false;
        long now = clock.getAsLong();
        if (!dirty && now - ranAt < BACKSTOP_NS) {
            skipped++;
            return true;
        }
        dirty = false;
        ranAt = now;
        ran++;
        return false;
    }
}
