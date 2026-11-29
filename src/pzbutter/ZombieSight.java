package pzbutter;

import java.util.IdentityHashMap;

/**
 * zombieFirstSightSprite (Plan 34 Z-SIGHT, Parity without the "clothed recently" bypass). A horde coming into view makes dozens of zombies
 * build their clothing composite (ModelInstanceTextureCreator.render) in the frame they are first drawn, ~120 us each on the render thread. The
 * hook of that call grants each frame's first composites up to zombieCompositeBudgetUs (at least one a frame); a zombie past the grant is
 * skipped: its creator stays "not rendered", so ModelSlotRenderData.checkReady answers false and the zombie is not drawn this frame, which is
 * stock's own not-ready state (no body sprite). A creator that has waited zombieFirstSightMaxWaitMs is granted whatever the budget says.
 * Render thread only.
 * ponytail: a creator rebuilt for a zombie that was drawn clothed a moment ago (a hat falling off) waits like a first sight, at most the max wait.
 */
public final class ZombieSight {
    private ZombieSight() {}

    public static final Guard guard = new Guard("zombieFirstSightSprite");
    static long budgetNs = 600_000, maxWaitNs = 250_000_000L;
    static long frame = Long.MIN_VALUE, spentNs;
    static int grantedThisFrame;
    public static long t0;   // render thread: the start of the composite being built (0: none)
    static long granted, held;
    static final IdentityHashMap<Object, Long> waiting = new IdentityHashMap<>();
    /** Test seams. */
    static java.util.function.LongSupplier clock = System::nanoTime;
    static java.util.function.LongSupplier frameNo = () -> FrameStamps.renderFrameNo;

    static void init() {
        guard.arm();
        budgetNs = Settings.num("zombieCompositeBudgetUs", 600, 50, 50000) * 1000L;
        maxWaitNs = Settings.num("zombieFirstSightMaxWaitMs", 250, 16, 10000) * 1_000_000L;
        waiting.clear();
        frame = Long.MIN_VALUE;
        spentNs = 0;
        grantedThisFrame = 0;
        granted = held = 0;
    }

    /** ModelInstanceTextureCreator.render entry: true = skip it (the zombie waits a frame). */
    public static boolean hold(Object creator) {
        if (!guard.on) return false;
        try {
            long f = frameNo.getAsLong(), now = clock.getAsLong();
            if (f != frame) { frame = f; spentNs = 0; grantedThisFrame = 0; }
            Long first = waiting.get(creator);
            boolean overdue = first != null && now - first >= maxWaitNs;
            if (grantedThisFrame == 0 || spentNs < budgetNs || overdue) {
                grantedThisFrame++;
                waiting.remove(creator);
                return false;
            }
            if (first == null) {
                if (waiting.size() > 4096) waiting.clear();   // creators that never came back (the zombie died or left)
                waiting.put(creator, now);
            }
            held++;
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** After a granted render: its cost counts against the frame's budget. */
    public static void spent(long ns) { spentNs += ns; granted++; }

    static String status() { return "zombieFirstSightSprite: " + granted + " composites granted, " + held + " held"; }
}
