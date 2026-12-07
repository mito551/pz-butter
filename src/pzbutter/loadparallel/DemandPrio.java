package pzbutter;

import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * demandPrio (covers Lugli's DemandPriority): the engine queues every texture at priority 7
 * (TextureIDAssetManager.startLoading), and FileSystemImpl inserts on a strict `>`, so a menu request
 * lands behind the whole boot backlog. At the menu band 7 becomes 9 (demand); bulk slices (vehicle warm)
 * mark 7 as 3. Bands must stay strictly ordered: bulk 3 < texture 7 < mesh 8 < demand 9.
 */
public final class DemandPrio {
    private DemandPrio() {}

    public static final Guard guard = new Guard("demandPrio");

    static final int BULK = 3;
    static final int TEXTURE = 7;   // engine-fixed
    static final int MESH = 8;
    static final int DEMAND = 9;

    static final long DEMAND_WINDOW_MS = 2000;
    static final long MENU_STALE_MS = 1000;

    /** Monotonic milliseconds; test seam. */
    static java.util.function.LongSupplier clockMs = () -> System.nanoTime() / 1_000_000L;

    private static volatile long menuBeatAt;
    private static volatile long lastDemandAt;
    private static volatile boolean bulk;

    /** FileTask.setPriority's argument, rewritten in place: only the engine's texture band moves. */
    public static int reband(int priority) {
        if (!guard.on || priority != TEXTURE) return priority;
        if (bulk) return BULK;
        if (atMenu()) { lastDemandAt = clockMs.getAsLong(); return DEMAND; }
        return priority;
    }

    /** True while a demand task was promoted recently: the upload gate and bulk slices stand down. */
    public static boolean demandPending() {
        long at = lastDemandAt;
        return at != 0 && clockMs.getAsLong() - at < DEMAND_WINDOW_MS;
    }

    static boolean atMenu() {
        long at = menuBeatAt;
        return at != 0 && clockMs.getAsLong() - at < MENU_STALE_MS;
    }

    /** Bulk slices set this around their work so their textures queue at band 3. */
    public static void bulk(boolean on) { bulk = on; }

    static boolean isBulk() { return bulk; }

    /** The menu's Lua heartbeat (MenuBeat.lua, every OnFETick). */
    @LuaMethod(name = "pzbMenuBeat", global = true)
    public static void menuBeat() { menuBeatAt = clockMs.getAsLong(); }

    static void init() { guard.arm(); }

    static void resetForTest() {
        guard.on = false;
        menuBeatAt = 0;
        lastDemandAt = 0;
        bulk = false;
        clockMs = () -> System.nanoTime() / 1_000_000L;
    }
}
