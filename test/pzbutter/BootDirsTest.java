package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Plan 30 Task 3: the per-boot folder table answers like the OS, or says "take stock". */
final class BootDirsTest {
    private BootDirsTest() {}

    static void run() throws Exception {
        listParity();
        uriParity();
        caseRules();
        oddNamesFallback();
        linksFallback();
        unfinishedRootIsStock();
        notUnderRootIsStock();
        verifyCountsDiffer();
        endDrops();
        caseCollisionTaintsRoot();
        oddNameBesideListedFolderIsStock();
        uriKeepsTheUncPrefix();
        endLogsOnce();
    }

    /** Ending twice (the menu, then the world) logs the counts once: the second end has no table and no answers. */
    static void endLogsOnce() throws Exception {
        File base = tree(base());
        begin(base, File.separatorChar);
        BootDirs.list(new File(base, "Mods/A/media"));
        var old = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(buf, true));
        try { BootDirs.end("menu"); BootDirs.end("world"); } finally { System.setOut(old); BootDirs.guard.on = false; BootDirs.sep = File.separatorChar; BootDirs.holdWalk = null; }
        String out = buf.toString();
        assert out.contains("(menu)") && !out.contains("(world)") : out;
    }

    /** Wine shows two names that differ only in case (a mod built on Linux): the table cannot tell them apart, so the root is stock. */
    static void caseCollisionTaintsRoot() throws Exception {
        File base = tree(base());
        new File(base, "Mods/A/media/Lua").mkdirs();   // beside media/lua
        Files.writeString(new File(base, "Mods/B/mod.INFO").toPath(), "x");   // beside mod.info
        begin(base, '\\');
        try {
            assert BootDirs.isDir(new File(base, "Mods/A/media/lua").getAbsolutePath().toLowerCase()) == -1 : "folder collision";
            assert BootDirs.list(new File(base, "Mods/A/media")) == null;
            assert BootDirs.isDir(new File(base, "Mods/B/mod.info").getAbsolutePath().toLowerCase()) == -1 : "file collision";
            assert BootDirs.isDir(new File(base, "Mods/C/media/lua").getAbsolutePath().toLowerCase()) == 1 : "a clean root still answers";
        } finally { finish(); }
    }

    /** Windows strips a trailing dot or space and resolves ".": the table must not call such a name "not there". */
    static void oddNameBesideListedFolderIsStock() throws Exception {
        File base = tree(base());
        begin(base, '\\');
        try {
            String dir = new File(base, "Mods/A/media").getAbsolutePath().toLowerCase();
            assert BootDirs.isDir(dir + "/lua") == 1;
            assert BootDirs.isDir(dir + "/lua.") == -1 && BootDirs.isDir(dir + "/lua ") == -1 && BootDirs.isDir(dir + "/.") == -1 : "odd names take stock";
        } finally { finish(); }
    }

    /** File.toURI prefixes "//" when the slashified path starts with "//" (a UNC path). */
    static void uriKeepsTheUncPrefix() throws Exception {
        assert BootDirs.uriString("//srv/share/dir", 1).equals(new java.net.URI("file", null, "////srv/share/dir/", null).toString());
        assert BootDirs.uriString("/tmp/x y", 0).equals(new java.net.URI("file", null, "/tmp/x y", null).toString());
    }

    /** Three mod roots under a fresh temp dir: media/lua/{client,server}, media/maps/x, mod.info. */
    static File tree(File base) throws Exception {
        for (String r : new String[] {"A", "B", "C"}) {
            File root = new File(base, "Mods/" + r);
            for (String d : new String[] {"media/lua/client", "media/lua/server", "media/maps/x"}) new File(root, d).mkdirs();
            for (String f : new String[] {"mod.info", "media/lua/client/one.lua", "media/lua/client/two.lua", "media/lua/server/srv.lua", "media/maps/x/map.info"})
                Files.writeString(new File(root, f).toPath(), r);
        }
        return base;
    }

    static File base() throws Exception { return Files.createTempDirectory("pzbd").toFile(); }

    static List<File> roots(File base) { return List.of(new File(base, "Mods/A"), new File(base, "Mods/B"), new File(base, "Mods/C")); }

    static List<File> all(File dir) {
        List<File> out = new ArrayList<>();
        out.add(dir);
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) out.addAll(k.isDirectory() ? all(k) : List.of(k));
        return out;
    }

    static void begin(File base, char sep) throws Exception {
        BootDirs.guard.on = true;
        BootDirs.sep = sep;
        BootDirs.start(roots(base), 2);
        assert BootDirs.awaitAll(5000);
    }

    static void finish() { BootDirs.end("test"); BootDirs.guard.on = false; BootDirs.sep = File.separatorChar; BootDirs.holdWalk = null; }

    static void listParity() throws Exception {
        File base = tree(base());
        begin(base, File.separatorChar);
        try {
            int n = 0;
            for (File f : all(new File(base, "Mods"))) if (f.isDirectory() && BootDirs.under(f)) {
                assert Arrays.equals(BootDirs.list(f), f.list()) : f;
                n++;
            }
            assert n >= 3 * 6 : n;
            assert BootDirs.list(new File(base, "Mods")) == null;   // above every root
        } finally { finish(); }
    }

    static void uriParity() throws Exception {
        File base = tree(base());
        begin(base, File.separatorChar);
        try {
            int hit = 0;
            for (File f : all(new File(base, "Mods"))) {
                if (!BootDirs.under(f)) continue;
                for (String p : new String[] {f.getAbsolutePath(), f.getAbsolutePath().toLowerCase()}) {
                    String u = BootDirs.uri(p);
                    if (u == null) continue;
                    assert u.equals(new File(p).toURI().toString()) : p + " " + u;
                    hit++;
                }
            }
            assert hit >= 3 * 10 : hit;
        } finally { finish(); }
    }

    static void caseRules() throws Exception {
        File base = tree(base());
        String lower = new File(base, "Mods/A/media/lua").getAbsolutePath().toLowerCase().replace("/mods/a/media/lua", "/mods/a/media/lua");
        String exact = new File(base, "Mods/A/media/lua").getAbsolutePath();
        assert !lower.equals(exact);
        begin(base, '\\');
        try {
            assert BootDirs.isDir(lower) == 1 : "Windows rules: a lowercased query hits";
            assert BootDirs.list(new File(lower)) != null;
        } finally { finish(); }
        begin(base, '/');
        try {
            assert BootDirs.isDir(lower) == -1 && BootDirs.list(new File(lower)) == null : "native rules: no exact entry takes stock";
            assert BootDirs.isDir(exact) == 1;
        } finally { finish(); }
    }

    static void oddNamesFallback() throws Exception {
        File base = tree(base());
        File odd = new File(base, "Mods/B/media");
        for (String n : new String[] {"a%b.lua", "x.", "ü.lua"}) Files.writeString(new File(odd, n).toPath(), "x");
        begin(base, File.separatorChar);
        try {
            for (File f : all(new File(base, "Mods/B"))) {
                assert BootDirs.isDir(f.getAbsolutePath()) == -1 : f;
                if (f.isDirectory()) assert BootDirs.list(f) == null : f;
            }
            assert BootDirs.list(new File(base, "Mods/A")) != null;   // other roots are unaffected
        } finally { finish(); }
    }

    static void linksFallback() throws Exception {
        File base = tree(base());
        try { Files.createSymbolicLink(new File(base, "Mods/C/media/link").toPath(), new File(base, "Mods/A").toPath()); }
        catch (Exception e) { return; }   // no symlinks here
        begin(base, File.separatorChar);
        try {
            assert BootDirs.list(new File(base, "Mods/C/media")) == null && BootDirs.isDir(new File(base, "Mods/C/media/lua").getAbsolutePath()) == -1;
            assert BootDirs.list(new File(base, "Mods/A/media")) != null;
        } finally { finish(); }
    }

    static void unfinishedRootIsStock() throws Exception {
        File base = tree(base());
        var latch = new java.util.concurrent.CountDownLatch(1);
        BootDirs.holdWalk = latch;
        BootDirs.guard.on = true;
        BootDirs.sep = File.separatorChar;
        BootDirs.start(roots(base), 1);
        try {
            long t = System.nanoTime();
            assert BootDirs.list(new File(base, "Mods/A/media")) == null && BootDirs.isDir(new File(base, "Mods/A").getAbsolutePath()) == -1;
            assert (System.nanoTime() - t) < 5_000_000L : "must not block";
        } finally { latch.countDown(); BootDirs.awaitAll(5000); finish(); }
    }

    static void notUnderRootIsStock() throws Exception {
        File base = tree(base()), other = base();
        begin(base, File.separatorChar);
        try {
            assert BootDirs.list(other) == null && BootDirs.isDir(other.getAbsolutePath()) == -1 && BootDirs.uri(other.getAbsolutePath()) == null;
            assert BootDirs.list(new File("relative/dir")) == null;
        } finally { finish(); }
    }

    static void verifyCountsDiffer() throws Exception {
        File base = tree(base());
        begin(base, File.separatorChar);
        try {
            File dir = new File(base, "Mods/A/media/lua/client");
            Files.writeString(new File(dir, "late.lua").toPath(), "x");
            String[] last = null;
            for (int i = 1; i <= 64; i++) {
                last = BootDirs.list(dir);
                if (i < 64) assert last.length == 2 : "walked list until the verify call";
            }
            assert BootDirs.differ() == 1 && BootDirs.verified() == 1 : BootDirs.differ() + " " + BootDirs.verified();
            assert Arrays.equals(last, dir.list()) && last.length == 3;
        } finally { finish(); }
    }

    static void endDrops() throws Exception {
        File base = tree(base());
        begin(base, File.separatorChar);
        assert BootDirs.list(new File(base, "Mods/A/media")) != null;
        finish();
        assert BootDirs.list(new File(base, "Mods/A/media")) == null && BootDirs.isDir(new File(base, "Mods/A").getAbsolutePath()) == -1;
    }
}
