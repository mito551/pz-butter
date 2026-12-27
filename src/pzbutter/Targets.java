package pzbutter;

/**
 * Merged mod patches: which supported targets get patched this session. Recomputed every time the mod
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
        TSARSLIB("tsarslib", true, "tsarslib", "modTsarslib"),
        SIZEMATTER("SizeMatter", false, "sizematter", "modSizeMatter"),
        VIEWPOINT("Viewpoint", true, "viewpoint", "modViewpoint"),
        SHELFCONTENTS3D("ShelfContents3D", true, "shelfcontents3d", "modShelfContents3D"),
        XENSENHANCEDGUIVIEWPOINT("XensEnhancedGUI", true, "xensenhancedguiviewpoint", "modXensEnhancedGUIViewpoint"),
        VIEWPOINTATMOSPHERICS("ViewpointAtmospherics", false, "viewpointatmospherics", "modViewpointAtmospherics"),
        VIEWPOINTVEHICLEHANDLING("ViewpointImmersiveWeathers", true, "viewpointvehiclehandling", "modViewpointVehicleHandling"),
        VIEWPOINTPHYSICSPROPS("ViewpointPhysicsProps", true, "viewpointphysicsprops", "modViewpointPhysicsProps"),
        GRADUALSTRESS("GradualStress", true, "gradualstress", "modGradualStress"),
        REVIVAL("JaxeRevival", true, "revival", "modRevival"),
        PRREFRESH("ProjectReflectionsV2", true, "prrefresh", "modProjectReflectionsRefresh"),
        PRBACK("ProjectReflectionsV2", true, "prback", "modProjectReflectionsBack"),
        VFE("VFExpansion1", false, "vfe", "modVFE"),
        PROJECTVIEWPOINTQOL("ProjectViewpointQOL", true, "projectviewpointqol", "modProjectViewpointQOL"),
        PROJECTFULLHD("ProjectFullHD", false, "projectfullhd", "modProjectFullHD"),
        NEATUIGAMEOPTIONS("NeatUI_GameOptions", true, "neatuigameoptions", "modNeatUIGameOptions"),
        MOODLEQUARTERS("moodle_quarters", true, "moodlequarters", "modMoodleQuarters"),
        CONVENIENCESTRUCTUREHEALTH("Convenience_StructureHealth", true, "conveniencestructurehealth", "modConvenienceStructureHealth"),
        SMBSTEPS("SMB_steps", true, "smbsteps", "modSMBSteps"),
        REPAIRABLEWINDOWS("RepairableWindows", false, "repairablewindows", "modRepairableWindows"),
        LEGENDARYUTILITYLOOT("LULB42", true, "legendaryutilityloot", "modLegendaryUtilityLoot"),
        HORSEMOD("Horse", true, "horsemod", "modHorseMod"),
        FLETCHER("Fletcher", true, "fletcher", "modFletcher"),
        FITTEDBARRICADES("FittedBarricades", true, "fittedbarricades", "modFittedBarricades"),
        VIEWPOINTVISIBLELOOT("ViewpointVisibleLoot", true, "viewpointvisibleloot", "modViewpointVisibleLoot"),
        LIVEWATER("batman_LiveWater", true, "livewater", "modLiveWater"),
        CONVENIENCELARGEGATES("Convenience_LargeGates", true, "convlargegates", "modConvenienceLargeGates"),
        CONVENIENCEDOORLOCKS("Convenience_DoorLocks", true, "convdoorlocks", "modConvenienceDoorLocks"),
        BETTERGENERATORINFO("BetterGeneratorInfo", true, "bettergeneratorinfo", "modBetterGeneratorInfo"),
        EXPANDEDSTORAGE("ExpandedStorage", false, "expandedstorage", "modExpandedStorage"),
        THISISYOURLIFE("ThisIsYourLife", true, "thisisyourlife", "modThisIsYourLife"),
        LIVINGPROPSREVIVED("LivingPropsRevived", true, "livingpropsrevived", "modLivingPropsRevived"),
        SMBQOL("SMB_QOL", true, "smbqol", "modSMBQOL"),
        KJEVERYWALL3D("KJEveryWall3D", true, "kjeverywall3d", "modKJEveryWall3D");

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
    /** Every target by ordinal; replaced whole on each recompute. The three fields above are the hot readers' copies. */
    private static final boolean[] NONE = new boolean[Target.values().length];
    private static volatile boolean[] state = NONE;

    /** The game's activated mods: LuaManager.GlobalObject.getActivatedMods() returns this same list. Test seam. */
    static java.util.function.Supplier<java.util.List<String>> modIds = () -> zombie.ZomboidFileSystem.instance.getModIDs();
    private static volatile java.util.Set<String> activeIds;

    private Targets() {}

    /** True when mod {@code modId} is enabled. The list is read once per Lua load (recompute resets it). */
    public static boolean active(String modId) {
        java.util.Set<String> ids = activeIds;
        if (ids == null) {
            try {
                ids = new java.util.HashSet<>();
                for (String id : modIds.get()) if (id != null) ids.add(id.startsWith("\\") ? id.substring(1) : id);
            } catch (Throwable t) {
                return false;   // not readable yet (before the file system starts): read again on the next call
            }
            activeIds = ids;
        }
        return ids.contains(modId);
    }

    static void resetActive() { activeIds = null; }

    public static boolean enabled(Target t) {
        return state[t.ordinal()];
    }

    public static String luaKey(Target t) { return t.lua; }

    /** on = target mod active AND the master switch AND the side (client-only modules stay off on a server). */
    static synchronized void recompute() {
        resetActive();
        try {
            Target[] all = Target.values();
            boolean[] now = new boolean[all.length];
            for (Target t : all) now[t.ordinal()] = eval(t);
            state = now;
            damnLib = now[Target.DAMNLIB.ordinal()];
            ki5 = now[Target.KI5.ordinal()];
            tsarsLib = now[Target.TSARSLIB.ordinal()];
            Addons.refresh(now);
            PrRates.refreshOn = now[Target.PRREFRESH.ordinal()];
            PrRates.backOn = now[Target.PRBACK.ordinal()];
        } catch (Throwable t) {
            guard.fail(t);
            damnLib = ki5 = tsarsLib = false;
            PrRates.refreshOn = PrRates.backOn = false;
            state = NONE;
        }
        // ponytail: cleared on every call (about 5 per Lua reset) rather than diffed; the maps are tiny and the call is cold.
        ThirdPartyPatches.clearForReload();
        TsarThrottle.reset();
        DamnGate.clear();
        try { LuaBudget.refreshShipped(); } catch (Throwable t) { LuaBudget.guard.fail(t); }   // the mod list exists now; at LuaBudget.init (inside the mod loader) it did not
    }

    private static boolean eval(Target t) {
        if (!Settings.enabled || !active(t.modId)) return false;
        if (t.clientOnly && Side.server()) return false;
        // TSARSLIB is held for 1.0 (user 2026-11-19): the 2026-11-08 A/B showed no gain; its key defaults off until a refinery round shows one.
        if (!Settings.flag(t.key)) return false;
        return t != Target.KI5 || !Settings.forced(KI5_COMPAT);
    }

    /** ZomboidFileSystem.loadMods exit: the mod list is final. */
    @Guarded("guard")
    public static void onLoadMods() {
        recompute();
        loadOwnLuaOnClient();
    }

    private static volatile long ownLuaAt;

    /**
     * C-267 (VPMC 7): a multiplayer client loads only the mods its server lists, so a server without PZ Butter would leave out
     * every file of its Lua (options page, mod patches, dev scene). Load our folder last, after the mods it patches.
     * Not on a server that checks Lua files: files it does not have get the player kicked, and its owner asked for that.
     * ponytail: loadMods(String) calls loadMods(List) and both exits come here, so a second call within 3 s is the same load.
     */
    static void loadOwnLuaOnClient() {
        try {
            if (!zombie.network.GameClient.client || !Settings.flag("clientLuaUnlisted")) return;
            long now = System.currentTimeMillis();
            if (now - ownLuaAt < 3000) return;
            ownLuaAt = now;
            var fs = zombie.ZomboidFileSystem.instance;
            if (fs.getModIDs().contains("PZButter")) return;
            if (zombie.network.ServerOptions.instance.doLuaChecksum.getValue()) {
                Log.say("clientLuaUnlisted: this server does not list PZ Butter and checks Lua files, so ours stay out: no options page, no mod patches written in Lua");
                return;
            }
            fs.loadMod("PZButter");
            fs.getModIDs().add("PZButter");   // the live list: the game runs the Lua folders of the mods in it, loadMod only registers the files (C-523)
            Log.say("clientLuaUnlisted: this server does not list PZ Butter, its Lua is loaded for this client");
        } catch (Throwable t) {
            Log.say("clientLuaUnlisted failed: " + t);
        }
    }

    static void resetForTest() {
        resetActive();
        ownLuaAt = 0;
        modIds = () -> zombie.ZomboidFileSystem.instance.getModIDs();
        damnLib = ki5 = tsarsLib = false;
        PrRates.refreshOn = PrRates.backOn = false;
        state = NONE;
    }
}
