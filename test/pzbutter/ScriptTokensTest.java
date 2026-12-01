package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/** scriptParserFast's tokenizer gives the game's tokens: every vanilla script at every nesting level, and random brace soup. */
final class ScriptTokensTest {
    static void run() throws Exception {
        braceSoup();
        vanillaScripts();
        noInlineSplit();
    }

    /** I5ab 2026-11-30: splitting large texts on the loading thread made world load 9.0 % slower (S2, 5 pairs), so
     *  parseTokens stays stock unless scriptParserParallel prepared the tokens ahead. */
    private static void noInlineSplit() {
        String big = "module Base {\n" + "item X { Weight = 1, }\n".repeat(4000) + "}\n";
        check(big.length() >= LoadPatches.STRIP_MIN_CHARS, "input is large: " + big.length());
        boolean was = ScriptComments.guard.on;
        ScriptComments.guard.on = true;
        try {
            check(LoadPatches.onParseTokens(big) == null, "a large text without prepared tokens runs the game's own split");
        } finally {
            ScriptComments.guard.on = was;
        }
    }

    /** Short strings of braces and letters, kept only where the game's loop ends: unbalanced input can make it add "" for ever. */
    private static void braceSoup() {
        Random r = new Random(5);
        int compared = 0;
        for (int run = 0; run < 200_000; run++) {
            StringBuilder b = new StringBuilder();
            for (int n = r.nextInt(14); n > 0; n--) b.append("{}{} ,a\n".charAt(r.nextInt(8)));
            String s = b.toString();
            if (!stockEnds(s)) continue;
            check(ScriptComments.tokens(s).equals(zombie.scripting.ScriptParser.parseTokens(s)), "soup: " + s.replace("\n", "\\n"));
            compared++;
        }
        check(compared > 50_000, "enough inputs the game finishes: " + compared);
    }

    /** The game's loop run with a step limit, to know whether calling it is safe. */
    private static boolean stockEnds(String s) {
        for (int blocks = 0; blocks < 100; blocks++) {
            int depth = 0, open = 0, close = 0, steps = 0;
            if (s.indexOf("}", open + 1) == -1) return true;
            do {
                if (++steps > 100) return false;   // its inner loop can spin too
                open = s.indexOf("{", open + 1);
                close = s.indexOf("}", close + 1);
                if ((close < open && close != -1) || open == -1) { open = close; depth--; }
                else { close = open; depth++; }
            } while (depth > 0);
            s = s.substring(open + 1);
        }
        return false;
    }

    private static void vanillaScripts() throws Exception {
        String game = System.getenv("PZ_GAME") != null ? System.getenv("PZ_GAME")
            : System.getenv("HOME") + "/.steam/steam/steamapps/common/ProjectZomboid";
        Path root = game == null ? null : Paths.get(game, "media", "scripts");
        if (root == null || !Files.isDirectory(root)) { System.out.println("[test] parseTokens vs stock: no game media here, skipped"); return; }
        AtomicInteger files = new AtomicInteger(), lists = new AtomicInteger();
        try (var w = Files.walk(root)) {
            for (Path p : w.filter(x -> x.toString().endsWith(".txt")).toList()) {
                compare(zombie.scripting.ScriptParser.stripComments(Files.readString(p)), 0, lists, p);
                files.incrementAndGet();
            }
        }
        check(files.get() > 100 && lists.get() > files.get(), "compared " + lists + " token lists in " + files + " files");
    }

    private static void compare(String s, int depth, AtomicInteger lists, Path p) {
        ArrayList<String> want = zombie.scripting.ScriptParser.parseTokens(s);
        check(ScriptComments.tokens(s).equals(want), p + " depth " + depth);
        lists.incrementAndGet();
        for (String t : want) {
            int a = t.indexOf('{'), z = t.lastIndexOf('}');
            if (depth < 3 && a >= 0 && z > a) compare(t.substring(a + 1, z), depth + 1, lists, p);
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("ScriptTokensTest: " + what); }
}
