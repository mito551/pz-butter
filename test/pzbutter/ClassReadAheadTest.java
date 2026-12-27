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
        sameNamesAsZipFile();
        workersReadThemAll();
        System.out.println("[test] ClassReadAheadTest ok");
    }

    private static void namesFiltered() throws Exception {
        Path jar = Files.createTempFile("readahead", ".jar");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (String n : List.of("META-INF/x.class", "a/package-info.class", "module-info.class", "me/zed_0xff/zombie_buddy/Z.class", "a/B.class", "org/lwjgl/vulkan/VK10.class", "org/lwjgl/opengl/GL11.class", "c/D$1.class", "a/readme.txt")) {
                z.putNextEntry(new ZipEntry(n));
                z.closeEntry();
            }
        }
        check(ClassReadAhead.names(List.of(jar)).equals(List.of("a.B", "org.lwjgl.opengl.GL11", "c.D$1")), "filtered: " + ClassReadAhead.names(List.of(jar)));
        try (var z = new java.util.zip.ZipFile(jar.toFile())) {   // the slow way, for a jar whose directory cannot be read directly
            var slow = new java.util.ArrayList<String>();
            ClassReadAhead.namesFromZip(z, slow);
            check(slow.equals(ClassReadAhead.names(List.of(jar))), "both ways skip the same: " + slow);
        }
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

    /** Jars of any size, with comments and other data in front, give the names ZipFile gives. */
    private static void sameNamesAsZipFile() throws Exception {
        long seed = System.nanoTime();
        var r = new java.util.Random(seed);
        for (int round = 0; round < 20; round++) {
            Path jar = Files.createTempFile("readahead", ".jar");
            try {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                try (ZipOutputStream z = new ZipOutputStream(bytes)) {
                    int n = round % 4 == 0 ? 3000 : r.nextInt(80);   // 3000: the directory no longer fits into the tail that is read first
                    for (int i = 0; i < n; i++) {
                        String name = switch (r.nextInt(9)) {
                            case 0 -> "META-INF/versions/9/p" + i + "/A.class"; case 1 -> "me/zed_0xff/zombie_buddy/Z" + i + ".class"; case 2 -> "p" + i + "/package-info.class";
                            case 3 -> "p" + i + "/module-info.class"; case 4 -> "p" + i + "/not-package-info.class"; case 5 -> "p" + i + "/x.classes"; case 6 -> "dir" + i + ".class/";
                            default -> "a/b" + i + "/Name$" + i + ".class"; };
                        ZipEntry e = new ZipEntry(name);
                        if (r.nextInt(5) == 0) e.setComment("PK\5\6 in a comment");
                        z.putNextEntry(e);
                        z.closeEntry();
                    }
                    if (n == 0) z.putNextEntry(new ZipEntry("only.txt"));
                    if (r.nextInt(3) == 0) z.setComment("c".repeat(r.nextInt(2000)));
                }
                try (var out = Files.newOutputStream(jar)) {
                    if (r.nextInt(5) == 0) out.write(new byte[100 + r.nextInt(500)]);   // something in front, as in a self-starting jar
                    bytes.writeTo(out);
                }
                var want = new java.util.ArrayList<String>();
                try (var z = new java.util.zip.ZipFile(jar.toFile())) {
                    for (var e = z.entries(); e.hasMoreElements(); ) {
                        String n = e.nextElement().getName(), base = n.substring(n.lastIndexOf('/') + 1);
                        if (n.endsWith(".class") && !n.startsWith("META-INF/") && !n.startsWith("me/zed_0xff/zombie_buddy/") && !base.equals("package-info.class") && !base.equals("module-info.class"))
                            want.add(n.substring(0, n.length() - 6).replace('/', '.'));
                    }
                }
                var got = ClassReadAhead.names(List.of(jar));
                check(got.equals(want), "seed " + seed + " round " + round + ": " + got.size() + " names for " + want.size());
            } finally { Files.delete(jar); }
        }
    }

    private static void workersReadThemAll() {
        var names = new java.util.ArrayList<String>();
        for (int i = 0; i < 300; i++) names.add(i % 3 == 0 ? "no.such.C" + i : i % 3 == 1 ? "java.util.ArrayList" : "java.util.HashMap");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        ClassReadAhead.Budget wide = new ClassReadAhead.Budget(1_000_000_000_000L, 0, 1000, () -> 0, () -> Long.MAX_VALUE);
        String all = ClassReadAhead.runParallel(names, l, wide, 4);
        check(all.contains("200 classes read, 100 not loadable") && all.endsWith("all read"), "each name once: " + all);
        String some = ClassReadAhead.runParallel(names, l, new ClassReadAhead.Budget(1_000_000_000_000L, 0, 99, () -> 0, () -> Long.MAX_VALUE), 4);
        check(some.contains("66 classes read, 33 not loadable") && some.endsWith("class budget"), "stops at the class budget: " + some);
        String full = ClassReadAhead.runParallel(names, l, new ClassReadAhead.Budget(1_000_000_000_000L, 100, 1000, () -> 0, () -> 50), 4);
        check(full.endsWith("free heap below the floor"), "stops when the heap is full: " + full);
        var now = new java.util.concurrent.atomic.AtomicLong();
        String late = ClassReadAhead.runParallel(names, l, new ClassReadAhead.Budget(5, 0, 1000, () -> now.addAndGet(10), () -> Long.MAX_VALUE), 4);
        check(late.endsWith("time budget"), "stops when the time is up: " + late);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("modClassReadAhead: " + what); }
}
