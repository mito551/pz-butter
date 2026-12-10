package pzbutter;

import java.util.concurrent.atomic.LongAdder;

/**
 * devLootTiming (C-272, SPEC 6.5 diagnostic row): what a chunk join spends on container loot. Once a minute, one line with the count and time of
 * {@code IsoChunk.doLoadGridsquare} (the whole join step), {@code IsoChunk.loadGridSquareIfNeeded} (one square: its container rolls and its
 * LoadGridsquare Lua event), {@code ItemPickerJava.fillContainer} (the container rolls alone) and {@code RandomizedBuildingBase.ChunkLoaded}
 * (building stories). Nested calls are counted at each level, so the rows overlap: roll time is inside square time, square time inside join time.
 * lootDefer (C-272) is built only if rolls plus the square's Lua event are a real share of a join. Diagnostic: never throws, nothing changes.
 */
public final class LootTiming {
    private LootTiming() {}

    public static final int JOIN = 0, SQUARE = 1, ROLL = 2, STORY = 3;
    private static final String[] NAME = {"join", "square", "roll", "story"};
    private static final LongAdder[] N = new LongAdder[4], NS = new LongAdder[4];
    static { for (int i = 0; i < 4; i++) { N[i] = new LongAdder(); NS[i] = new LongAdder(); } }
    private static volatile Boolean on;
    private static volatile long nextLogNs;

    private static boolean enabled() {
        Boolean b = on;
        if (b == null) on = b = Settings.flag("devLootTiming");
        return b;
    }

    public static long begin() { return System.nanoTime(); }

    /** Called from the holders' exit advice with the start taken at entry. */
    public static void done(int slot, long start) {
        try {
            if (!enabled()) return;
            long now = System.nanoTime();
            N[slot].increment();
            NS[slot].add(now - start);
            if (now < nextLogNs) return;
            nextLogNs = now + 60_000_000_000L;
            Log.say(line());
        } catch (Throwable t) { /* diagnostic */ }
    }

    static String line() {
        StringBuilder sb = new StringBuilder("devLootTiming:");
        for (int i = 0; i < 4; i++) sb.append(' ').append(NAME[i]).append(' ').append(N[i].sum()).append("x ").append(NS[i].sum() / 1_000_000).append(" ms;");
        return sb.toString();
    }

    /** Never throws. One line at the end of a scene: the totals, since the once-a-minute line only fires when a timed call happens. */
    static void report() {
        try { if (enabled()) Log.say(line()); } catch (Throwable t) { /* diagnostic */ }
    }

    static void resetForTest() {
        on = null;
        nextLogNs = 0;
        for (int i = 0; i < 4; i++) { N[i].reset(); NS[i].reset(); }
    }
}
