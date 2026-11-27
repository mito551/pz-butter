package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** scriptParserFast beat: prepared results equal doing it on the spot, are handed out once and only for the same text. */
final class ScriptPrepTest {
    static void run() throws Exception {
        Path dir = Files.createTempDirectory("pzbprep");
        var paths = new ArrayList<Path>();
        var texts = new ArrayList<String>();
        for (int i = 0; i < 40; i++) {
            Path p = dir.resolve("s" + i + ".txt");
            Files.writeString(p, "module M" + i + " {\r\n /* note { */ item A { n = " + i + ", }\r\n item B { } }");   // CRLF, no last newline
            paths.add(p);
            texts.add("module M" + i + " {\n /* note { */ item A { n = " + i + ", }\n item B { } }\n");
        }
        paths.add(dir.resolve("missing.txt"));
        try {
            check(ScriptPrep.read(paths.get(0)).equals(texts.get(0)), "the game's line joining");
            check(ScriptPrep.takeStripped(texts.get(0)) == null, "nothing before a start");
            check(ScriptPrep.begin(paths, 3).awaitTermination(10, TimeUnit.SECONDS), "finishes");
            for (String text : texts) {
                String s = ScriptPrep.takeStripped(text);
                check(s != null && s.equals(ScriptComments.strip(text)), "stripped as on the spot");
                check(ScriptComments.tokens(s).equals(ScriptPrep.takeTokens(s)), "tokens as on the spot");
                check(ScriptPrep.takeStripped(text) == null && ScriptPrep.takeTokens(s) == null, "once: the caller owns the list");
            }
            check(ScriptPrep.takeStripped("other text") == null, "only the same text");
            ScriptPrep.begin(paths, 2).awaitTermination(10, TimeUnit.SECONDS);
            ScriptPrep.stop();
            check(ScriptPrep.takeStripped(texts.get(1)) == null, "stopped: nothing is kept");
        } finally {
            ScriptPrep.stop();
            for (Path p : paths) Files.deleteIfExists(p);
            Files.delete(dir);
        }
        boolean was = ScriptPrep.guard.on;
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = ScriptPrep.rewrite(FastTest.bytes(ScriptPrep.MANAGER + ".class"), l);
        check(out != null && FastTransform.verifyError(out, l) == null, "verifies");
        check(ScriptPrep.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        ScriptPrep.guard.on = was;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("ScriptPrepTest: " + what); }
}
