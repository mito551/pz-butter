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
        duplicateLuaBudgetRefused();
        duplicateLuaBudgetSeenLate();
        shippedParse();
        shippedRuleNeedsItsMod();
        intervalUsesGameTime();
        ruleErrorDisablesRule();
        userRuleWins();
        LuaBudget.resetForTest();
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

    static File file(String text) {
        try {
            File f = Files.createTempFile("pzbutter-lb", ".properties").toFile();
            f.deleteOnExit();
            try (FileWriter w = new FileWriter(f)) { w.write(text); }
            return f;
        } catch (IOException e) { throw new RuntimeException(e); }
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
}
