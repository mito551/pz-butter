package pzbutter;

import java.util.List;

/** Butter Smooth Mods target flags (Plan butter-smooth Task 2.1/2.2). Run with -ea. */
public final class TargetsTest {
    private TargetsTest() {}

    public static void run() {
        flipBothWays();
        noSwitch();
        absentOrOverriddenStaysOff();
        serverSide();
        activeReadsList();
        forcedOff();
        unreadableList();
        luaTablePublished();
        ownLuaOnAServerWithoutUs();
        reset();
    }

    /** C-523: the game loads the Lua of the mods in getModIDs(); loadMod alone only registers the files. A server that checks Lua gets none of ours. */
    static void ownLuaOnAServerWithoutUs() {
        fresh("clientLuaUnlisted=true\n");
        var mods = zombie.ZomboidFileSystem.instance.getModIDs();
        var checks = zombie.network.ServerOptions.instance.doLuaChecksum;
        boolean client = zombie.network.GameClient.client, checked = checks.getValue();
        try {
            zombie.network.GameClient.client = true;
            checks.setValue(false);
            mods.clear();
            mods.add("damnlib");
            Targets.loadOwnLuaOnClient();
            assert mods.equals(List.of("damnlib", "PZButter")) : "loaded last: " + mods;
            Targets.resetForTest();
            Targets.loadOwnLuaOnClient();
            assert mods.equals(List.of("damnlib", "PZButter")) : "only once: " + mods;
            for (boolean server : new boolean[] {true, false}) {   // it checks Lua files; single player
                Targets.resetForTest();
                zombie.network.GameClient.client = server;
                checks.setValue(server);
                mods.clear();
                Targets.loadOwnLuaOnClient();
                assert mods.isEmpty() : (server ? "a server that checks Lua: " : "single player: ") + mods;
            }
        } finally { zombie.network.GameClient.client = client; checks.setValue(checked); mods.clear(); }
    }

    private static void list(String... ids) {
        Targets.modIds = () -> List.of(ids);
        Targets.recompute();
    }

    private static void reset() {
        Targets.resetForTest();
        Side.resetForTest();
    }

    private static void fresh(String settings) {
        reset();
        SelfTest.load("enabled=true\n" + settings);
        Side.forTest(false, false);
    }

    /** The flags follow the list both ways, as after two ResetLua in a row. */
    static void flipBothWays() {
        fresh("");
        list("PZButter", "damnlib");
        assert Targets.ki5 && Targets.damnLib : "target on";
        list("PZButter", "PZButter_Mods");
        assert !Targets.ki5 && !Targets.damnLib : "target removed from the list";
        list("PZButter", "damnlib");
        assert Targets.ki5 && Targets.damnLib : "target back";
    }

    /** Plan 39 C9: one hidden key per target: absent -> off; present -> on; present plus overrides=-mod<Target> -> off; a plain line moves into overrides. */
    static void absentOrOverriddenStaysOff() {
        fresh("");
        list();
        assert !Targets.damnLib && !Targets.ki5 : "target absent";
        list("damnlib");
        assert Targets.damnLib && Targets.ki5 : "target present";
        fresh("overrides=-modKi5\n");
        list("damnlib");
        assert Targets.damnLib && !Targets.ki5 : "-modKi5 in overrides turns that one off";
        fresh("modKi5=false\n");
        list("damnlib");
        assert !Targets.ki5 && Targets.damnLib : "a plain line reads false too";
        assert !Keys.visible(Keys.BY_NAME.get("modKi5")) && Unit.of("modKi5") == null : "no page row, no unit";
        fresh("overrides=+modTsarslib\n");
        list("tsarslib");
        assert Targets.tsarsLib : "the held target runs once its key is on";
        fresh("");
    }

    /** A module runs whenever its target is enabled and its key is on; the master switch still wins. */
    static void noSwitch() {
        fresh("");
        list("damnlib");
        assert Targets.damnLib : "on whenever damnlib is enabled";
        list("tsarslib");
        assert !Targets.tsarsLib : "TsarsLib is held for 1.0 (no measured gain)";
        fresh("enabled=false\n");
        list("tsarslib", "damnlib");
        assert !Targets.tsarsLib && !Targets.damnLib && !Targets.ki5 : "the master switch wins";
    }

    static void serverSide() {
        fresh("");
        Side.forTest(true, false);
        list("damnlib", "tsarslib");
        assert !Targets.ki5 && !Targets.tsarsLib && Targets.damnLib : "client-only modules stay off on a server";
    }

    /** Plan 17 Task 0: a mod is active when listed in the game's activated-mods list, read once per recompute. */
    static void activeReadsList() {
        reset();
        int[] reads = {0};
        Targets.modIds = () -> { reads[0]++; return List.of("PZButter", "\\PZButter_KI5"); };
        assert Targets.active("PZButter_KI5") : "listed mod is active (a leading backslash is ignored)";
        assert !Targets.active("PZButter_DamnLib") : "unlisted mod is not active";
        assert reads[0] == 1 : "the list is read once, then cached";
        Targets.resetActive();
        Targets.modIds = () -> List.of();
        assert !Targets.active("PZButter_KI5") : "a new Lua load reads the list again";
    }

    static void forcedOff() {
        fresh("");
        Settings.force(List.of("mod:PZButter_Mods.list"));
        list("damnlib");
        assert Targets.damnLib : "an overlap on the loadMods hook switches nothing off";
    }

    static void unreadableList() {
        fresh("");
        Targets.modIds = () -> { throw new IllegalStateException("no file system yet"); };
        Targets.recompute();
        assert !Targets.ki5 && !Targets.damnLib && !Targets.tsarsLib : "unreadable list: all off, no exception";
    }

    static void luaTablePublished() {
        fresh("");
        list("damnlib");
        se.krka.kahlua.j2se.KahluaTableImpl t = LuaPatches.smoothTable();
        assert t.rawget("ki5") == Boolean.TRUE && t.rawget("damnlib") == Boolean.TRUE : "published on";
        assert t.rawget("tsarslib") == Boolean.FALSE : "published off (tsarslib not enabled)";
    }
}
