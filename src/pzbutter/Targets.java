package pzbutter;

/**
 * Butter Smooth Mods (PZButter_Mods): which supported targets get patched this session. Recomputed every time the mod
 * list can have changed (ZomboidFileSystem.loadMods exit, LuaManager.LoadDirBase entry) and published to Lua as
 * PZButter.smooth. One volatile field per target, so a hot reader pays one field read and no lookup.
 */
public final class Targets {
    static final Guard guard = new Guard("Butter Smooth Mods targets");

    /** modId: the mod patched; clientOnly: off in a server process; lua: its name in PZButter.smooth. No settings key:
     *  a module runs whenever its target is enabled (mod patches have no switches). */
    public enum Target {
        DAMNLIB("damnlib", false, "damnlib"),
        KI5("damnlib", true, "ki5"),
        TSARSLIB("tsarslib", true, "tsarslib");

        final String modId, lua;
        final boolean clientOnly;

        Target(String modId, boolean clientOnly, String lua) {
            this.modId = modId;
            this.clientOnly = clientOnly;
            this.lua = lua;
        }
    }

    /** modCompat=auto forces this off when another Java mod patches BaseVehicle.transmitPartModData (ThirdPartyPatches). */
    static final String KI5_COMPAT = "mod:PZButter_Mods.ki5";

    public static volatile boolean damnLib, ki5, tsarsLib;

    private Targets() {}

    public static boolean enabled(Target t) {
        return switch (t) {
            case DAMNLIB -> damnLib;
            case KI5 -> ki5;
            case TSARSLIB -> tsarsLib;
        };
    }

    public static String luaKey(Target t) { return t.lua; }

    /** on = target mod active AND PZButter_Mods active AND the master switch AND the side (client-only modules stay off on a server). */
    static synchronized void recompute() {
        ThirdParty.resetActive();
        boolean d = false, k = false, s = false;
        try {
            d = eval(Target.DAMNLIB);
            k = eval(Target.KI5);
            s = eval(Target.TSARSLIB);
        } catch (Throwable t) {
            guard.fail(t);
            d = k = s = false;
        }
        damnLib = d;
        ki5 = k;
        tsarsLib = s;
        // ponytail: cleared on every call (about 5 per Lua reset) rather than diffed; the maps are tiny and the call is cold.
        ThirdParty.clearForReload();
        TsarThrottle.reset();
        DamnGate.clear();
        try { LuaTick.reset(); } catch (Throwable t) { LuaTick.guard.fail(t); }
    }

    private static boolean eval(Target t) {
        if (!Settings.enabled || !ThirdParty.active(t.modId) || !ThirdParty.active("PZButter_Mods")) return false;
        if (t.clientOnly && Side.server()) return false;
        // Held for 1.0 (user 2026-11-19): the 2026-11-08 A/B showed no gain; it returns after a refinery round shows one.
        if (t == Target.TSARSLIB) return false;
        return t != Target.KI5 || !Settings.forced(KI5_COMPAT);
    }

    /** ZomboidFileSystem.loadMods exit: the mod list is final. */
    public static void onLoadMods() {
        try { recompute(); } catch (Throwable t) { guard.fail(t); }
    }

    static void resetForTest() {
        damnLib = ki5 = tsarsLib = false;
    }
}
