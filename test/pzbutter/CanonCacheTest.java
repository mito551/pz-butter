package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

/** bootCanonCache: what one boot writes the next one reads, whatever the paths hold; the file keeps its form, and a damaged one counts as empty. */
final class CanonCacheTest {
    static void run() throws Exception {
        Path dir = Files.createTempDirectory("canoncache"), f = dir.resolve("canon.tsv");
        try {
            roundTrip(f);
            otherFormsOfTheFile(f);
        } finally {
            CanonCache.reset();
            Files.deleteIfExists(f);
            Files.delete(dir);
        }
        System.out.println("CanonCacheTest ok");
    }

    private static String path(Random r) {
        StringBuilder b = new StringBuilder("/no-such-folder");   // absent, so its time is 0 on both boots
        for (int i = 1 + r.nextInt(6); i > 0; i--) {
            b.append('/');
            for (int k = 1 + r.nextInt(30); k > 0; k--) switch (r.nextInt(12)) {
                case 0 -> b.append(' ');
                case 1 -> b.append('\u00e9');
                case 2 -> b.append('\u6f22');
                case 3 -> b.appendCodePoint(0x1F9C8);
                default -> b.append((char) ('a' + r.nextInt(26)));
            }
        }
        return b.toString();
    }

    private static void roundTrip(Path f) throws Exception {
        long seed = System.nanoTime();
        Random r = new Random(seed);
        CanonCache.reset();
        CanonCache.load(f);
        var want = new TreeMap<String, CanonCache.Hit>();
        for (int i = 0; i < 4000; i++) {   // well over the writer's 64 KB buffer
            String abs = path(r), canon = path(r);
            CanonCache.Hit h = new CanonCache.Hit(canon, "file:" + canon, "file:" + canon.toLowerCase(java.util.Locale.ROOT));
            CanonCache.record(abs, h.canon(), h.canonUri(), h.lowerUri());
            want.put(abs, h);
        }
        CanonCache.record("/tab\there", "/x", "file:/x", "file:/x");   // cannot be written as one line: left out
        check(CanonCache.save(f), "written");
        List<String> lines = Files.readAllLines(f);
        check(lines.get(0).equals("canon\t1") && lines.size() == want.size() + 1, "a header and a line each: " + lines.size());
        int n = 1;
        for (var e : want.entrySet()) {   // in order, in the form older versions wrote
            String line = lines.get(n++), head = String.join("\t", "P", e.getKey(), e.getValue().canon(), e.getValue().canonUri(), e.getValue().lowerUri()) + "\t";
            check(line.startsWith(head) && Long.parseLong(line.substring(head.length())) == CanonCache.stamp(e.getValue().canon()), "seed " + seed + " line " + n + ": " + line);
        }
        CanonCache.reset();
        CanonCache.load(f);
        for (var e : want.entrySet()) check(e.getValue().equals(CanonCache.hit(e.getKey())), "seed " + seed + ": " + e.getKey() + " gives " + CanonCache.hit(e.getKey()));
        check(CanonCache.hit("/never/asked") == null, "an unknown path");
        check(!CanonCache.save(f), "nothing new: not written again");
    }

    private static void otherFormsOfTheFile(Path f) throws Exception {
        long stamp = CanonCache.stamp("/no-such-folder/b");
        String good = "P\t/no-such-folder/a\t/no-such-folder/b\tfile:/b\tfile:/b\t" + stamp;
        check(reads(f, "canon\t1\n" + good + "\n"), "the usual form");
        check(reads(f, "canon\t1\r\n" + good + "\r\n"), "Windows line ends");
        check(reads(f, "canon\t1\n" + good), "no line end at the end");
        check(!reads(f, "canon\t2\n" + good + "\n"), "another format version");
        check(!reads(f, "canon\t10\n" + good + "\n"), "a version that only starts the same");
        check(!reads(f, "canon\t1\n" + good.replace("" + stamp, "" + (stamp + 1)) + "\n"), "another time stamp: the folder has changed");
        for (String bad : List.of("P\ttoo\tfew", good + "\textra", good + "x", "Q" + good.substring(1), ""))
            check(!reads(f, "canon\t1\n" + good + "\n" + bad + "\n"), "one damaged line empties the cache: " + bad);
        check(!reads(f, "") && !reads(f, "\n"), "an empty file");
    }

    private static boolean reads(Path f, String text) throws Exception {
        Files.writeString(f, text);
        CanonCache.reset();
        CanonCache.load(f);
        return CanonCache.hit("/no-such-folder/a") != null;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("canonCache: " + what); }
}
