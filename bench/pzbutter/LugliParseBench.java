package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Plan 41 B2: LoadPatches' script strip/tokenize against Lugli's ScriptParse on the 20 largest media/scripts files of
 * the game plus one concatenation of all. Identical-output assert first (stop and report if the sides differ), then
 * median ns/call of 9 measured rounds after 5 warm-up rounds. Lugli's per-call advice and verify machinery is not
 * benched (that favours Lugli); the raw transforms are what the parse row compares. Run: ./bench.sh . lugliparse
 */
public final class LugliParseBench {
    private LugliParseBench() {}

    interface Strip { String run(String s); }
    interface Tokens { Object run(String s); }

    static final Strip PZB_STRIP = LoadPatches::onScriptComments;
    static final Strip LUGLI_STRIP = lugli.fastloading.ScriptParse::doStrip;
    static final Tokens PZB_TOKENS = ScriptComments::tokens;
    static final Tokens LUGLI_TOKENS = lugli.fastloading.ScriptParse::doTokens;

    public static void main(String[] args) throws Exception {
        ScriptComments.guard.on = true; // the bench runs what ships; guards arm in-game via Settings
        List<Path> files;
        try (Stream<Path> walk = Files.walk(Path.of(System.getenv().getOrDefault("PZ_GAME", "/home/mitori/.steam/steam/steamapps/common/ProjectZomboid"), "media", "scripts"))) {
            files = walk.filter(p -> p.toString().endsWith(".txt")).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        }
        files.sort(Comparator.comparingLong((Path p) -> size(p)).reversed());
        files = files.subList(0, Math.min(20, files.size()));
        List<String> texts = new ArrayList<>();
        StringBuilder all = new StringBuilder();
        for (Path p : files) { String t = Files.readString(p); texts.add(t); all.append(t).append('\n'); }
        texts.add(all.toString());

        for (int i = 0; i < texts.size(); i++) {
            String name = i < files.size() ? files.get(i).getFileName().toString() : "concat of all " + files.size();
            String t = texts.get(i);
            String a = PZB_STRIP.run(t), b = LUGLI_STRIP.run(t);
            String in = a != null ? a : b; // tokenizers see the same stripped text on both sides
            if (b == null) { System.out.println(name + ": STRIP returned null from lugli — stopping"); return; }
            if (a == null) { // below PZB's STRIP_MIN_CHARS the part yields to stock in-game: no strip comparison, tokens still fair
                System.out.println(name + " (" + t.length() / 1024 + " KiB): pzb strip yields to stock (<64 KiB) — strip skipped");
            } else if (!a.equals(b)) { System.out.println(name + ": STRIP OUTPUTS DIFFER (pzb " + a.length() + " lugli " + b.length() + ") — stopping"); return; }
            Object ta = PZB_TOKENS.run(in), tb = LUGLI_TOKENS.run(b); // tokenizers run on each side's own strip output
            if (!String.valueOf(ta).equals(String.valueOf(tb))) { System.out.println(name + ": TOKEN OUTPUTS DIFFER — stopping"); return; }
            String line = name + " (" + t.length() / 1024 + " KiB): ";
            if (a != null) { long ps = median(PZB_STRIP, t), ls = median(LUGLI_STRIP, t); line += "strip pzb " + ps + " lugli " + ls + " (" + pct(ls, ps) + "), "; }
            long pt = medianTok(PZB_TOKENS, in), lt = medianTok(LUGLI_TOKENS, b);
            System.out.println(line + "tokens pzb " + pt + " lugli " + lt + " (" + pct(lt, pt) + ")");
        }
    }

    static long size(Path p) { try { return Files.size(p); } catch (Exception e) { return 0; } }

    static long median(Strip s, String t) {
        for (int w = 0; w < 5; w++) s.run(t);
        long[] ns = new long[9];
        for (int m = 0; m < 9; m++) {
            long now = System.nanoTime();
            for (int i = 0; i < 5; i++) s.run(t);
            ns[m] = (System.nanoTime() - now) / 5;
        }
        Arrays.sort(ns);
        return ns[4];
    }

    static long medianTok(Tokens s, String t) {
        for (int w = 0; w < 5; w++) s.run(t);
        long[] ns = new long[9];
        for (int m = 0; m < 9; m++) {
            long now = System.nanoTime();
            for (int i = 0; i < 5; i++) s.run(t);
            ns[m] = (System.nanoTime() - now) / 5;
        }
        Arrays.sort(ns);
        return ns[4];
    }

    static String pct(long l, long p) { return String.format(java.util.Locale.ROOT, "%.3f", (double) l / p); }
}
