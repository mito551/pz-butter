package pzbutter;

import java.util.List;

/** KP-2: find one event callback by its file. Run with -ea. */
public final class CallbacksTest {
    private CallbacksTest() {}

    public static void run() { pickUnique(); pickNone(); pickTwo(); pickNormalises(); hash(); }

    static void pickUnique() {
        assert Callbacks.pick(List.of("/a/x.lua", "/m/KI5PerfPatch/42/media/lua/shared/KI5PerfPatch_VehicleUpdates.lua"),
            "ki5perfpatch_vehicleupdates.lua") == 1 : "unique match";
    }
    static void pickNone() { assert Callbacks.pick(List.of("/a/x.lua"), "y.lua") == -1 : "no match"; }
    static void pickTwo() {
        assert Callbacks.pick(List.of("/a/damn_spawns.lua", "/b/DAMN_Spawns.lua"), "damn_spawns.lua") == -1 : "two matches = none";
    }
    static void pickNormalises() {
        assert Callbacks.pick(java.util.Arrays.asList(null, "C:\\m\\Lib\\DAMN_Spawns.lua"), "DAMN_Spawns.lua") == 1 : "null entry skipped, backslashes and case normalised";
        assert Callbacks.pick(List.of("/m/notdamn_spawns.lua"), "damn_spawns.lua") == -1 : "suffix must start at a '/'";
    }
    static void hash() {
        java.io.File f = SelfTest.write("abc");
        assert "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad".equals(Callbacks.sha256(f.getPath())) : "sha256 of abc";
        assert Callbacks.sha256("/no/such/file") == null : "unreadable file = null";
    }
}
