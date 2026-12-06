package pzbutter;

import java.util.List;

/** Butter Smooth Mods target flags (Plan butter-smooth Task 2.1/2.2). Run with -ea. */
public final class TargetsTest {
    private TargetsTest() {}

    public static void run() {
        flipBothWays();
        needsModsMod();
        noSwitch();
        absentOrOverriddenStaysOff();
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
        Settings.unforce(Targets.KI5_COMPAT);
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

    /** Plan 39 C9: one hidden key per target: absent -> off; present -> on; present plus overrides=-mod<Target> -> off; a plain line moves into overrides. */
    static void absentOrOverriddenStaysOff() {
        fresh("");
        list("PZButter_Mods");
        assert !Targets.damnLib && !Targets.ki5 : "target absent";
        list("PZButter_Mods", "damnlib");
        assert Targets.damnLib && Targets.ki5 : "target present";
        fresh("overrides=-modKi5\n");
        list("PZButter_Mods", "damnlib");
        assert Targets.damnLib && !Targets.ki5 : "-modKi5 in overrides turns that one off";
        fresh("modKi5=false\n");
        list("PZButter_Mods", "damnlib");
        assert !Targets.ki5 && Targets.damnLib : "a plain line reads false too";
        assert !Keys.visible(Keys.BY_NAME.get("modKi5")) && Unit.of("modKi5") == null : "no page row, no unit";
        fresh("overrides=+modTsarslib\n");
        list("PZButter_Mods", "tsarslib");
        assert Targets.tsarsLib : "the held target runs once its key is on";
        fresh("");
    }

    /** A module runs whenever its target and PZButter_Mods are enabled and its key is on; the master switch still wins. */
    static void noSwitch() {
        fresh("");
        list("PZButter_Mods", "damnlib");
        assert Targets.damnLib : "on whenever damnlib is enabled";
        list("PZButter_Mods", "tsarslib");
        assert !Targets.tsarsLib : "TsarsLib is held for 1.0 (no measured gain)";
        fresh("enabled=false\n");
        list("PZButter_Mods", "tsarslib", "damnlib");
        assert !Targets.tsarsLib && !Targets.damnLib && !Targets.ki5 : "the master switch wins";
        fresh("");
        list("tsarslib", "PZButter_TsarsLib");
        assert !Targets.tsarsLib : "an old id alone does nothing (its shim requires PZButter_Mods)";
    }

    static void serverSide() {
        fresh("");
        Side.forTest(true, false);
        list("PZButter_Mods", "damnlib", "tsarslib");
        assert !Targets.ki5 && !Targets.tsarsLib && Targets.damnLib : "client-only modules stay off on a server";
    }

    static void forcedOff() {
        fresh("");
        Settings.force(List.of(Targets.KI5_COMPAT));
        list("PZButter_Mods", "damnlib");
        assert !Targets.ki5 && Targets.damnLib : "modCompat=auto switched KI5 off";
        Settings.force(List.of("mod:PZButter_Mods.list"));
        list("PZButter_Mods", "damnlib");
        assert Targets.damnLib : "an overlap on the loadMods hook switches nothing off";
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
        assert t.rawget("tsarslib") == Boolean.FALSE : "published off (tsarslib not enabled)";
    }
}
