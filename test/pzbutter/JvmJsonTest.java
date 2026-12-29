package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class JvmJsonTest {
    static final String BASE = "{\n\t\"mainClass\": \"x\",\n\t\"vmArgs\": [\n\t\t\"-Djava.awt.headless=true\",\n\t\t\"-XX:+UseZGC\"\n\t],\n"
        + "\t\"os\": { \"linux\": { \"vmArgs\": [\n\t\t\"-Xshare:auto\"\n\t] } }\n}\n";
    static final JvmJson.Edit JIT = new JvmJson.Edit("jit", List.of("-XX:+Foo"), a -> a.startsWith("-XX:-UseTypeSpeculation"));

    static void run() throws Exception {
        jsonAddsToEveryVmArgs();
        jsonGuardRunsFirst();
        jsonKeepsPlayerFlag();
        jsonUndoRemovesOnlyOwn();
        jsonHeapOnlyWhenAbsent();
        jsonHeapPlayerEditKept();
        jsonStockHeapReplaced();
        gcModeG1BeatsTheViewpointSwap();
        oldShenandoahEntryMovesToG1();
        viewpointsOwnShenandoahMovesToG1();
        jsonCollectorForViewpoint();
        jsonUnchangedNoWrite();
        jsonAtomicBackupOnce();
        jsonRenameRefusedWritesInPlace();
        jsonMissingFileNoop();
        jsonCorruptNoop();
        jsonBigEditKeptOffTheCommandLine();
        jsonLongItemsForTheWindowsLauncher();
    }

    /** 2026-12-13: a 7.8 KB class path, written as item and marker into the top and the platform array, passed 32767 characters: no start. */
    static void jsonBigEditKeptOffTheCommandLine() {
        String cp = "-Djava.class.path=" + "C:\\mods\\x.jar;".repeat(2500);
        JvmJson.Edit big = new JvmJson.Edit("aot", List.of(cp), a -> a.startsWith("-Djava.class.path="));
        String base = "{\n\t\"vmArgs\": [\n\t\t\"-Xmx4g\"\n\t],\n\t\"w\": { \"vmArgs\": [ \"-XX:+UseG1GC\" ] }\n}\n";
        assert JvmJson.cmdLineChars(JvmJson.apply(base, List.of(big))) > JvmJson.CMDLINE_LIMIT : "the case is big enough to matter";
        List<JvmJson.Edit> kept = JvmJson.sized(base, List.of(JIT, big));
        String out = JvmJson.apply(base, kept);
        assert JvmJson.cmdLineChars(out) <= JvmJson.CMDLINE_LIMIT && !out.contains("java.class.path") && out.contains("-XX:+Foo") : "only the big edit is dropped";
        String once = JvmJson.apply(base, List.of(big));
        assert JvmJson.cmdLineChars(once) < 2 * big.add().get(0).length() + 400 : "the marker no longer repeats the value";
        assert JvmJson.apply(once, List.of(new JvmJson.Edit("aot", List.of(), a -> false))).equals(base) : "undo removes the long item by its short key";
        assert JvmJson.sized(base, List.of(JIT)).size() == 1 && JvmJson.apply(base, JvmJson.sized(base, List.of(JIT))).contains("-XX:+Foo") : "small edits stay";
    }

    /** 2026-12-26: ProjectZomboid64.exe ends itself on a vmArgs item over about 1,000 characters; the saved jar's class path was 1,786. */
    static void jsonLongItemsForTheWindowsLauncher() throws Exception {
        Path dir = Files.createTempDirectory("pzb json"), f = dir.resolve("ProjectZomboid64.json"), opts = dir.resolve("ProjectZomboid64.pzbutter.opts");
        boolean was = JvmJson.windows;
        try {
            String cp = "-Djava.class.path=" + "C:\\Program Files (x86)\\mods\\x.jar;".repeat(60);
            java.util.function.Predicate<String> has = a -> a.startsWith("-Djava.class.path=");
            JvmJson.Edit woven = new JvmJson.Edit("aot", List.of(cp, "-Dpzluajit.stockJar=g.jar"), has);
            JvmJson.windows = false;
            Files.writeString(f, BASE);
            assert JvmJson.run(f, List.of(JIT, woven)) && Files.readString(f).contains("java.class.path") && !Files.exists(opts) : "the Linux launcher takes it as it is";
            JvmJson.windows = true;
            assert JvmJson.run(f, List.of(JIT, woven)) : "a file written before the fix is repaired";
            String out = Files.readString(f);
            for (String item : out.split("\"")) assert item.length() <= JvmJson.ITEM_LIMIT : "too long for the launcher: " + item.length();
            assert count(out, "\"-XX:VMOptionsFile=ProjectZomboid64.pzbutter.opts\"") == 1 && out.contains("\"-Dpzluajit.stockJar=g.jar\"") && out.contains("\"-XX:+Foo\"") : out;
            assert Files.readString(opts).equals('"' + cp + "\"\n") : Files.readString(opts);
            assert !JvmJson.run(f, List.of(JIT, woven)) : "nothing to do the second time";
            Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Djava.class.path=wrong.jar",
                "-XX:VMOptionsFile=" + opts.getFileName(), "-XshowSettings:properties", "-version").directory(dir.toFile()).redirectErrorStream(true).start();
            String said = new String(p.getInputStream().readAllBytes());
            assert p.waitFor() == 0 && said.contains("Program Files (x86)\\mods\\x.jar") && !said.contains("wrong.jar") : "Java takes the list from the file, spaces and all: " + said;
            assert JvmJson.run(f, List.of(new JvmJson.Edit("jit", List.of(), has), new JvmJson.Edit("aot", List.of(), has))) && Files.readString(f).equals(BASE) : "undone: " + Files.readString(f);

            String own = BASE.replace("\"-XX:+UseZGC\"", "\"-XX:VMOptionsFile=mine.txt\"");   // Java accepts one options file only
            Files.writeString(f, own);
            assert !JvmJson.run(f, List.of(woven)) && Files.readString(f).equals(own) : "the player's own options file keeps us out";
            Files.writeString(f, BASE);
            assert JvmJson.run(f, List.of(JIT, new JvmJson.Edit("big", List.of("-Dx=" + "y".repeat(1100)), a -> false))) : "the short edit is written";
            assert !Files.readString(f).contains("yyy") && Files.readString(f).contains("-XX:+Foo") : "an over-long item of another kind is left out";
        } finally {
            JvmJson.windows = was;
            try (var all = Files.list(dir)) { for (Path x : all.toList()) Files.delete(x); }
            Files.delete(dir);
        }
    }

    private static int count(String s, String sub) { int n = 0; for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) n++; return n; }

    static void jsonAddsToEveryVmArgs() {
        String out = JvmJson.apply(BASE, List.of(JIT));
        assert count(out, "\"-XX:+Foo\"") == 2 : "both arrays: " + out;
        assert count(out, "-Dpzbutter.jit=-XX:+Foo") == 2 : "markers";
        assert out.contains("\"-XX:+UseZGC\",\n\t\t\"-XX:+Foo\"") : "layout kept: " + out;
        assert JvmJson.apply(out, List.of(JIT)).equals(out) : "idempotent";
    }

    static void jsonKeepsPlayerFlag() {
        String player = BASE.replace("\"-XX:+UseZGC\"", "\"-XX:-UseTypeSpeculation\"");
        String out = JvmJson.apply(player, List.of(JIT));
        assert count(out, "\"-XX:+Foo\"") == 1 : "second array only: " + out;   // the first array has the player's flag
    }

    /** C-521: ZombieBuddy dies on the saved jar's classes once the mod is gone, so the guard's agent must run before every other one. */
    static void jsonGuardRunsFirst() {
        String json = "{\n\t\"vmArgs\": [\n\t\t\"-javaagent:ZombieBuddy.jar\",\n\t\t\"-Xss2m\"\n\t]\n}\n";
        JvmJson.Edit aot = new JvmJson.Edit("aot", List.of("-Djava.class.path=w.jar", "-javaagent:pzbutter-guard.jar=m|c"), a -> false);
        String out = JvmJson.apply(json, List.of(aot));
        assert out.indexOf("pzbutter-guard.jar=") < out.indexOf("ZombieBuddy.jar") : "the guard runs before ZombieBuddy: " + out;
        assert JvmJson.apply(out, List.of(aot)).equals(out) : "idempotent";
        assert JvmJson.apply(out, List.of(new JvmJson.Edit("aot", List.of(), a -> false))).equals(json) : "undo: back to the original";
        String old = json.replace("\"-Xss2m\"", "\"-Xss2m\",\n\t\t\"-javaagent:pzbutter-guard.jar=m|c\",\n\t\t\"-Dpzbutter.aot=-javaagent:pzbutter-guard.jar=m|c\"");
        String moved = JvmJson.apply(old, List.of(aot));
        assert moved.indexOf("pzbutter-guard.jar=") < moved.indexOf("ZombieBuddy.jar") : "an install that listed it last moves it to the front: " + moved;
    }

    static void jsonUndoRemovesOnlyOwn() {
        String out = JvmJson.apply(BASE, List.of(JIT));
        JvmJson.Edit undo = new JvmJson.Edit("jit", List.of(), JIT.playerHas());
        assert JvmJson.apply(out, List.of(undo)).equals(BASE) : "back to the original";
        String withPlayer = BASE.replace("\"-XX:+UseZGC\"", "\"-XX:+Foo\"");   // the player's own copy, no marker: untouched
        assert JvmJson.apply(withPlayer, List.of(undo)) == withPlayer : "player's own flag kept";
    }

    /** C-303: the game's own launcher file ships -Xmx3072m; the full mod list ran out of heap on it (2026-12-13). It is the game's value, not the player's. */
    static final String STOCK = "{\"mainClass\": \"zombie/gameStates/MainScreenState\", \"classpath\": [\".\", \"projectzomboid.jar\"], \"vmArgs\": [\"-Djava.awt.headless=true\", \"-Xmx3072m\", \"-Dzomboid.steam=1\"], "
        + "\"windows\": {\"6.1\": {\"vmArgs\": [\"-XX:+UseG1GC\"]}, \"10.0.17134\": {\"vmArgs\": [\"-XX:+UseZGC\"]}}}";

    static void jsonStockHeapReplaced() {
        assert JvmJson.heapMb(8_000) == 3072 && JvmJson.heapMb(15_883) == 5120 && JvmJson.heapMb(31_965) == 15_982 : "never under the game's own 3 GB";
        String out = JvmJson.apply(STOCK, List.of(JvmJson.heapEdit(15883)));
        assert !out.contains("\"-Xmx3072m\"") : "the stock heap goes: " + out;
        assert out.contains("\"-Dpzbutter.heap.was=-Xmx3072m\"") : "kept for the undo: " + out;
        assert count(out, "\"-Xmx5120m\"") == 3 : "ours in every array: " + out;
        assert JvmJson.apply(out, List.of(JvmJson.heapEdit(15883))).equals(out) : "idempotent";
        JvmJson.Edit undo = new JvmJson.Edit("heap", List.of(), JvmJson::heapPlayerHas);
        String off = JvmJson.apply(out, List.of(undo));   // the .was restore appends: order differs, meaning does not
        assert count(off, "\"-Xmx3072m\"") == 1 && !off.contains("pzbutter") && !off.contains("5120") : "jvmJson off gives the stock heap back: " + off;
        String player = STOCK.replace("-Xmx3072m", "-Xmx4096m");
        assert JvmJson.apply(player, List.of(JvmJson.heapEdit(15883))).equals(player) : "any other -Xmx is the player's";
    }

    /** C-304: with Viewpoint installed we make its ZGC -> Shenandoah swap ourselves (Viewpoint's own swap closes the game, and refuses once we touched the file). */
    static void jsonCollectorForViewpoint() {
        String out = JvmJson.apply(STOCK, List.of(JvmJson.collectorEdit(true)));
        assert !out.contains("\"-XX:+UseZGC\"") && !out.contains("Shenandoah") && count(out, "\"-XX:+UseG1GC\"") == 2 : "only the ZGC array switches, to G1: " + out;
        assert out.contains("\"6.1\": {\"vmArgs\": [\"-XX:+UseG1GC\"]}") : "the G1 array is left alone: " + out;
        assert out.contains("\"-Dpzbutter.collector.was=-XX:+UseZGC\"") : "kept for the undo: " + out;
        assert JvmJson.apply(out, List.of(JvmJson.collectorEdit(true))).equals(out) : "idempotent";
        String gone = JvmJson.apply(out, List.of(JvmJson.collectorEdit(false)));
        assert count(gone, "\"-XX:+UseZGC\"") == 1 && !gone.contains("Shenandoah") && !gone.contains("pzbutter") : "Viewpoint gone: ZGC back: " + gone;
        assert JvmJson.apply(STOCK, List.of(JvmJson.collectorEdit(false))) == STOCK : "no Viewpoint: untouched";
        String g1 = STOCK.replace("-XX:+UseZGC", "-XX:+UseG1GC");
        assert JvmJson.apply(g1, List.of(JvmJson.collectorEdit(true))).equals(g1) : "no ZGC: nothing to swap";
    }

    /** A launcher file our earlier build swapped to Shenandoah is moved to G1 by the next launch with Viewpoint installed. */
    static void oldShenandoahEntryMovesToG1() {
        JvmJson.Edit old = new JvmJson.Edit("collector", List.of("-XX:+UseShenandoahGC"), a -> false, "-XX:+UseZGC"::equals, a -> a.equals("-XX:+UseZGC") || a.contains("ZGenerational"));
        String shen = JvmJson.apply(STOCK, List.of(old));
        assert shen.contains("Shenandoah") : shen;
        String out = JvmJson.apply(shen, List.of(JvmJson.collectorEdit(true)));
        assert !out.contains("Shenandoah") && !out.contains("\"-XX:+UseZGC\"") && count(out, "\"-XX:+UseG1GC\"") == 2 : out;
        assert JvmJson.apply(out, List.of(JvmJson.collectorEdit(false))).contains("\"-XX:+UseZGC\"") : "undo brings ZGC back";
    }

    /** Viewpoint wrote Shenandoah itself (its own click-swap, no marker of ours): the next launch moves it to G1, and undo gives it back. */
    static void viewpointsOwnShenandoahMovesToG1() {
        String vp = STOCK.replace("-XX:+UseZGC", "-XX:+UseShenandoahGC");
        String out = JvmJson.apply(vp, List.of(JvmJson.collectorEdit(true)));
        assert !out.contains("\"-XX:+UseShenandoahGC\"") && !out.contains("\"-XX:+UseZGC\"") && count(out, "\"-XX:+UseG1GC\"") == 2 : out;
        assert JvmJson.apply(out, List.of(JvmJson.collectorEdit(true))).equals(out) : "idempotent";
        assert JvmJson.apply(vp, List.of(JvmJson.collectorEdit(false))).equals(vp) : "no Viewpoint: its Shenandoah stays";
        assert JvmJson.apply(out, List.of(JvmJson.collectorEdit(false))).contains("\"-XX:+UseShenandoahGC\"") : "undo gives Viewpoint's entry back";
    }

    /** gcMode=g1 beats Viewpoint's Shenandoah swap: from a launcher file that already holds Shenandoah, the next launch ends on G1 alone. */
    static void gcModeG1BeatsTheViewpointSwap() {
        JvmJson.Edit old = new JvmJson.Edit("collector", List.of("-XX:+UseShenandoahGC"), a -> false, "-XX:+UseZGC"::equals, a -> a.equals("-XX:+UseZGC") || a.contains("ZGenerational"));
        String shen = JvmJson.apply(STOCK, List.of(old));
        List<JvmJson.Edit> edits = new java.util.ArrayList<>();
        edits.add(JvmJson.collectorEdit(false));   // JvmJson.init: Viewpoint present but G1 wanted
        edits.addAll(JvmFlags.gcEdits("g1", 8, 4, false, 0, 25, f -> true));
        String out = JvmJson.apply(shen, edits);
        assert !out.contains("Shenandoah") && !out.contains("\"-XX:+UseZGC\"") && count(out, "\"-XX:+UseG1GC\"") >= 2 : out;
    }

    static void jsonHeapPlayerEditKept() {
        String out = JvmJson.apply(BASE, List.of(JvmJson.heapEdit(16384)));
        String edited = out.replace("\"-Xmx5120m\"", "\"-Xmx12g\"");   // the player changed our value
        String again = JvmJson.apply(edited, List.of(JvmJson.heapEdit(16384)));
        assert count(again, "-Xmx12g") == 2 && count(again, "\"-Xmx5120m\"") == 0 : "player's value wins: " + again;
        assert !again.contains("-Dpzbutter.heap"): "marker dropped with nothing of ours left";
    }

    static void jsonHeapOnlyWhenAbsent() {
        String out = JvmJson.apply(BASE, List.of(JvmJson.heapEdit(16384)));
        assert count(out, "\"-Xmx5120m\"") == 2 : out;
        for (String flag : new String[] {"-Xmx4096m", "-Xms512m", "-XX:MaxRAMPercentage=70", "-XX:InitialRAMPercentage=10"}) {
            String p = BASE.replace("\"-XX:+UseZGC\"", "\"" + flag + "\"");
            String o = JvmJson.apply(p, List.of(JvmJson.heapEdit(16384)));
            assert count(o, "\"-Xmx5120m\"") == 0 : flag + ": a player heap flag anywhere keeps ours out of every array: " + o;
            assert count(o, flag) == 1 : "player flag kept";
        }
    }

    static void jsonUnchangedNoWrite() throws Exception {
        String same = JvmJson.apply(BASE, List.of(new JvmJson.Edit("x", List.of(), a -> false)));
        assert same == BASE : "same instance";
        Path f = Files.createTempFile("pz64", ".json");
        Files.writeString(f, BASE);
        long m = Files.getLastModifiedTime(f).toMillis();
        Thread.yield();
        assert !JvmJson.run(f, List.of(new JvmJson.Edit("x", List.of(), a -> false)));
        assert Files.getLastModifiedTime(f).toMillis() == m : "mtime kept";
        assert !Files.exists(f.resolveSibling(f.getFileName() + ".pzbutter.bak")) : "no backup without a write";
    }

    static void jsonAtomicBackupOnce() throws Exception {
        Path f = Files.createTempFile("pz64", ".json");
        Files.writeString(f, BASE);
        assert JvmJson.run(f, List.of(JIT));
        Path bak = f.resolveSibling(f.getFileName() + ".pzbutter.bak");
        assert Files.readString(bak).equals(BASE) : "backup is the original";
        assert JvmJson.run(f, List.of(new JvmJson.Edit("jit", List.of(), JIT.playerHas())));
        assert Files.readString(bak).equals(BASE) : "backup written once";
        assert Files.readString(f).equals(BASE) : "undone";
        assert !Files.exists(f.resolveSibling(f.getFileName() + ".pzbutter.tmp")) : "temp gone";
    }

    static void jsonRenameRefusedWritesInPlace() throws Exception {
        Path dir = Files.createTempDirectory("pzb-json"), f = dir.resolve("ProjectZomboid64.json");
        Files.writeString(f, BASE);
        JvmJson.Mover saved = JvmJson.mover;
        JvmJson.mover = (from, to) -> { throw new java.nio.file.AccessDeniedException(to.toString()); };
        try { JvmJson.writeAtomic(f, "new"); }
        finally { JvmJson.mover = saved; }
        assert Files.readString(f).equals("new") : "written in place when the rename is refused";
        assert !Files.exists(dir.resolve("ProjectZomboid64.json.pzbutter.tmp")) : "temp file removed";
        assert Files.readString(dir.resolve("ProjectZomboid64.json.pzbutter.bak")).equals(BASE) : "backup kept";
    }

    static void jsonMissingFileNoop() {
        assert !JvmJson.run(Path.of("/nonexistent/pz64.json"), List.of(JIT));
    }

    static void jsonCorruptNoop() throws Exception {
        Path f = Files.createTempFile("pz64", ".json");
        String bad = "{ \"vmArgs\": [ \"a\", ";
        Files.writeString(f, bad);
        java.io.PrintStream saved = System.out;
        System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        try { assert !JvmJson.run(f, List.of(JIT)); } finally { System.setOut(saved); }
        assert Files.readString(f).equals(bad) : "not written";
    }
}
