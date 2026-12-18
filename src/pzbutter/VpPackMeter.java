package pzbutter;

/**
 * C-361 meter (held, hidden switch {@code vp.packMeter}): how often Viewpoint's PackArena.place runs (per placed model: two native allocs, two
 * glBufferSubData, two frees) and what it costs on the render thread. A log line at calls 1, 10, 50 and then every 200. Decides whether grow-only scratch buffers are worth it.
 */
public final class VpPackMeter {
    public static final AddonGate gate = Addons.vpGap("packMeter");
    private static long calls, totalNs, maxNs, lastCalls;

    /** @Patch.OnEnter value: the start time, or 0 when off. */
    public static long enter() { return gate.on ? System.nanoTime() : 0; }

    public static void exit(long start) {
        if (start == 0) return;
        try {
            long ns = System.nanoTime() - start;
            calls++;
            totalNs += ns;
            if (ns > maxNs) maxNs = ns;
            if (calls == 1 || calls == 10 || calls == 50 || calls - lastCalls >= 200) {
                lastCalls = calls;
                Log.say("vpPackPlace: " + calls + " calls, " + totalNs / 1_000_000 + " ms total, avg " + totalNs / calls / 1000 + " us, max " + maxNs / 1000 + " us");
            }
        } catch (Throwable t) { gate.fail(t); }
    }
}
