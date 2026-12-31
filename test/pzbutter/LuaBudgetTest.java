package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;


/** The merged LuaBudget. Run from SelfTest.main. */
public final class LuaBudgetTest {
    private LuaBudgetTest() {}

    public static void run() {
        luaBudgetParse();
        luaBudgetRetarget();
        duplicateLuaBudgetRefused();
        duplicateLuaBudgetSeenLate();
        shippedParse();
        shippedStride();
        firstUpdateRuns();
        shippedRuleNeedsItsMod();
        intervalUsesGameTime();
        ruleErrorDisablesRule();
        userRuleWins();
        strideRule();
        quietRule();
        quietBesideUserRule();
        serverQuietOnly();
        strideKey();
        shippedRefresh();
        realPathReads();
        driveBudgetTightensThresholdAndSkipsCatchup();
        LuaBudget.resetForTest();
    }

    // 42.23 keeps a chunk's file names in Prototype.origin; the old reflective read of Prototype.filename/file found
    // nothing there, so every rule matched no handler on 42.23 (LBPROBE: 930,846 of 931,015 calls "no rule")
    static void realPathReads() {
        se.krka.kahlua.vm.Prototype p = new se.krka.kahlua.vm.Prototype();
        Protos.name(p, "TrippingZombies.lua", "/m/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua", "PZButter_TrippingZombies");
        String path = LuaBudget.reflectedPath(new se.krka.kahlua.vm.LuaClosure(p, null));
        assert path != null && path.toLowerCase(java.util.Locale.ROOT).contains("trippingzombies/trippingzombies.lua") : path;
        assert LuaBudget.reflectedPath("not a closure") == null;
        LuaBudget.reflectedPath(new se.krka.kahlua.vm.LuaClosure(new se.krka.kahlua.vm.Prototype(), null));   // no origin: answers, never throws
    }

    // init runs inside the mod loader, before the game fills its mod list (every run logged "0 shipped"):
    // the Lua load matches the shipped lines again, without duplicates, and drops them when the mod goes
    static void shippedRefresh() {
        String text = "HotscoNewBody|hnbheadcomponents/naturalzombies.lua|OnZombieUpdate|always:6|note";
        java.util.Set<String> on = java.util.Set.of("HotscoNewBody");
        java.util.Map<String, String> dirs = java.util.Map.of("HotscoNewBody", "HotscoNewBody");
        LuaBudget.loadShippedForTest(text, java.util.Set.of(), java.util.Map.of());
        assert LuaBudget.rules.isEmpty();
        LuaBudget.refreshShipped(on, dirs);
        assert LuaBudget.rules.size() == 1 && LuaBudget.isEnabled() : LuaBudget.rules;
        LuaBudget.refreshShipped(on, dirs);
        assert LuaBudget.rules.size() == 1 : LuaBudget.rules;
        LuaBudget.refreshShipped(java.util.Set.of(), java.util.Map.of());
        assert LuaBudget.rules.isEmpty() && !LuaBudget.isEnabled();
        LuaBudget.resetForTest();
        LuaBudget.refreshShipped(on, dirs);   // init never built a list (luaBudget off): nothing turns on
        assert LuaBudget.rules.isEmpty() && !LuaBudget.isEnabled();
    }

    /** An event object with the field the budget reads its name from. */
    public static final class Event {
        public final String name;
        Event(String name) { this.name = name; }
    }

    /** A running budget on this thread: these shipped rules, on, inside one frame and one event. */
    static void arm(String shipped, java.util.Set<String> mods) {
        java.util.Map<String, String> dirs = new java.util.HashMap<>();
        for (String m : mods) dirs.put(m, m);
        arm(shipped, mods, dirs);
    }

    static void arm(String shipped, java.util.Set<String> mods, java.util.Map<String, String> dirs) {
        LuaBudget.loadShippedForTest(shipped, mods, dirs);
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        LuaBudget.frameStart();
        LuaBudget.eventEnter(new Event("OnTick"));
    }

    static final String SHIPPED = "WindSway|/media/lua/client/WS.lua|OnTick|100|sway once every 100 ms of game time\n"
        + "Other|/media/lua/client/O.lua|OnTick,OnZombieUpdate|0|frame pressure only\n"
        + "Broken|only three fields|OnTick\n";

    // two good lines and one with three fields: two rules, one error naming line 3
    static void shippedParse() {
        LuaBudget.Shipped s = LuaBudget.parseShipped(SHIPPED, java.util.Set.of("WindSway", "Other"),
                java.util.Map.of("WindSway", "WindSway", "Other", "Other"));
        assert s.rules().size() == 2 : "rules: " + s.rules().size();
        assert s.errors().size() == 1 && s.errors().get(0).contains("line 3") : "errors: " + s.errors();
        LuaBudget.Rule r = s.rules().get(0);
        assert r.modId.equals("WindSway") && r.intervalMs == 100 && r.needle.contains("ws.lua");
        assert s.rules().get(1).intervalMs == 0 && s.rules().get(1).allows("OnZombieUpdate");
    }

    // a shipped rule only exists for its own active mod, and only matches paths under that mod
    static void shippedRuleNeedsItsMod() {
        assert LuaBudget.parseShipped(SHIPPED, java.util.Set.of("Other"), java.util.Map.of("Other", "Other")).rules().size() == 1;
        assert LuaBudget.parseShipped(SHIPPED, java.util.Set.of()).rules().isEmpty();
        // a handler path carries the mod's folder, not its id, so the rule must bind to the folder
        LuaBudget.Shipped d = LuaBudget.parseShipped(SHIPPED, java.util.Set.of("WindSway"), java.util.Map.of("WindSway", "WindSway-42"));
        assert d.rules().size() == 1 && d.rules().get(0).modDir.equals("WindSway-42") : "folder binding: " + d.rules();
        // an active mod the filesystem cannot locate gets a line, not a rule that can never match
        LuaBudget.Shipped noDir = LuaBudget.parseShipped(SHIPPED, java.util.Set.of("WindSway"), java.util.Map.of());
        assert noDir.rules().isEmpty() && !noDir.errors().isEmpty() : "no folder must be reported";

        arm(SHIPPED, java.util.Set.of("WindSway"));
        long[] t = {0};
        LuaBudget.clock = () -> t[0];
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/home/me/Zomboid/mods/WindSway/42/media/lua/client/WS.lua";
            Object a = new Object();
            assert !LuaBudget.shouldSkip(a, new Object[0]) : "first call must run";
            t[0] = 50;
            assert LuaBudget.shouldSkip(a, new Object[0]) : "second call inside 100 ms must skip";

            LuaBudget.pathOf = o -> "/home/me/Zomboid/mods/Other/42/media/lua/client/WS.lua";
            t[0] = 200;
            Object b = new Object();
            assert !LuaBudget.shouldSkip(b, new Object[0]) : "the other mod's file must not match";
            t[0] = 210;
            assert !LuaBudget.shouldSkip(b, new Object[0]) : "and it stays unmatched";
        } finally { LuaBudget.pathOf = wasPath; }
    }

    // an interval rule measures game time, not frames: it runs, skips, runs again, then stays put while time stands still
    static void intervalUsesGameTime() {
        arm(SHIPPED, java.util.Set.of("WindSway"));
        long[] t = {0};
        LuaBudget.clock = () -> t[0];
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/mods/WindSway/42/media/lua/client/WS.lua";
            Object h = new Object();
            assert !LuaBudget.shouldSkip(h, new Object[0]) : "at 0 ms the first call runs";
            t[0] = 50;
            assert LuaBudget.shouldSkip(h, new Object[0]) : "at 50 ms it skips";
            t[0] = 120;
            assert !LuaBudget.shouldSkip(h, new Object[0]) : "at 120 ms it runs again";
            for (int i = 0; i < 10; i++) assert LuaBudget.shouldSkip(h, new Object[0]) : "frozen clock, call " + i + " must skip";
        } finally { LuaBudget.pathOf = wasPath; }
    }

    // a throw from the decision itself turns that one rule off; the handler then runs every time
    static void ruleErrorDisablesRule() {
        arm(SHIPPED, java.util.Set.of("WindSway"));
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/mods/WindSway/42/media/lua/client/WS.lua";
            LuaBudget.clock = () -> { throw new IllegalStateException("boom"); };
            Object h = new Object();
            assert !LuaBudget.shouldSkip(h, new Object[0]) : "the throwing call runs";
            long[] t = {0};
            LuaBudget.clock = () -> t[0];
            for (int i = 0; i < 10; i++) assert !LuaBudget.shouldSkip(h, new Object[0]) : "call " + i + " must run after the rule went off";
        } finally { LuaBudget.pathOf = wasPath; }
    }

    // a handler matched by both gets the user rule's behaviour (frames, here with no pressure: always run)
    static void userRuleWins() {
        LuaBudget.resetForTest();
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(LuaBudget.parse("/ws.lua|3|OnTick", 40)));
        LuaBudget.shippedText = SHIPPED;
        LuaBudget.shippedLoaded = true;
        LuaBudget.shippedRules = LuaBudget.parseShipped(SHIPPED, java.util.Set.of("WindSway"), java.util.Map.of("WindSway", "WindSway"));
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        LuaBudget.frameStart();
        LuaBudget.eventEnter(new Event("OnTick"));
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/mods/WindSway/42/media/lua/client/WS.lua";
            Object h = new Object();
            assert !LuaBudget.shouldSkip(h, new Object[0]) : "the user rule has no pressure, so the call runs";
            assert !LuaBudget.shouldSkip(h, new Object[0]) : "and keeps running";
        } finally { LuaBudget.pathOf = wasPath; }
    }

    // `always:N` in a shipped line is a per-zombie stride; bad N and non-entity events are errors, a numeric line is unchanged
    static void shippedStride() {
        java.util.Set<String> on = java.util.Set.of("HotscoNewBody");
        java.util.Map<String, String> dirs = java.util.Map.of("HotscoNewBody", "HotscoNewBody");
        LuaBudget.Shipped s = LuaBudget.parseShipped("HotscoNewBody|hnbheadcomponents/naturalzombies.lua|OnZombieUpdate|always:6|note", on, dirs);
        assert s.errors().isEmpty() && s.rules().size() == 1 : s.errors();
        LuaBudget.Rule r = s.rules().get(0);
        assert r.every == 6 && r.always && r.over && r.stride && r.intervalMs == 0 && r.modId.equals("HotscoNewBody");
        for (String bad : new String[] { "always:1", "always:61", "always:x" })
            assert LuaBudget.parseShipped("HotscoNewBody|a.lua|OnZombieUpdate|" + bad + "|n", on, dirs).errors().size() == 1 : bad;
        LuaBudget.Shipped t = LuaBudget.parseShipped("HotscoNewBody|a.lua|OnTick|always:6|n", on, dirs);
        assert t.rules().isEmpty() && t.errors().get(0).contains("always needs entity events") : t.errors();
        assert LuaBudget.parseShipped("HotscoNewBody|a.lua|OnTick|100|n", on, dirs).rules().get(0).intervalMs == 100;
    }

    // a fresh zombie's first stride call always runs, whatever its hash slot; the next 5 follow the slot
    static void firstUpdateRuns() {
        LuaBudget.resetForTest();
        for (int k = 0; k < 24; k++) {
            LuaBudget.Rule r = new LuaBudget.Rule("x.lua", 6, new String[] { "OnZombieUpdate" }, 40, null, 0);
            r.always = r.over = r.stride = true;
            LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(r));
            LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
            LuaBudget.enabled = true; LuaBudget.oldModChecked = true;
            LuaBudget.frameStart();
            LuaBudget.eventEnter(new Event("OnZombieUpdate"));
            var wasPath = LuaBudget.pathOf;
            try {
                LuaBudget.pathOf = o -> "/mods/M/x.lua";
                Object[] a = { new Object() };
                Object fn = new Object();
                assert !LuaBudget.shouldSkip(fn, a) : "first update runs";
            } finally { LuaBudget.pathOf = wasPath; LuaBudget.resetForTest(); }
        }
    }

    // zombieStride: an "always" rule runs a zombie's handler once in N of its own updates, a hot zombie every time
    static void strideRule() {
        LuaBudget.Rule r = LuaBudget.parse("trippingzombies.lua|6|OnZombieUpdate|always", 40);
        assert r.always && r.over && r.every == 6;
        try { LuaBudget.parse("x.lua|6|OnTick|always", 40); throw new AssertionError("always on a non-entity event accepted"); }
        catch (IllegalArgumentException expected) { }
        LuaBudget.resetForTest();
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(r));
        LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        LuaBudget.frameStart();
        LuaBudget.eventEnter(new Event("OnZombieUpdate"));
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/mods/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua";
            Object z = new Object(), other = new Object();
            Object[] a = { z }, b = { other };
            Object fn = new Object();   // one closure, one zombie: 60 updates, 10 runs
            int ran = 0;
            for (int i = 0; i < 60; i++) if (!LuaBudget.shouldSkip(fn, a)) ran++;
            assert ran == 10 || ran == 11 : "once in 6 (+ the first update): " + ran;
            LuaBudget.zombieHot(z, true);
            for (int i = 0; i < 12; i++) assert !LuaBudget.shouldSkip(fn, a) : "a hot zombie runs every update";
            LuaBudget.zombieHot(z, false);
            ran = 0;
            for (int i = 0; i < 60; i++) if (!LuaBudget.shouldSkip(fn, a)) ran++;
            assert ran == 10 : "back to the stride: " + ran;
            assert !LuaBudget.shouldSkip(fn, new Object[0]) : "no entity: runs";
            ran = 0;
            for (int i = 0; i < 60; i++) if (!LuaBudget.shouldSkip(fn, b)) ran++;
            assert ran == 10 || ran == 11 : "each zombie has its own count: " + ran;
            LuaBudget.zombieHot(null, true);   // never throws
            LuaBudget.pathOf = o -> "/mods/Other/x.lua";
            for (int i = 0; i < 12; i++) assert !LuaBudget.shouldSkip(new Object(), a) : "another file is left alone";
        } finally { LuaBudget.pathOf = wasPath; LuaBudget.resetForTest(); }
    }

    // TZ-4: a user rule on the same file (the auto-written OnZombieUpdate one) must not switch the collide quiet skip off
    static void quietBesideUserRule() {
        LuaBudget.resetForTest();
        LuaBudget.Rule u = LuaBudget.parse("pzbutter_trippingzombies/42/media/lua/server/trippingzombies/trippingzombies.lua|3|OnZombieUpdate", 40);
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(u));
        LuaBudget.quietRule = new LuaBudget.Rule("trippingzombies.lua", 6, new String[] { "OnCharacterCollide" }, 40, null, 0);
        LuaBudget.quietRule.always = LuaBudget.quietRule.over = true;
        LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        LuaBudget.frameStart();
        LuaBudget.eventEnter(new Event("OnCharacterCollide"));
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/Zomboid/mods/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua";
            Object z = new Object(), other = new Object(), fn = new Object();
            Object[] a = { z, other };
            assert !LuaBudget.shouldSkip(fn, a) : "not quiet: runs";
            LuaBudget.zombieQuiet(z, 3);
            assert LuaBudget.shouldSkip(fn, a) : "quiet beside a user rule: skipped";
        } finally { LuaBudget.pathOf = wasPath; LuaBudget.eventExit(); LuaBudget.resetForTest(); }
    }

    // a dedicated server has no frame loop: its own tick drives the collide quiet skip, and nothing else applies there
    static void serverQuietOnly() {
        LuaBudget.Rule r = new LuaBudget.Rule("trippingzombies.lua", 6, new String[] { "OnZombieUpdate", "OnCharacterCollide" }, 40, null, 0);
        r.always = r.over = r.stride = true;
        LuaBudget.resetForTest();
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(r));
        LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/mods/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua";
            Object z = new Object(), fn = new Object();
            Object[] a = { z, new Object() };
            LuaBudget.serverTick();
            LuaBudget.eventEnter(new Event("OnCharacterCollide"));
            LuaBudget.zombieQuiet(z, 2);
            assert LuaBudget.shouldSkip(fn, a) : "server: quiet collider skipped";
            LuaBudget.serverTick(); LuaBudget.serverTick();
            assert !LuaBudget.shouldSkip(fn, a) : "server: runs again after 2 server ticks";
            LuaBudget.eventExit();
            LuaBudget.eventEnter(new Event("OnZombieUpdate"));
            for (int i = 0; i < 12; i++) assert !LuaBudget.shouldSkip(fn, a) : "server: the stride and other rules stay off";
        } finally { LuaBudget.pathOf = wasPath; LuaBudget.eventExit(); LuaBudget.resetForTest(); }
    }

    // TZ-4: while Lua says a collider is quiet, its OnCharacterCollide call is skipped, then it runs again
    static void quietRule() {
        LuaBudget.Rule r = new LuaBudget.Rule("trippingzombies.lua", 6, new String[] { "OnZombieUpdate", "OnCharacterCollide" }, 40, null, 0);
        r.always = r.over = r.stride = true;
        LuaBudget.resetForTest();
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(r));
        LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        LuaBudget.frameStart();
        LuaBudget.eventEnter(new Event("OnCharacterCollide"));
        var wasPath = LuaBudget.pathOf;
        try {
            LuaBudget.pathOf = o -> "/mods/PZButter_TrippingZombies/42/media/lua/server/TrippingZombies/TrippingZombies.lua";
            Object z = new Object(), other = new Object(), fn = new Object(), player = new Object();
            Object[] a = { z, other }, b = { other, z }, p = { player, z };
            assert !LuaBudget.shouldSkip(fn, a) : "not quiet: runs";
            LuaBudget.zombieQuiet(z, 3);
            assert LuaBudget.shouldSkip(fn, a) : "quiet: skipped";
            assert !LuaBudget.shouldSkip(fn, b) : "only the collider is quiet";
            assert !LuaBudget.shouldSkip(fn, p) : "a player collider is never skipped";
            LuaBudget.frameStart(); LuaBudget.frameStart();
            assert LuaBudget.shouldSkip(fn, a) : "2 frames on: still quiet";
            LuaBudget.frameStart();
            assert !LuaBudget.shouldSkip(fn, a) : "3 frames on: runs again";
            LuaBudget.zombieQuiet(z, 0.9);   // rounds down: never late
            assert !LuaBudget.shouldSkip(fn, a) : "under one frame: no skip";
            LuaBudget.zombieQuiet(null, 5);  // never throws
            assert !LuaBudget.shouldSkip(fn, new Object[0]) : "no entity: runs";
        } finally { LuaBudget.pathOf = wasPath; LuaBudget.resetForTest(); }
    }

    // the key adds the rule; without it (and with no other rule) the budget stays idle
    static void strideKey() {
        String was = LuaBudget.oldMod;
        try {
            LuaBudget.oldMod = "luabudget.NoSuchClass";
            Settings.load(file("enabled=true\nluaBudget=true\nzombieStride=true\n"));
            LuaBudget.resetForTest();
            LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
            LuaBudget.init(file("targetFps=40\n"));
            assert LuaBudget.isEnabled() && LuaBudget.rules.size() == 1 && LuaBudget.rules.get(0).always && LuaBudget.rules.get(0).stride : "stride on: one always rule that strides";
            Settings.load(file("enabled=true\nluaBudget=true\nzombieStride=false\n"));
            LuaBudget.resetForTest();
            LuaBudget.shippedText = ""; LuaBudget.shippedLoaded = true; LuaBudget.shippedRules = LuaBudget.parseShipped("", java.util.Set.of());
            LuaBudget.init(file("targetFps=40\n"));
            assert LuaBudget.isEnabled() && LuaBudget.rules.size() == 1 && LuaBudget.rules.get(0).always && !LuaBudget.rules.get(0).stride : "stride off: the collide quiet rule only";
        } finally { LuaBudget.oldMod = was; LuaBudget.resetForTest(); }
    }

    static File file(String text) {
        try {
            File f = Files.createTempFile("pzbutter-lb", ".properties").toFile();
            f.deleteOnExit();
            try (FileWriter w = new FileWriter(f)) { w.write(text); }
            return f;
        } catch (IOException e) { throw new RuntimeException(e); }
    }

    // luaBudgetFps: retarget moves the rules that follow targetFps, not the one with an fps of its own, nor the always rule
    static void luaBudgetRetarget() {
        LuaBudget.Rule a = LuaBudget.parse("a.lua|3|OnTick", 40), own = LuaBudget.parse("b.lua|3|OnTick|60", 40), al = LuaBudget.parse("c.lua|6|OnZombieUpdate|always", 40);
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(a, own, al));
        LuaBudget.retarget(100);
        if (Math.abs(a.budgetMs - 10.0) > 1e-9) throw new AssertionError("a follows the new target: " + a.budgetMs);
        if (Math.abs(own.budgetMs - 1000.0 / 60) > 1e-9) throw new AssertionError("own fps kept: " + own.budgetMs);
        LuaBudget.rules = new java.util.ArrayList<>();
    }

    // LuaBudget's rule syntax, unchanged by the merge
    static void luaBudgetParse() {
        LuaBudget.Rule r = LuaBudget.parse("Mods/WKT/wkt_pointer.lua|3|OnTick", 40);
        assert r.needle.equals("mods/wkt/wkt_pointer.lua") && r.every == 3 && r.allows("OnTick") && !r.allows("OnSave");
        assert Math.abs(r.budgetMs - 25.0) < 1e-9;
        try { LuaBudget.parse("x.lua|1|OnTick", 40); throw new AssertionError("every 1 accepted"); }
        catch (IllegalArgumentException expected) { }
        try { LuaBudget.parse("x.lua|3|OnGameStart", 40); throw new AssertionError("one-shot event accepted"); }
        catch (IllegalArgumentException expected) { }
    }

    // the old LuaBudget's class is on the class path (the test stub): the merged copy does not start
    static void duplicateLuaBudgetRefused() {
        assert Main.classPresent("pzbutter.SelfTest") && !Main.classPresent("luabudget.NoSuchClass");
        assert Main.classPresent("luabudget.Budget");
        Settings.load(file("enabled=true\n"));
        LuaBudget.init(file("targetFps=40\nrule.1=x.lua|3|OnTick\n"));
        assert !LuaBudget.isEnabled();
    }

    // ZombieBuddy adds the old mod's jar after pz-butter's init (seen in game): the first skip decision checks again
    static void duplicateLuaBudgetSeenLate() {
        Settings.load(file("enabled=true\n"));
        String was = LuaBudget.oldMod;
        try {
            LuaBudget.oldMod = "luabudget.NoSuchClass";
            LuaBudget.init(file("targetFps=40\nrule.1=x.lua|3|OnTick\n"));
            assert LuaBudget.isEnabled();
            LuaBudget.oldMod = was;
            assert !LuaBudget.shouldSkip(new Object(), new Object[0]);
            assert !LuaBudget.isEnabled();
        } finally { LuaBudget.oldMod = was; }
    }

    // Task 2.3b (luaDriveBudget): driving pressure tightens budget by 25%, and FixedTick catch-up skips active OnTick/OnZombieUpdate rules
    static void driveBudgetTightensThresholdAndSkipsCatchup() {
        assert Math.abs(LuaBudget.effectiveBudgetMs(25.0, false) - 25.0) < 1e-9;
        assert Math.abs(LuaBudget.effectiveBudgetMs(25.0, true) - 18.75) < 1e-9;

        LuaBudget.resetForTest();
        LuaBudget.Rule tickRule = LuaBudget.parse("/drive_mod.lua|2|OnTick", 40);
        tickRule.over = true;
        LuaBudget.Rule zRule = LuaBudget.parse("/drive_z.lua|6|OnZombieUpdate|always", 40);
        LuaBudget.rules = new java.util.ArrayList<>(java.util.List.of(tickRule, zRule));
        LuaBudget.enabled = true;
        LuaBudget.oldModChecked = true;
        LuaBudget.driveBudget = true;

        var wasPath = LuaBudget.pathOf;
        try {
            Object tickFn = new Object(), zFn = new Object();
            LuaBudget.pathOf = o -> o == tickFn ? "/mods/M/drive_mod.lua" : "/mods/M/drive_z.lua";

            // Normal pass (not catch-up): first OnTick runs
            LuaBudget.catchupProbe = () -> false;
            LuaBudget.frameStart();
            LuaBudget.eventEnter(new Event("OnTick"));
            assert !LuaBudget.shouldSkip(tickFn, new Object[0]) : "normal frame runs first OnTick";
            LuaBudget.eventExit();

            // Catch-up pass (FixedTick behind): active OnTick rule skips even if frame delta >= every
            LuaBudget.catchupProbe = () -> true;
            LuaBudget.frameStart();
            LuaBudget.frameStart();
            LuaBudget.eventEnter(new Event("OnTick"));
            assert LuaBudget.shouldSkip(tickFn, new Object[0]) : "FixedTick catch-up skips active OnTick rule";
            LuaBudget.eventExit();

            // Catch-up pass on OnZombieUpdate: new entity's first update still runs (even if zombieQuiet ran first), subsequent skips, hot always runs
            Object z1 = new Object(), zQuietFirst = new Object(), zHot = new Object();
            LuaBudget.eventEnter(new Event("OnZombieUpdate"));
            assert !LuaBudget.shouldSkip(zFn, new Object[] { z1 }) : "first update of zombie still runs during catch-up";
            assert LuaBudget.shouldSkip(zFn, new Object[] { z1 }) : "repeat update of zombie skips during catch-up";
            LuaBudget.zombieQuiet(zQuietFirst, 5);
            assert !LuaBudget.shouldSkip(zFn, new Object[] { zQuietFirst }) : "first OnZombieUpdate still runs when zombieQuiet populated cell first";
            assert LuaBudget.shouldSkip(zFn, new Object[] { zQuietFirst }) : "second OnZombieUpdate skips after first ran";
            LuaBudget.zombieHot(zHot, true);
            assert !LuaBudget.shouldSkip(zFn, new Object[] { zHot }) : "hot zombie runs on first update";
            assert !LuaBudget.shouldSkip(zFn, new Object[] { zHot }) : "hot zombie still runs during catch-up";
            LuaBudget.eventExit();
        } finally {
            LuaBudget.pathOf = wasPath;
            LuaBudget.resetForTest();
        }
    }
}
