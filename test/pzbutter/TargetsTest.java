package pzbutter;

import java.util.List;

/** Butter Smooth Mods target flags (Plan butter-smooth Task 2.1/2.2). Run with -ea. */
public final class TargetsTest {
    private TargetsTest() {}

    public static void run() {
        flipBothWays();
        needsModsMod();
        legacyOptIn();
        serverSide();
        forcedOff();
        unreadableList();
        luaTablePublished();
        reset();
    }

    private static void list(String... ids) {
        ThirdParty.modIds = () -> List.of(ids);
        Targets.recompute();
    }

    private static void reset() {
        ThirdParty.resetForTest();
        Targets.resetForTest();
        Settings.unforce("smoothKi5");
        Side.resetForTest();
    }

    private static void fresh(String settings) {
        reset();
        Settings.load(SelfTest.write("enabled=true\n" + settings));
        Side.forTest(false, false);
    }

    /** The flags follow the list both ways, as after two ResetLua in a row. */
    static void flipBothWays() {
        fresh("");
        list("PZButter", "PZButter_Mods", "damnlib");
        assert Targets.ki5 && Targets.damnLib : "target on";
        list("PZButter", "PZButter_Mods");
        assert !Targets.ki5 && !Targets.damnLib : "target removed from the list";
        list("PZButter", "PZButter_Mods", "damnlib");
        assert Targets.ki5 && Targets.damnLib : "target back";
    }

    static void needsModsMod() {
        fresh("");
        list("PZButter", "damnlib");
        assert !Targets.damnLib && !Targets.ki5 : "no PZButter_Mods, no module";
    }

    static void legacyOptIn() {
        fresh("");
        list("PZButter_Mods", "tsarslib");
        assert !Targets.tsarsLib : "default off";
        list("PZButter_Mods", "tsarslib", "PZButter_TsarsLib");
        assert Targets.tsarsLib : "old id active: opts in";
        fresh("enabled=false\n");
        list("PZButter_Mods", "tsarslib", "PZButter_TsarsLib");
        assert !Targets.tsarsLib : "the master switch still wins";
        fresh("");
        list("tsarslib", "PZButter_TsarsLib");
        assert Targets.tsarsLib : "old id alone still works (shim not yet requiring PZButter_Mods)";
    }

    static void serverSide() {
        fresh("smoothTsarsLib=true\n");
        Side.forTest(true, false);
        list("PZButter_Mods", "damnlib", "tsarslib");
        assert !Targets.ki5 && !Targets.tsarsLib && Targets.damnLib : "client-only modules stay off on a server";
    }

    static void forcedOff() {
        fresh("");
        Settings.force(List.of("smoothKi5"));
        list("PZButter_Mods", "damnlib");
        assert !Targets.ki5 && Targets.damnLib : "modCompat=auto switched KI5 off";
    }

    static void unreadableList() {
        fresh("");
        ThirdParty.modIds = () -> { throw new IllegalStateException("no file system yet"); };
        Targets.recompute();
        assert !Targets.ki5 && !Targets.damnLib && !Targets.tsarsLib : "unreadable list: all off, no exception";
    }

    static void luaTablePublished() {
        fresh("");
        list("PZButter_Mods", "damnlib");
        se.krka.kahlua.j2se.KahluaTableImpl t = LuaPatches.smoothTable();
        assert t.rawget("ki5") == Boolean.TRUE && t.rawget("damnlib") == Boolean.TRUE : "published on";
        assert t.rawget("tsarslib") == Boolean.FALSE : "published off";
    }
}
