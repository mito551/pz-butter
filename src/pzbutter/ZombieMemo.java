package pzbutter;

import java.util.function.Function;

/** Plan 31 phase B: game-thread memos and cheaper checks for zombies. Plain-typed statics; game types stay in the holders and rewrites. */
public final class ZombieMemo {
    private ZombieMemo() {}

    static final Guard isLocalGuard = new Guard("isLocalFast");

    static void init() { isLocalGuard.arm(); paramGuard.arm(); }

    // ---- actionGroupCache (B1) ----

    private static volatile Object zombieGroup, crawlerGroup;

    /** ActionGroup.getActionGroup(name) with the two zombie groups kept after the first non-null answer; any other name is stock. */
    public static Object actionGroup(String name) { return actionGroup(name, ZombieMemo::stockGroup); }

    private static Object stockGroup(String n) { return zombie.characters.action.ActionGroup.getActionGroup(n); }

    static Object actionGroup(String name, Function<String, Object> stock) {
        if ("zombie".equals(name)) { Object g = zombieGroup; if (g == null) { g = stock.apply(name); zombieGroup = g; } return g; }
        if ("zombie-crawler".equals(name)) { Object g = crawlerGroup; if (g == null) { g = stock.apply(name); crawlerGroup = g; } return g; }
        return stock.apply(name);
    }

    static void resetForTest() { zombieGroup = crawlerGroup = null; }

    // ---- isLocalFast (B2) ----

    /** 1 = answer true (single player: no NetworkComponent, the stock default is true), -1 = run stock. */
    public static int isLocalAnswer(boolean client, boolean server) { return client || server ? -1 : 1; }

    // ---- emitterParamSkip (B10) ----

    static final Guard paramGuard = new Guard("emitterParamSkip");

    /** The sound parameters are recomputed when the sound tick is due, a sound waits to start, or the emitter is not clear. */
    static boolean paramsDue(boolean tickDue, boolean hasToStart, boolean emitterClear) { return tickDue || hasToStart || !emitterClear; }
}
