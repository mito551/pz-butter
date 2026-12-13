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
        jsonKeepsPlayerFlag();
        jsonUndoRemovesOnlyOwn();
        jsonHeapOnlyWhenAbsent();
        jsonHeapPlayerEditKept();
        jsonUnchangedNoWrite();
        jsonAtomicBackupOnce();
        jsonRenameRefusedWritesInPlace();
        jsonMissingFileNoop();
        jsonCorruptNoop();
        jsonBigEditKeptOffTheCommandLine();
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

    static void jsonUndoRemovesOnlyOwn() {
        String out = JvmJson.apply(BASE, List.of(JIT));
        JvmJson.Edit undo = new JvmJson.Edit("jit", List.of(), JIT.playerHas());
        assert JvmJson.apply(out, List.of(undo)).equals(BASE) : "back to the original";
        String withPlayer = BASE.replace("\"-XX:+UseZGC\"", "\"-XX:+Foo\"");   // the player's own copy, no marker: untouched
        assert JvmJson.apply(withPlayer, List.of(undo)) == withPlayer : "player's own flag kept";
    }

    static void jsonHeapPlayerEditKept() {
        String out = JvmJson.apply(BASE, List.of(JvmJson.heapEdit(16384)));
        String edited = out.replace("\"-Xmx8192m\"", "\"-Xmx12g\"");   // the player changed our value
        String again = JvmJson.apply(edited, List.of(JvmJson.heapEdit(16384)));
        assert count(again, "-Xmx12g") == 2 && count(again, "\"-Xmx8192m\"") == 0 : "player's value wins: " + again;
        assert !again.contains("-Dpzbutter.heap"): "marker dropped with nothing of ours left";
    }

    static void jsonHeapOnlyWhenAbsent() {
        String out = JvmJson.apply(BASE, List.of(JvmJson.heapEdit(16384)));
        assert count(out, "\"-Xmx8192m\"") == 2 : out;
        for (String flag : new String[] {"-Xmx4096m", "-Xms512m", "-XX:MaxRAMPercentage=70", "-XX:InitialRAMPercentage=10"}) {
            String p = BASE.replace("\"-XX:+UseZGC\"", "\"" + flag + "\"");
            String o = JvmJson.apply(p, List.of(JvmJson.heapEdit(16384)));
            assert count(o, "\"-Xmx8192m\"") == 0 : flag + ": a player heap flag anywhere keeps ours out of every array: " + o;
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
