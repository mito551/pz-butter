package pzbutter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** luaBudgetAuto: rules from luaAdvise, re-tuned, pruned, and the player's edits left alone. Run from SelfTest.main. */
public final class LuaBudgetAutoTest {
    private LuaBudgetAutoTest() {}

    static final String P = "C:\\Steam\\workshop\\content\\108600\\123\\mods\\[B42] Some Mod\\42\\media\\lua\\client\\SM\\Main.lua";
    static final String N = "[b42] some mod/42/media/lua/client/sm/main.lua";
    static final String HEAD = "targetFps=40\n# rule.1=wkt_pointer.lua|3|OnTick\nrule.4=other.lua|2|OnTick\n";

    public static void run() {
        needles();
        every();
        adds();
        sameIsNoChange();
        retunes();
        editedLeftAlone();
        playerRuleCovers();
        commentedDeclines();
        deletedStaysGone();
        skipsVanillaAndOneShot();
        prunes();
        prunesProfilerWrapper();
        files();
    }

    static void needles() {
        assert LuaBudgetAuto.needleOf(P).equals(N) : LuaBudgetAuto.needleOf(P);
        assert LuaBudgetAuto.needleOf("mods/A/media/lua/x.lua").equals("a/media/lua/x.lua");
        assert LuaBudgetAuto.needleOf("media/lua/client/ISUI/ISPanel.lua") == null;
        assert LuaBudgetAuto.needleOf("/home/u/Zomboid/mods/Müll/x.lua") == null;
        assert LuaBudgetAuto.needleOf(null) == null;
    }

    static void every() {
        assert LuaBudgetAuto.everyFor(5.1, 5) == 2;
        assert LuaBudgetAuto.everyFor(10, 5) == 3;
        assert LuaBudgetAuto.everyFor(19.9, 5) == 3;
        assert LuaBudgetAuto.everyFor(20, 5) == 4;
    }

    static LuaBudgetAuto.Change up(String text, int every, Set<String> mem) {
        return LuaBudgetAuto.upsert(text, P, "OnTick", every, "x", mem);
    }

    static void adds() {
        Set<String> mem = new HashSet<>();
        LuaBudgetAuto.Change c = up(HEAD.substring(0, HEAD.length() - 1), 2, mem);   // no newline at the end
        assert c.said().equals("added rule.5=" + N + "|2|OnTick") : c.said();
        assert c.text().startsWith(HEAD) : c.text();
        assert c.text().endsWith(LuaBudgetAuto.PRINT + N + "|2|OnTick\nrule.5=" + N + "|2|OnTick\n") : c.text();
        assert mem.contains(N + "|OnTick");
        // a second handler in another event of the same file: its own rule
        LuaBudgetAuto.Change d = LuaBudgetAuto.upsert(c.text(), P, "OnPlayerUpdate", 3, "x", mem);
        assert d.said().equals("added rule.6=" + N + "|3|OnPlayerUpdate") : d.said();
    }

    static void sameIsNoChange() {
        Set<String> mem = new HashSet<>();
        String t = up(HEAD, 2, mem).text();
        LuaBudgetAuto.Change c = up(t, 2, mem);
        assert c.said() == null && c.text() == t;
    }

    static void retunes() {
        Set<String> mem = new HashSet<>();
        String t = up(HEAD, 2, mem).text();
        LuaBudgetAuto.Change c = up(t, 4, mem);
        assert c.said().startsWith("rule.5 re-tuned to " + N + "|4|OnTick") : c.said();
        assert c.text().contains(LuaBudgetAuto.PRINT + N + "|4|OnTick\nrule.5=" + N + "|4|OnTick") : c.text();
        assert !c.text().contains(N + "|2|OnTick");
    }

    static void editedLeftAlone() {
        Set<String> mem = new HashSet<>();
        String t = up(HEAD, 2, mem).text().replace("rule.5=" + N + "|2|OnTick", "rule.5=" + N + "|6|OnTick|30");
        LuaBudgetAuto.Change c = up(t, 4, mem);
        assert c.said() == null && c.text() == t : c.said();
        // and pruning does not take it either
        assert LuaBudgetAuto.prune(t, Set.of("elsewhere"), mem).said() == null;
    }

    static void playerRuleCovers() {
        Set<String> mem = new HashSet<>();
        LuaBudgetAuto.Change c = up(HEAD + "rule.9=sm/main.lua|3|OnTick,OnPlayerUpdate\n", 2, mem);
        assert c.said() == null : c.said();
        assert mem.isEmpty();
    }

    static void commentedDeclines() {
        Set<String> mem = new HashSet<>();
        String t = up(HEAD, 2, mem).text().replace("rule.5=", "#rule.5=");
        assert up(t, 3, mem).said() == null;
        // a commented rule with only part of the path is an example, not a decline
        assert up(HEAD + "# rule.7=main.lua|2|OnTick\n", 2, new HashSet<>()).said().equals("added rule.8=" + N + "|2|OnTick");
    }

    static void deletedStaysGone() {
        Set<String> mem = new HashSet<>();
        up(HEAD, 2, mem);
        assert up(HEAD, 2, mem).said() == null;
    }

    static void skipsVanillaAndOneShot() {
        Set<String> mem = new HashSet<>();
        assert LuaBudgetAuto.upsert(HEAD, "media/lua/client/A.lua", "OnTick", 2, "x", mem).said() == null;
        assert LuaBudgetAuto.upsert(HEAD, P, "OnGameStart", 2, "x", mem).said() == null;
        assert mem.isEmpty();
    }

    static void prunesProfilerWrapper() {
        Set<String> mem = new HashSet<>();
        String w = "mods/PeePee/42/media/lua/client/analyzer/performanceprofilercore.lua";
        String t = LuaBudgetAuto.upsert(HEAD, w, "OnTick", 2, "x", mem).text();
        LuaBudgetAuto.Change c = LuaBudgetAuto.prune(t, Set.of("peepee"), mem);
        assert c.said() != null && !c.text().contains("performanceprofilercore") : c.text();
    }

    static void prunes() {
        Set<String> mem = new HashSet<>();
        String t = up(HEAD, 2, mem).text();
        String kept = LuaBudgetAuto.upsert(t, "mods/Kept/media/lua/k.lua", "OnTick", 2, "x", mem).text();
        assert LuaBudgetAuto.prune(kept, Set.of(), mem).said() == null;          // mod list unknown: nothing goes
        LuaBudgetAuto.Change c = LuaBudgetAuto.prune(kept, Set.of("kept"), mem);
        assert c.said().equals("removed rule.5: their mod is off or the file is a profiler wrapper") : c.said();
        assert !c.text().contains(N) : c.text();
        assert c.text().startsWith(HEAD) && c.text().contains("rule.6=kept/media/lua/k.lua|2|OnTick") : c.text();
        assert !mem.contains(N + "|OnTick") && mem.contains("kept/media/lua/k.lua|OnTick") : mem;
        // the mod comes back: its rule may be added again
        assert up(c.text(), 2, mem).said() != null;
    }

    static void files() {
        try {
            File dir = Files.createTempDirectory("lbauto").toFile();
            File rules = new File(dir, "LuaBudget.properties"), mem = new File(dir, "state/luabudget-auto.txt");
            LuaTiming.Stat st = new LuaTiming.Stat(P, 88, "OnTick");
            st.ns = 600_000_000L;   // 10 ms/s over 60 s
            st.calls = 3600;
            LuaBudgetAuto.named(List.of(st), 60, 5, rules, mem);
            String text = Files.readString(rules.toPath(), StandardCharsets.ISO_8859_1);
            assert text.startsWith(LuaBudget.DEFAULTS) && text.contains("rule.3=" + N + "|3|OnTick") : text;
            assert Files.readString(mem.toPath()).equals(N + "|OnTick\n");
            // the file still loads as rules
            java.util.Properties p = new java.util.Properties();
            try (java.io.FileInputStream in = new java.io.FileInputStream(rules)) { p.load(in); }
            assert LuaBudget.parse(p.getProperty("rule.3"), 40).every == 3;
            LuaBudgetAuto.prune(rules, mem, List.of("/x/mods/Other"));
            assert !Files.readString(rules.toPath(), StandardCharsets.ISO_8859_1).contains("rule.3=");
            assert Files.readString(mem.toPath()).isEmpty();
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }
}
