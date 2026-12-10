package pzbutter;

import java.util.List;

/** Checks for the KI5 part-mod gate (Plan 17) and Targets.active(). Run with -ea. */
public final class ThirdPartyTest {
    private ThirdPartyTest() {}

    public static void run() {
        gateWindow();
        gateOff();
        flushOnEndEvery();
        activeReadsList();
        clearedOnReload();
        reset();
    }

    private static void reset() {
        ThirdPartyPatches.resetForTest();
        Targets.resetForTest();
        Side.resetForTest();
    }

    private static void enableKi5(boolean on) {
        reset();
        Settings.load(SelfTest.write("enabled=true\n"));
        Side.forTest(false, false);
        Targets.modIds = () -> on ? List.of("PZButter_Mods", "damnlib") : List.of("PZButter_Mods");
        Targets.recompute();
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
        Targets.modIds = () -> { throw new IllegalStateException("no file system yet"); };
        Targets.resetActive();
        assert !Targets.active("PZButter_KI5") : "an unreadable list means not active";
    }

    /** The throttle follows Targets.ki5; a reload clears the vehicle references it holds. */
    static void clearedOnReload() {
        enableKi5(true);
        assert Targets.ki5 : "on while KI5 is a target";
        ThirdPartyPatches.beginEvery();
        assert ThirdPartyPatches.partModGate(1, 2, 1_000);
        ThirdPartyPatches.notePart(1, 2, null, null);
        assert ThirdPartyPatches.allowedForTest() == 1 && ThirdPartyPatches.pendingForTest() == 1 : "state held";
        Targets.modIds = () -> List.of("PZButter_Mods");
        Targets.recompute();
        assert !Targets.ki5 : "off once damnlib is gone";
        assert ThirdPartyPatches.allowedForTest() == 0 && ThirdPartyPatches.pendingForTest() == 0 : "no state survives the reload";
    }

    static void gateWindow() {
        enableKi5(true);
        ThirdPartyPatches.beginEvery();
        assert ThirdPartyPatches.partModGate(1, 2, 1_000) : "first call passes";
        assert !ThirdPartyPatches.partModGate(1, 2, 1_050) : "same part inside 100 ms is held";
        assert ThirdPartyPatches.partModGate(1, 2, 1_100) : "next window passes";
        assert ThirdPartyPatches.partModGate(1, 3, 1_050) : "another part has its own window";
        assert ThirdPartyPatches.partModGate(2, 2, 1_050) : "another vehicle has its own window";
        ThirdPartyPatches.endEvery();
    }

    static void gateOff() {
        enableKi5(false);
        ThirdPartyPatches.beginEvery();
        assert ThirdPartyPatches.partModGate(7, 1, 1_000) : "off always passes";
        assert ThirdPartyPatches.partModGate(7, 1, 1_001) : "off does not hold";
        ThirdPartyPatches.endEvery();

        enableKi5(true);
        assert ThirdPartyPatches.partModGate(8, 1, 1_000) : "no every handler means pass";
        assert ThirdPartyPatches.partModGate(8, 1, 1_001) : "no every handler never holds";
    }

    static void flushOnEndEvery() {
        enableKi5(true);
        ThirdPartyPatches.beginEvery();
        assert ThirdPartyPatches.partModGate(9, 9, 2_000) : "first call passes";
        assert !ThirdPartyPatches.partModGate(9, 9, 2_050) : "held once";
        ThirdPartyPatches.notePart(9, 9, null, null);
        assert ThirdPartyPatches.pendingForTest() == 1 : "held state remembered";
        ThirdPartyPatches.endEvery();
        assert ThirdPartyPatches.pendingForTest() == 0 : "endEvery flushes the held state";
    }
}
