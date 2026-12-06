package pzbutter;

/**
 * Butter Smooth Mods (PZButter_Mods): which supported targets get patched this session. Recomputed every time the mod
 * list can have changed (ZomboidFileSystem.loadMods exit, LuaManager.LoadDirBase entry) and published to Lua as
 * PZButter.smooth. One volatile field per target, so a hot reader pays one field read and no lookup.
 */
public final class Targets {
    static final Guard guard = new Guard("Butter Smooth Mods targets");

    /** modId: the mod patched; clientOnly: off in a server process; lua: its name in PZButter.smooth; key: the hidden settings key
     *  (kind MODPATCH, never on the options page; set -mod<Target> in overrides to turn the patch off). A module runs while its
     *  target is enabled and its key is on. */
    public enum Target {
        DAMNLIB("damnlib", false, "damnlib", "modDamnlib"),
        KI5("damnlib", true, "ki5", "modKi5"),
        TSARSLIB("tsarslib", true, "tsarslib", "modTsarslib");

        final String modId, lua, key;
        final boolean clientOnly;

        Target(String modId, boolean clientOnly, String lua, String key) {
            this.modId = modId;
            this.clientOnly = clientOnly;
            this.lua = lua;
            this.key = key;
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
        // TSARSLIB is held for 1.0 (user 2026-11-19): the 2026-11-08 A/B showed no gain; its key defaults off until a refinery round shows one.
        if (!Settings.flag(t.key)) return false;
        return t != Target.KI5 || !Settings.forced(KI5_COMPAT);
    }

    /** ZomboidFileSystem.loadMods exit: the mod list is final. */
    @Guarded("guard")
    public static void onLoadMods() {
        recompute();
    }

    static void resetForTest() {
        damnLib = ki5 = tsarsLib = false;
    }
}
