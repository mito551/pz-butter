package pzbutter;

import java.util.List;
import java.util.Set;

/** LuajitCoord: the kill-switch file edit, the yield keys, and the H2/H3 class sets (no pz-luajit agent here). */
final class LuajitCoordTest {
    static void run() throws Exception {
        yieldKeysAreKnown();
        killSwitchRoundTrip();
        inactiveSkipsNothing();
        wovenPlanLeavesShadowedOutOnlyWithLuajit();
        System.out.println("[test] LuajitCoordTest ok");
    }

    static void yieldKeysAreKnown() {
        for (String k : LuajitCoord.YIELD) check(Keys.BY_NAME.containsKey(k), "unknown yield key " + k);
        check(!LuajitCoord.YIELD.contains("luaBudget") && !LuajitCoord.YIELD.contains("luaWorkerGate"), "KEEP keys never yield");
    }

    static void killSwitchRoundTrip() {
        String user = "stats=true\n";
        String off = LuajitCoord.killSwitch(user, true);
        check(off.equals("stats=true\n" + LuajitCoord.MARK + "\nenabled=false\n"), "off appends our block: " + off);
        check(LuajitCoord.killSwitch(off, true).equals(off), "off twice writes one block");
        check(LuajitCoord.killSwitch(off, false).equals(user), "on takes back exactly our block");
        check(LuajitCoord.killSwitch("enabled=false\n", false).equals("enabled=false\n"), "a player's own enabled=false stays");
        check(LuajitCoord.killSwitch("", false).isEmpty(), "no file, nothing written");
        check(LuajitCoord.killSwitch("a=1\r\n" + LuajitCoord.MARK + "\r\nenabled=false\r\n", false).equals("a=1\n"), "CRLF file");
    }

    static void inactiveSkipsNothing() {
        String was = System.getProperty("pzluajit.active");
        try {
            System.clearProperty("pzluajit.active");
            check(!LuajitCoord.active() && !LuajitCoord.skips("se/krka/kahlua/vm/KahluaThread"), "no marker: nothing skipped");
            System.setProperty("pzluajit.active", "0");
            check(LuajitCoord.present() && !LuajitCoord.active() && !LuajitCoord.skips("se/krka/kahlua/vm/KahluaThread"), "aborted: present, our hooks run");
            System.setProperty("pzluajit.active", "1");
            check(LuajitCoord.active() && !LuajitCoord.skips("zombie/GameTime"), "active: only the nine classes are skipped");
            check(LuajitCoord.INSTRUMENTS.stream().allMatch(k -> Keys.BY_NAME.containsKey(k)), "every instrument key is declared");
            System.setProperty("pzluajit.active", "0");
            check(LuajitCoord.blind().isEmpty(), "not active: no blind-readings suffix");
        } finally {
            if (was == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", was);
        }
    }

    static void wovenPlanLeavesShadowedOutOnlyWithLuajit() {
        Set<String> changed = Set.of("se/krka/kahlua/vm/KahluaThread", "zombie/GameTime");
        String was = System.getProperty("pzluajit.active");
        try {
            System.clearProperty("pzluajit.active");
            boolean coord = LuajitCoord.coordOn();
            check(WovenJar.plan(List.of(), changed, Set.of()).classes().contains("se/krka/kahlua/vm/KahluaThread"), "without pz-luajit the class is saved");
            System.setProperty("pzluajit.active", "0");   // installed (aborted): H2 still applies
            var c = WovenJar.plan(List.of(), changed, Set.of()).classes();
            check(c.contains("zombie/GameTime") && c.contains("se/krka/kahlua/vm/KahluaThread") != coord, "with pz-luajit and luajitCoord the shadowed class is left out");
        } finally {
            if (was == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", was);
        }
    }

    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
