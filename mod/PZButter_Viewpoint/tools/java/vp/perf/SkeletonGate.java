package vp.perf;

import java.util.function.IntSupplier;

/**
 * SkeletonPort.read / modelsRead run once per bone getter call. With no stale skeleton slot (SkeletonSlots.stale == 0, the usual case) the stock
 * body takes two nanoTime readings around a lookup that returns null, and only bumps its own counters. Skipped here in that case. The report's
 * read counters and read time then undercount; nothing else reads them.
 */
public final class SkeletonGate {
    private SkeletonGate() {}

    public static final Gate gate = new Gate("vpSkeletonRead");
    /** Test seam: the number of stale slots. */
    public static volatile IntSupplier stale = SkeletonGate::liveStale;

    private static java.lang.invoke.MethodHandle staleGet;
    private static Object slotsObj;
    private static boolean resolved;

    public static void reset() { gate.on = true; stale = SkeletonGate::liveStale; }

    public static boolean skip() { return gate.on && stale.getAsInt() == 0; }

    static int liveStale() {
        try {
            if (!resolved) {
                Class<?> port = Gate.cls("viewpoint.sim.SkeletonPort");
                Class<?> slots = Gate.cls("viewpoint.sim.SkeletonSlots");
                slotsObj = Gate.staticField(port, "slots", slots).get();
                staleGet = Gate.field(slots, "stale", int.class).toMethodHandle(java.lang.invoke.VarHandle.AccessMode.GET)
                    .asType(java.lang.invoke.MethodType.methodType(int.class, Object.class));
                resolved = true;
            }
            return (int) staleGet.invokeExact(slotsObj);
        } catch (Throwable t) {
            gate.off("the SkeletonPort slots are missing: " + t);
            return 1;   // not zero: stock runs
        }
    }
}
