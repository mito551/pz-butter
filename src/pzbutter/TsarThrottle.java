package pzbutter;

// TODO: Variant rounds (V-013)
/** KP-1: on a multiplayer client, tsarslib's "tsaranimations" ModData.request passes once per 5 minutes. */
public final class TsarThrottle {
    private TsarThrottle() {}

    static final String KEY = "tsaranimations";
    static final long INTERVAL_NS = 300_000_000_000L;

    static long lastNs;
    static boolean passed;

    /** true = skip the request. Records a pass only when it lets one through with the switch on. */
    static boolean decide(String key, long nowNs, boolean on) {
        if (!on || !KEY.equals(key)) return false;
        if (passed && nowNs - lastNs < INTERVAL_NS) return true;
        passed = true;
        lastNs = nowNs;
        return false;
    }

    static void reset() { passed = false; }

    /** ModData.request entry: skip = the tsarslib module is on, this is a client, and the window has not reopened. */
    // ponytail: main-thread only (Lua-exposed method); add a lock if a Java caller appears
    public static boolean onRequest(String key) {
        try { return decide(key, System.nanoTime(), Targets.tsarsLib && zombie.network.GameClient.client); }
        catch (Throwable t) { return false; }
    }
}
