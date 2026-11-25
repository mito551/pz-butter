package vp.perf;

import java.lang.invoke.VarHandle;
import java.util.function.IntSupplier;

/**
 * SkeletonPort.read / modelsRead run once per bone getter call. With no stale skeleton slot (SkeletonSlots.stale == 0, the usual case) the stock
 * body takes two nanoTime readings around a lookup that returns null, and only bumps its own counters. Skipped here in that case. The report's
 * read counters and read time then undercount; nothing else reads them.
 */
public final class SkeletonGate {
    private SkeletonGate() {}

    static final Gate gate = new Gate("vpSkeletonRead");
    /** Test seam: the number of stale slots. */
    public static volatile IntSupplier stale = SkeletonGate::liveStale;

    private static VarHandle slotsH, staleH;
    private static boolean resolved;

    public static boolean skip() { return gate.on && stale.getAsInt() == 0; }

    static int liveStale() {
        try {
            if (!resolved) {
                Class<?> port = Gate.cls("viewpoint.sim.SkeletonPort");
                Class<?> slots = Gate.cls("viewpoint.sim.SkeletonSlots");
                slotsH = Gate.staticField(port, "slots", slots);
                staleH = Gate.field(slots, "stale", int.class);
                resolved = true;
            }
            return (int) staleH.get(slotsH.get());
        } catch (Throwable t) {
            gate.off("the SkeletonPort slots are missing: " + t);
            return 1;   // not zero: stock runs
        }
    }
}
