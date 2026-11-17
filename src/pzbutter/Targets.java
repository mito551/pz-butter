package pzbutter;

/**
 * Butter Smooth Mods (PZButter_Mods): which supported targets get patched this session. Recomputed every time the mod
 * list can have changed (ZomboidFileSystem.loadMods exit, LuaManager.LoadDirBase entry) and published to Lua as
 * PZButter.smooth. One volatile field per target, so a hot reader pays one field read and no lookup.
 */
public final class Targets {
    static final Guard guard = new Guard("Butter Smooth Mods targets");

    /** modId: the mod patched; legacyId: the old fix mod (a data-only shim now); key: its switch; lua: its name in PZButter.smooth. */
    public enum Target {
        DAMNLIB("damnlib", "PZButter_DamnLib", "smoothDamnLib", "damnlib"),
        KI5("damnlib", "PZButter_KI5", "smoothKi5", "ki5"),
        TSARSLIB("tsarslib", "PZButter_TsarsLib", "smoothTsarsLib", "tsarslib");

        final String modId, legacyId, key, lua;

        Target(String modId, String legacyId, String key, String lua) {
            this.modId = modId;
            this.legacyId = legacyId;
            this.key = key;
            this.lua = lua;
        }
    }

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

    /**
     * on = target mod active AND (PZButter_Mods active OR the old fix mod active) AND the key (Settings.flag: master
     * switch, side, modCompat). The old fix mod being active also turns it on whatever the key says: that mod was the switch (disable it to turn the module off).
     */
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
    }

    private static boolean eval(Target t) {
        if (!ThirdParty.active(t.modId)) return false;
        boolean legacy = ThirdParty.active(t.legacyId);
        if (!legacy && !ThirdParty.active("PZButter_Mods")) return false;   // legacy term goes when the shims require PZButter_Mods
        if (Settings.flag(t.key)) return true;
        return legacy && Settings.enabled && !Settings.forced(t.key) && Side.allowed(t.key);
    }

    /** ZomboidFileSystem.loadMods exit: the mod list is final. */
    public static void onLoadMods() {
        try { recompute(); } catch (Throwable t) { guard.fail(t); }
    }

    static void resetForTest() {
        damnLib = ki5 = tsarsLib = false;
    }
}
