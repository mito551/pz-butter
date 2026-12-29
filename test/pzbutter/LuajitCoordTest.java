package pzbutter;

import java.util.List;
import java.util.Set;

/** LuajitCoord: the kill-switch file edit, the yield keys, and the H2/H3 class sets (no pz-luajit agent here). */
final class LuajitCoordTest {
    static void run() throws Exception {
        yieldKeysAreKnown();
        assert Settings.coordinatedKeys().containsAll(LuajitCoord.YIELD) : "the staleness check must see the luajit yield keys too";
        assert ModCoords.parseSideOverrides("A=x, b = Y ,bad,c=?", v -> v.equals("x") || v.equals("y") ? v : null).equals(java.util.Map.of("a", "x", "b", "y"));
        killSwitchRoundTrip();
        inactiveSkipsNothing();
        switchesDoNotUnguard();
        serverStandsBackAndKeepsLuajitOn();
        wovenPlanLeavesShadowedOutOnlyWithLuajit();
        shadowIndexMatch();
        agentArgParsing();
        holderFiltering();
        bakedShadowLiftsAotGuard();
        System.out.println("[test] LuajitCoordTest ok");
    }

    /** C-327: the idx-vs-game check that decides whether pz-luajit's swap can run on this game. */
    static void shadowIndexMatch() throws Exception {
        byte[] a = "alpha".getBytes(), b = "beta".getBytes();
        var md = java.security.MessageDigest.getInstance("SHA-256");
        String ha = java.util.HexFormat.of().formatHex(md.digest(a)), hb = java.util.HexFormat.of().formatHex(md.digest(b));
        var idx = LuajitCoord.parseIndex("x/A " + ha + "\r\nx/B " + hb + "\n\n");
        check(idx.size() == 2, "two idx lines: " + idx);
        java.util.function.Function<String, byte[]> game = n -> n.equals("x/A") ? a : b;
        check(LuajitCoord.mismatch(idx, game) == null, "same bytes match");
        check("x/B".equals(LuajitCoord.mismatch(idx, n -> n.equals("x/A") ? a : "changed".getBytes())), "changed class named");
        check("x/A".equals(LuajitCoord.mismatch(idx, n -> null)), "missing class named");
    }

    static void yieldKeysAreKnown() {
        for (String k : LuajitCoord.YIELD) check(Keys.BY_NAME.containsKey(k), "unknown yield key " + k);
        for (String k : java.util.List.of("luaBudget", "luaWorkerGate", "luaRequireIndex", "uiLuaFast")) check(!LuajitCoord.YIELD.contains(k), "KEEP key yields: " + k);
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

    /** C-549: a server runs pz-luajit too. Its mode must read "auto" there: read as "off", PZ Butter would write pz-luajit's off switch. */
    static void serverStandsBackAndKeepsLuajitOn() throws Exception {
        String was = System.getProperty("pzluajit.active");
        try {
            System.setProperty("pzluajit.active", "1");
            Side.forTest(true, false);
            SelfTest.load("enabled=true\noverrides=+luaPrecompile\n");
            check(Settings.flag("luajitCoord") && LuajitCoord.yields(), "a server stands back for pz-luajit");
            check("auto".equals(Settings.mode("luajitMode")), "a server leaves pz-luajit on: " + Settings.mode("luajitMode"));
            LuajitCoord.premain();
            check(!Settings.flag("luaPrecompile"), "a Lua key switched on by hand yields on a server too");
        } finally {
            Side.resetForTest();
            if (was == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", was);
            SelfTest.load("enabled=true\n");
        }
    }

    /** 12-16: modsFeatures=false switched the guard off, hordeTab read a field pz-luajit's table lacks, and its verifier halted the game. */
    static void switchesDoNotUnguard() throws Exception {
        String was = System.getProperty("pzluajit.active");
        try {
            System.setProperty("pzluajit.active", "1");
            SelfTest.load("enabled=true\nmodsFeatures=false\n");
            check(LuajitCoord.coordOn() && LuajitCoord.skips("se/krka/kahlua/j2se/KahluaTableImpl"), "modsFeatures=false keeps the guard");
            SelfTest.load("enabled=true\nluajitCoord=false\n");
            check(LuajitCoord.skips("se/krka/kahlua/j2se/KahluaTableImpl"), "no switch opens pz-luajit's classes");
        } finally {
            if (was == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", was);
            SelfTest.load("enabled=true\n");
        }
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

    static void agentArgParsing() {
        check(LuajitCoord.hasAgentArg(List.of("-javaagent:/opt/pz-luajit.jar")), "javaagent detected");
        check(LuajitCoord.hasAgentArg(List.of("-agentpath:C:\\pz\\pz-luajit-agent.dll=C:\\pz\\pz-luajit.jar")), "windows agentpath detected");
        check(!LuajitCoord.hasAgentArg(List.of("-javaagent:ZombieBuddy.jar")), "unrelated agent ignored");
        check("/opt/pz-luajit.jar".equals(LuajitCoord.extractAgentJar(List.of("-javaagent:/opt/pz-luajit.jar=foo"))), "javaagent jar extracted");
        check("C:\\pz\\pz-luajit.jar".equals(LuajitCoord.extractAgentJar(List.of("-agentpath:C:\\pz\\pz-luajit-agent.dll=C:\\pz\\pz-luajit.jar"))), "agentpath jar extracted");
        check(LuajitCoord.extractAgentJar(List.of("-Xmx8g")) == null, "absent returns null");
    }

    static void holderFiltering() throws Exception {
        String was = System.getProperty("pzluajit.active");
        try {
            System.setProperty("pzluajit.active", "1");
            SelfTest.load("enabled=true\n");
            check(LuajitCoord.skipsHolder(LuaPatches.Rawget.class), "shadowed KahluaTableImpl holder skipped");
            check(LuajitCoord.skipsHolder(LuaPatches.TableAlloc.class), "shadowed J2SEPlatform holder skipped");
            check(LuajitCoord.skipsHolder(LuaPatches.IndexGet.class), "shadowed KahluaThread holder skipped");
            check(LuajitCoord.skipsHolder(LuaPatches.FastCall.class), "LuaJavaInvoker FastCall yields to pz-luajit FastInvoker");
            check(!LuajitCoord.skipsHolder(LuaPatches.Call.class), "LuaCaller.protectedCallVoid kept for LuaBudget");
            check(!LuajitCoord.skipsHolder(LuaPatches.Trigger.class), "Event.trigger kept");
            // WovenJar.patches filters shadowed holders even when zbScanCache is off and WovenJar mode is OFF
            var oldOrig = ZbScan.original;
            try {
                ZbScan.original = (pkg, l) -> List.of(LuaPatches.Rawget.class, LuaPatches.FastCall.class, LuaPatches.Call.class);
                @SuppressWarnings("unchecked")
                var filtered = (List<Class<?>>) WovenJar.patches("pzbutter", null);
                check(filtered != null && filtered.equals(List.of(LuaPatches.Call.class)), "WovenJar.patches filtered shadowed holders: " + filtered);
            } finally { ZbScan.original = oldOrig; }
        } finally {
            if (was == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", was);
            SelfTest.load("enabled=true\n");
        }
    }

    static void bakedShadowLiftsAotGuard() throws Exception {
        String wasActive = System.getProperty("pzluajit.active");
        String wasBaked = System.getProperty("pzluajit.bakedCapable");
        try {
            System.setProperty("pzluajit.active", "1");
            System.setProperty("pzluajit.bakedCapable", "1");
            java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("luajit-aot-guard");
            check(LuajitCoord.guardsAot(dir), "empty woven dir still guards AOT");
            java.nio.file.Path input = java.nio.file.Files.write(dir.resolve("game.jar"), new byte[] {1, 2, 3});
            java.nio.file.Path jar = dir.resolve("woven.jar"), list = dir.resolve("woven.txt");
            WovenManifest.write(jar, list, java.util.Map.of("zombie/A", new byte[] {5}), java.util.Map.of(),
                List.of(input), null, input, null, java.util.Map.of(), java.util.Map.of(), Set.of(), false, Set.of(), true);
            check(!LuajitCoord.guardsAot(dir), "luajit-baked woven jar lifts AOT guard");
            System.clearProperty("pzluajit.bakedCapable");
            check(LuajitCoord.guardsAot(dir), "older pz-luajit without bakedCapable still guards AOT");
        } finally {
            if (wasActive == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", wasActive);
            if (wasBaked == null) System.clearProperty("pzluajit.bakedCapable"); else System.setProperty("pzluajit.bakedCapable", wasBaked);
        }
    }

    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
