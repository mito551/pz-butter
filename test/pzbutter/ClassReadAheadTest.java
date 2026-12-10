package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class ClassReadAheadTest {
    static void run() throws Exception {
        namesFiltered();
        noInit();
        budgetStops();
        System.out.println("[test] ClassReadAheadTest ok");
    }

    private static void namesFiltered() throws Exception {
        Path jar = Files.createTempFile("readahead", ".jar");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (String n : List.of("META-INF/x.class", "a/package-info.class", "module-info.class", "me/zed_0xff/zombie_buddy/Z.class", "a/B.class", "c/D$1.class", "a/readme.txt")) {
                z.putNextEntry(new ZipEntry(n));
                z.closeEntry();
            }
        }
        check(ClassReadAhead.names(List.of(jar)).equals(List.of("a.B", "c.D$1")), "filtered: " + ClassReadAhead.names(List.of(jar)));
        check(ClassReadAhead.names(List.of(Path.of("/no/such.jar"))).isEmpty(), "an unreadable jar adds nothing");
        Files.delete(jar);
    }

    private static void noInit() throws Exception {
        System.clearProperty("pzb.readahead.init");
        String line = ClassReadAhead.run(List.of("pzbutter.ReadAheadProbe"), ClassLoader.getSystemClassLoader(), ClassReadAhead.Budget.stock());
        check(line.contains("1 classes read"), "read: " + line);
        check(System.getProperty("pzb.readahead.init") == null, "the static initialiser did not run");
        Class.forName("pzbutter.ReadAheadProbe", true, ClassLoader.getSystemClassLoader());
        check("1".equals(System.getProperty("pzb.readahead.init")), "and it does run on first use");
    }

    private static void budgetStops() {
        long[] now = {0};
        ClassReadAhead.Budget b3 = new ClassReadAhead.Budget(1_000_000_000L, 0, 3, () -> now[0], () -> Long.MAX_VALUE);
        String l = ClassReadAhead.run(List.of("java.util.ArrayList", "java.util.HashMap", "java.util.TreeMap", "java.util.HashSet", "java.util.Vector"), ClassLoader.getSystemClassLoader(), b3);
        check(l.contains("3 classes read") && l.endsWith("class budget"), "3-class budget: " + l);
        ClassReadAhead.Budget tm = new ClassReadAhead.Budget(5, 0, 100, () -> now[0] += 10, () -> Long.MAX_VALUE);
        check(ClassReadAhead.run(List.of("java.util.ArrayList", "java.util.HashMap"), ClassLoader.getSystemClassLoader(), tm).endsWith("time budget"), "time budget");
        ClassReadAhead.Budget low = new ClassReadAhead.Budget(1_000_000_000L, 100, 100, () -> 0, () -> 50);
        check(ClassReadAhead.run(List.of("java.util.ArrayList"), ClassLoader.getSystemClassLoader(), low).endsWith("free heap below the floor"), "low heap");
        String bad = ClassReadAhead.run(List.of("no.Such", "java.util.ArrayList"), ClassLoader.getSystemClassLoader(), ClassReadAhead.Budget.stock());
        check(bad.contains("1 classes read, 1 not loadable"), "a missing class is counted, the rest read: " + bad);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("modClassReadAhead: " + what); }
}
