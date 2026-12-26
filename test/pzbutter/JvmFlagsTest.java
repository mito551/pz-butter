package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class JvmFlagsTest {
    static final String ZGC = "{\n\t\"vmArgs\": [\n\t\t\"-Xmx4g\",\n\t\t\"-XX:+UseZGC\",\n\t\t\"-XX:+ZGenerational\"\n\t],\n\t\"w\": { \"vmArgs\": [ \"-XX:+UseG1GC\" ] }\n}\n";

    static void run() throws Exception {
        gcToG1EveryVmArgs();
        gcStockUndo();
        gcAutoByCores();
        gcTunedOnlyKnownFlags();
        gcPlayerFlagKept();
        twoEditsStableOrder();
        jitSteadyAdds();
        jitSteadyPlayerFlagWins();
        jitSteadyUndoOnlyOwn();
        aotCycleStates();
        aotForeignArgsOff();
        aotHarnessLoose();
        aotChangedFilesRerecord();
        aotClasspathNeedsJars();
        unsignedCopy();
        cleanManifestDropsDigestsKeepsHeaders();
        usableRebuildsV1Stamp();
        wovenWithoutAot();
        startsWithoutTheSavedJar();
        wovenNeedsModJars();
        gcWorksOnG1OnlyArrays();
        playerEqualItemSurvivesUndo();
        explicitGcWrittenOnce();
        heapLooksAtWholeFile();
        flagsKnownToThisJvm();
        preflightRefusesBadFlags();
        preflightSeesAotClasspathDirectory();
        preflightDropsOnlyTheBadEdit();
        lastKnownGoodKept();
        sideFromCommandLine();
        goodCopyOnlyForOurFiles();
        directiveJsonExcludesC2();
        appliedOnce();
        c2idleNonLinuxInert();
        c2idleLateThreads();
        failureLeavesJit();
        System.out.println("JvmFlagsTest ok");
    }

    private static List<JvmJson.Edit> g1(boolean tuned, int pause, java.util.function.Predicate<String> known) { return JvmFlags.gcEdits("g1", 8, 4, tuned, pause, 25, known); }

    static void gcToG1EveryVmArgs() {
        String out = JvmJson.apply(ZGC, g1(false, 0, f -> true));
        assert !out.contains("\"-XX:+UseZGC\"") && !out.contains("\"-XX:+ZGenerational\"") : out;
        assert out.indexOf("\"-XX:+UseG1GC\"") == out.lastIndexOf("\"-XX:+UseG1GC\"") || out.split("-XX:\\+UseG1GC").length >= 3 : "G1 in the first array: " + out;
        assert out.contains("-Dpzbutter.gc=-XX:+UseG1GC") && out.contains("-Dpzbutter.gc.was=-XX:+UseZGC,-XX:+ZGenerational") : out;
        assert out.contains("\"w\": { \"vmArgs\": [ \"-XX:+UseG1GC\" ] }") : "an array without ZGC is left alone: " + out;
    }

    static void gcStockUndo() {
        String on = JvmJson.apply(ZGC, g1(false, 0, f -> true));
        String off = JvmJson.apply(on, JvmFlags.gcEdits("stock", 8, 4, false, 0, 25, f -> true));
        assert off.contains("\"-XX:+UseZGC\"") && off.contains("\"-XX:+ZGenerational\"") && !off.contains("pzbutter") && off.indexOf("UseG1GC") == off.lastIndexOf("UseG1GC") : off;
        assert off.contains("\"-Xmx4g\"");
    }

    static void gcAutoByCores() {
        assert JvmFlags.wantG1("auto", 4, 4) && JvmFlags.wantG1("auto", 2, 4) && !JvmFlags.wantG1("auto", 8, 4);
        assert JvmFlags.wantG1("g1", 64, 4) && !JvmFlags.wantG1("stock", 1, 4) && !JvmFlags.wantG1(null, 1, 4);
    }

    static void gcTunedOnlyKnownFlags() {
        List<String> t = JvmFlags.tunedSet(25, f -> !f.equals("SweeperThreshold"), 0);
        assert t.contains("-XX:MaxGCPauseMillis=12") && t.contains("-XX:G1PeriodicGCInterval=30000") && !t.contains("-XX:SweeperThreshold=50") && t.contains("-XX:G1HeapWastePercent=10") : t;
        JvmJson.Edit safe = JvmFlags.gcSafetyEdit(true, 25, f -> true);
        assert safe.add().equals(List.of("-XX:+UseCompactObjectHeaders")) : "gcSafetyEdit owns only the compact headers: " + safe.add();
        assert !JvmFlags.gcSafetyEdit(true, 21, f -> true).add().contains("-XX:+UseCompactObjectHeaders") : "COH is JDK 25+";
        assert t.indexOf("-XX:+UnlockExperimentalVMOptions") < t.indexOf("-XX:G1NewSizePercent=2") && t.get(0).equals("-XX:+IgnoreUnrecognizedVMOptions") : t;
        assert JvmFlags.tunedSet(21, f -> true, 0).isEmpty() : "other releases get the plain switch";
        // A locked experimental flag is invisible to the diagnostic bean: on the running Java 25, every tuned flag must survive.
        if (Runtime.version().feature() == 25) {
            List<String> real = JvmFlags.tunedSet(25, JvmFlags::knownFlag, 0);
            for (String f : JvmFlags.TUNED) assert real.contains(f) : "dropped on the real JVM: " + f + " in " + real;
        }
        assert !JvmFlags.tunedSet(25, f -> true, 7).contains("-XX:MaxGCPauseMillis=12") : "gcPauseMs set: the plain edit carries the pause";
        String out = JvmJson.apply(ZGC, g1(true, 0, f -> true));
        assert out.contains("-XX:G1MixedGCCountTarget=24") && out.contains("-XX:MaxGCPauseMillis=12") : out;
        assert out.indexOf("G1MixedGCCountTarget") < out.lastIndexOf("-Dpzbutter.gctune") : out;
        assert JvmJson.apply(out, g1(true, 0, f -> true)).equals(out) : "stable on the second launch";
        String expOnly = JvmJson.apply(ZGC, g1(true, 0, f -> false));
        assert expOnly.contains("UnlockExperimentalVMOptions") && !expOnly.contains("G1HeapWastePercent") : expOnly;
    }

    static void gcPlayerFlagKept() {
        String player = ZGC.replace("\"-Xmx4g\"", "\"-XX:G1HeapWastePercent=3\"");
        String out = JvmJson.apply(player, g1(true, 0, f -> true));
        String first = out.substring(0, out.indexOf("\"w\""));
        assert first.contains("UseG1GC") && !first.contains("G1MixedGCCountTarget") : "player tuned: plain switch only: " + first;
        String pausey = ZGC.replace("\"-Xmx4g\"", "\"-XX:MaxGCPauseMillis=20\"");
        String pout = JvmJson.apply(pausey, g1(false, 9, f -> true));
        String pfirst = pout.substring(0, pout.indexOf("\"w\""));
        assert pfirst.contains("MaxGCPauseMillis=20") && !pfirst.contains("MaxGCPauseMillis=9") && pfirst.contains("-XX:+UseG1GC") : "player pause kept, G1 still switched: " + pfirst;
    }

    static void twoEditsStableOrder() {
        List<JvmJson.Edit> es = new java.util.ArrayList<>(List.of(JvmJson.heapEdit(16000)));
        es.addAll(g1(true, 0, f -> true));
        es.add(JvmFlags.jitSteady(true));
        String a = JvmJson.apply(ZGC.replace("\"-Xmx4g\",", ""), es);
        assert JvmJson.apply(a, es) == a || JvmJson.apply(a, es).equals(a) : "no flip-flop between launches";
    }

    static void jitSteadyAdds() {
        String out = JvmJson.apply(ZGC, List.of(JvmFlags.jitSteady(true)));
        for (String f : JvmFlags.STEADY) assert out.split(java.util.regex.Pattern.quote("\"" + f + "\"")).length == 3 : f;
        assert out.contains("-Dpzbutter.jit=");
    }

    static void jitSteadyPlayerFlagWins() {
        String player = ZGC.replace("\"-Xmx4g\"", "\"-XX:+UseTypeSpeculation\"");
        String out = JvmJson.apply(player, List.of(JvmFlags.jitSteady(true)));
        assert out.split("\"-XX:PerMethodTrapLimit=0\"").length == 2 : "first array untouched, second has ours: " + out;
    }

    static void jitSteadyUndoOnlyOwn() {
        String on = JvmJson.apply(ZGC, List.of(JvmFlags.jitSteady(true)));
        String off = JvmJson.apply(on, List.of(JvmFlags.jitSteady(false)));
        assert off.equals(ZGC) : off;
    }

    static void aotCycleStates() {
        var L = JvmFlags.Aot.LOOSE; var R = JvmFlags.Aot.RECORD; var U = JvmFlags.Aot.USE;
        assert JvmFlags.nextAot(true, false, false, L, false) == R;
        assert JvmFlags.nextAot(true, false, false, R, false) == U : "the record launch writes the cache when it exits";
        assert JvmFlags.nextAot(true, false, false, U, true) == U;
        assert JvmFlags.nextAot(true, false, false, U, false) == R : "cache missing or stale: record again";
        assert JvmFlags.cacheGood(true, U, Boolean.TRUE) && JvmFlags.cacheGood(true, U, null) && JvmFlags.cacheGood(true, L, Boolean.FALSE);
        assert !JvmFlags.cacheGood(true, U, Boolean.FALSE) : "a use launch the JVM ran without its cache: record again";
        assert !JvmFlags.cacheGood(false, U, Boolean.TRUE);
        assert JvmFlags.nextAot(false, false, false, U, true) == L;
        Path c = Path.of("/x/client.aot");
        String cp = "-Djava.class.path=projectzomboid.jar";
        assert JvmFlags.aotEdit(R, c, true, "projectzomboid.jar").add().equals(List.of(cp, "-XX:AOTCacheOutput=" + c, "-XX:-AOTClassLinking", "-Xlog:aot=info:file=" + c + ".%p.log"));
        assert JvmFlags.aotEdit(U, c, true, "projectzomboid.jar").add().equals(List.of(cp, "-XX:AOTCache=" + c));
        assert JvmFlags.aotEdit(JvmFlags.Aot.LOOSE, c, true, "projectzomboid.jar").add().isEmpty();
        assert JvmFlags.aotEdit(U, c, true, "x.jar").playerHas().test("-Djava.class.path=mine.jar") : "a player's own classpath override keeps us out";
    }

    static void aotForeignArgsOff() {
        assert JvmFlags.foreignAot("\"-XX:AOTCache=C:\\\\x.aot\", \"-XX:AOTMode=auto\"");
        assert JvmFlags.foreignAot("\"-Dpzoptpreloader.aotManaged=true\"");
        assert !JvmFlags.foreignAot("\"-Xmx4g\", \"-XX:+UseG1GC\"");
        assert !JvmFlags.foreignAot("\"-Dpzbutter.aot=-XX:AOTCache=/x\", \"-XX:AOTCache=/x\"") : "ours";
        assert JvmFlags.nextAot(true, true, false, JvmFlags.Aot.USE, true) == JvmFlags.Aot.LOOSE;
    }

    static void aotHarnessLoose() {
        assert JvmFlags.nextAot(true, false, true, JvmFlags.Aot.USE, true) == JvmFlags.Aot.LOOSE;
    }

    static void aotChangedFilesRerecord() throws Exception {
        Path d = Files.createTempDirectory("aotfp");
        Path jar = d.resolve("a.jar");
        Files.writeString(jar, "one");
        String f1 = JvmFlags.fingerprint(jar);
        Files.writeString(jar, "two!");
        assert !f1.equals(JvmFlags.fingerprint(jar)) : "a changed file changes the fingerprint";
        assert JvmFlags.nextAot(true, false, false, JvmFlags.Aot.USE, false) == JvmFlags.Aot.RECORD;
        Files.delete(jar); Files.delete(d);
    }

    static void aotClasspathNeedsJars() throws Exception {
        String sep = java.io.File.pathSeparator;
        assert "projectzomboid.jar".equals(JvmFlags.aotClasspath("{ \"classpath\" : [ \".\", \"projectzomboid.jar\" ] }")) : "the stock '.' is dropped";
        assert ("a.jar" + sep + "b.jar").equals(JvmFlags.aotClasspath("{ \"classpath\" : [ \"a.jar\", \"b.jar\" ] }"));
        assert JvmFlags.aotClasspath("{ \"classpath\" : [ \"projectzomboid.jar\", \"classes\" ] }") == null : "another directory: off";
        assert JvmFlags.aotClasspath("{ \"classpath\" : [ \".\" ] }") == null && JvmFlags.aotClasspath("{ }") == null && JvmFlags.aotClasspath(null) == null;
        Path g = Files.createTempDirectory("game");
        try {
            Files.createDirectories(g.resolve("media/x")); Files.writeString(g.resolve("media/x/A.class"), "");
            assert !JvmFlags.looseClasses(g) : "class files under media are game data, not code on '.'";
            Files.createDirectories(g.resolve("zombie/core")); Files.writeString(g.resolve("zombie/core/Core.class"), "");
            assert JvmFlags.looseClasses(g) : "a loose override needs '.': aotCache stays off";
        } finally {
            try (var w = Files.walk(g)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    static void unsignedCopy() throws Exception {
        assert UnsignedJar.isSignatureFile("META-INF/PROJECTZ.SF") && UnsignedJar.isSignatureFile("META-INF/projectz.ec") && UnsignedJar.isSignatureFile("META-INF/X.RSA");
        assert !UnsignedJar.isSignatureFile("META-INF/MANIFEST.MF") && !UnsignedJar.isSignatureFile("META-INF/versions/9/a.SF") && !UnsignedJar.isSignatureFile("a/B.SF");
        Path copy = Path.of("/x/game-unsigned.jar");
        String sep = java.io.File.pathSeparator;
        assert UnsignedJar.swap("projectzomboid.jar", "projectzomboid.jar", copy).equals(copy.toString());
        assert UnsignedJar.swap("a.jar" + sep + "projectzomboid.jar", "projectzomboid.jar", copy).equals("a.jar" + sep + copy);
        Path d = Files.createTempDirectory("unsig");
        try {
            Path src = d.resolve("g.jar"), dst = d.resolve("out/game-unsigned.jar");
            writeJar(src, "one");
            assert UnsignedJar.usable(src, dst, null) : "built";
            assert jarNames(dst).equals(List.of("META-INF/MANIFEST.MF", "a/B.class")) : jarNames(dst);
            assert jarNames(src).contains("META-INF/X.SF") : "the original is untouched";
            long t = Files.getLastModifiedTime(dst).toMillis();
            Thread.sleep(20);
            assert UnsignedJar.usable(src, dst, null) && Files.getLastModifiedTime(dst).toMillis() == t : "current copy is not rebuilt";
            writeJar(src, "two two");
            assert !UnsignedJar.usable(src, dst, "x" + sep + dst) : "stale and this JVM runs from it: not replaced";
            assert Files.getLastModifiedTime(dst).toMillis() == t;
            assert UnsignedJar.usable(src, dst, "projectzomboid.jar") : "stale, not running from it: rebuilt";
            assert jarNames(dst).equals(List.of("META-INF/MANIFEST.MF", "a/B.class"));
            assert !Files.exists(dst.resolveSibling("game-unsigned.jar.tmp"));
            Files.writeString(src, "not a zip");
            assert !UnsignedJar.usable(src, dst, null) : "a broken jar is no copy";
        } finally {
            try (var w = Files.walk(d)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    static void cleanManifestDropsDigestsKeepsHeaders() throws Exception {
        StringBuilder m = new StringBuilder("Manifest-Version: 1.0\r\nMain-Class: zombie.GameWindow\r\nMulti-Release: true\r\n\r\n");
        for (int i = 0; i < 1000; i++) m.append("Name: zombie/C").append(i).append(".class\r\nSHA-256-Digest: AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\r\n\r\n");
        String out = new String(UnsignedJar.cleanManifest(m.toString().getBytes()));
        assert out.length() < 256 && out.contains("Main-Class: zombie.GameWindow") && out.contains("Multi-Release: true") && !out.contains("Digest") : out;
        assert new String(UnsignedJar.cleanManifest("junk".getBytes())).startsWith("Manifest-Version: 1.0") : "unparsable";
    }

    static void usableRebuildsV1Stamp() throws Exception {
        Path d = Files.createTempDirectory("unsigv1");
        try {
            Path src = d.resolve("g.jar"), dst = d.resolve("game-unsigned.jar");
            writeJar(src, "one");
            Files.copy(src, dst);
            Files.writeString(d.resolve("game-unsigned.jar.src"), JvmFlags.fingerprint(src));   // the old stamp form
            assert UnsignedJar.usable(src, dst, null);
            assert Files.readString(d.resolve("game-unsigned.jar.src")).startsWith("v2|") : "rebuilt";
            assert jarNames(dst).equals(List.of("META-INF/MANIFEST.MF", "a/B.class")) : jarNames(dst);
        } finally {
            try (var w = Files.walk(d)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    private static void writeJar(Path f, String body) throws Exception {
        try (var o = new java.util.jar.JarOutputStream(Files.newOutputStream(f))) {
            for (String n : List.of("META-INF/MANIFEST.MF", "META-INF/X.SF", "META-INF/X.EC", "a/B.class")) { o.putNextEntry(new java.util.zip.ZipEntry(n)); o.write(body.getBytes()); o.closeEntry(); }
        }
    }

    private static List<String> jarNames(Path f) throws Exception {
        try (var z = new java.util.zip.ZipFile(f.toFile())) { return z.stream().map(java.util.zip.ZipEntry::getName).sorted().toList(); }
    }

    static void gcWorksOnG1OnlyArrays() {
        String stockWin = "{\n\t\"vmArgs\": [\n\t\t\"-Xmx8g\",\n\t\t\"-XX:+UseG1GC\",\n\t\t\"-XX:MaxGCPauseMillis=5\"\n\t]\n}\n";
        assert JvmJson.apply(stockWin, g1(true, 0, f -> true)).equals(stockWin) : "G1 with the player's own pause target: nothing to add";
        String bare = stockWin.replace(",\n\t\t\"-XX:MaxGCPauseMillis=5\"", "");
        String out = JvmJson.apply(bare, g1(true, 0, f -> true));
        assert out.contains("G1MixedGCCountTarget") && out.contains("MaxGCPauseMillis=12") : "an array that already selects G1 gets the tuned set: " + out;
    }

    static void playerEqualItemSurvivesUndo() {
        String base = "{\n\t\"vmArgs\": [\n\t\t\"-XX:+IgnoreUnrecognizedVMOptions\",\n\t\t\"-XX:+UseZGC\"\n\t]\n}\n";
        String on = JvmJson.apply(base, g1(true, 0, f -> true));
        assert on.split("\"-XX:\\+IgnoreUnrecognizedVMOptions\"").length == 2 : "not added twice: " + on;
        String off = JvmJson.apply(on, JvmFlags.gcEdits("stock", 8, 4, false, 0, 25, f -> true));
        assert off.contains("\"-XX:+IgnoreUnrecognizedVMOptions\"") && off.contains("\"-XX:+UseZGC\"") && !off.contains("pzbutter") : off;
    }

    static void explicitGcWrittenOnce() {
        String base = "{\n\t\"vmArgs\": [\n\t\t\"-XX:+UseZGC\"\n\t]\n}\n";
        String on = JvmJson.apply(base, List.of(JvmFlags.explicitGc(true, f -> true)));
        assert on.contains("\"-XX:+ExplicitGCInvokesConcurrent\"") && JvmJson.apply(on, List.of(JvmFlags.explicitGc(true, f -> true))).equals(on) : on;
        assert JvmJson.apply(on, List.of(JvmFlags.explicitGc(false, f -> true))).equals(base) : "undone";
        String player = base.replace("UseZGC", "DisableExplicitGC");
        assert JvmJson.apply(player, List.of(JvmFlags.explicitGc(true, f -> true))).equals(player) : "the player's own choice stays";
        // DisableExplicitGC blocks only the explicit-GC flag: the compact object headers still go in (Arch Task 9)
        String both = JvmJson.apply(player, List.of(JvmFlags.gcSafetyEdit(true, 25, f -> true), JvmFlags.explicitGc(true, f -> true)));
        assert both.contains("UseCompactObjectHeaders") && !both.contains("-XX:+ExplicitGCInvokesConcurrent") : both;
        String free = JvmJson.apply(base, List.of(JvmFlags.gcSafetyEdit(true, 25, f -> true), JvmFlags.explicitGc(true, f -> true)));
        assert free.split("\"-XX:\\+ExplicitGCInvokesConcurrent\"", -1).length == 2 && free.contains("UseCompactObjectHeaders") : free;   // one flag line (its marker property is another string)
    }

    static void heapLooksAtWholeFile() {
        String j = "{\n\t\"vmArgs\": [\n\t\t\"-Xmx8192m\"\n\t],\n\t\"w\": { \"vmArgs\": [ \"-XX:+UseG1GC\" ] }\n}\n";
        assert JvmJson.apply(j, List.of(JvmJson.heapEdit(32000))).equals(j) : "a player -Xmx anywhere keeps the heap edit out of every array";
        String none = "{\n\t\"vmArgs\": [\n\t\t\"-XX:+UseG1GC\"\n\t],\n\t\"w\": { \"vmArgs\": [ \"-XX:+UseG1GC\" ] }\n}\n";
        String on = JvmJson.apply(none, List.of(JvmJson.heapEdit(32000)));
        assert on.contains("-Xmx16000m");
        assert JvmJson.apply(on, List.of(JvmJson.heapEdit(32000))).equals(on) : "our own heap items do not count as the player's";
    }

    static void flagsKnownToThisJvm() {
        for (String f : JvmFlags.STEADY) assert JvmFlags.knownFlag(f.replaceAll("^-XX:[+-]?", "").replaceAll("=.*", "")) : f;
        assert JvmFlags.knownFlag("AOTCache") && JvmFlags.knownFlag("AOTCacheOutput");
        assert !JvmFlags.knownFlag("NoSuchFlagAtAll");
    }

    static void preflightRefusesBadFlags() {
        assert JvmPreflight.ok(List.of("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=5"), List.of()) : "real flags start the VM";
        assert !JvmPreflight.ok(List.of("-XX:+NoSuchFlagAtAll"), List.of()) : "an unknown flag stops the VM";
        assert JvmPreflight.why.startsWith("exit") && JvmPreflight.why.contains("NoSuchFlagAtAll") : "and the reason says so: " + JvmPreflight.why;
        assert !JvmPreflight.looksRefused("OpenJDK 64-Bit Server VM warning: Attempt to get process group affinity failed: Call not implemented") : "a Wine warning is not a refusal";
        assert JvmPreflight.looksRefused("Error: Could not create the Java Virtual Machine.") : "a start error is";
    }

    static void preflightSeesAotClasspathDirectory() throws Exception {
        if (!JvmFlags.knownFlag("AOTCacheOutput")) return;
        Path jar = Files.createTempFile("self", ".jar");
        Path dir = Files.createTempDirectory("cpdir");
        Files.writeString(dir.resolve("f.txt"), "x");
        try (var o = new java.util.jar.JarOutputStream(Files.newOutputStream(jar)); var in = JvmPreflight.class.getResourceAsStream("/pzbutter/JvmPreflight.class")) {
            o.putNextEntry(new java.util.jar.JarEntry("pzbutter/JvmPreflight.class"));
            o.write(in.readAllBytes());
            o.closeEntry();
        }
        JvmPreflight.selfJar = jar;
        try {
            assert JvmPreflight.ok(List.of("-XX:AOTCacheOutput=/x/y.aot"), List.of()) : "jar only: a cache can be made";
            assert JvmPreflight.ok(List.of("-XX:AOTMode=record", "-XX:AOTConfiguration=/x/no/such/dir/y.config"), List.of()) : "two-step record: the dry run writes its own config file " + JvmPreflight.why;
            assert !JvmPreflight.ok(List.of("-XX:AOTCacheOutput=/x/y.aot"), List.of(dir.toString())) : "a directory on the classpath: no AOT cache";
            assert JvmPreflight.ok(List.of("-Djava.class.path=" + jar, "-XX:AOTCacheOutput=/x/y.aot"), List.of(dir.toString())) : "our override replaces the launcher classpath";
        } finally { JvmPreflight.selfJar = null; Files.delete(dir.resolve("f.txt")); Files.delete(dir); Files.delete(jar); }
    }

    /** wovenJar does not need the AOT cache: the class path alone carries the woven jar first, the game copy behind it. */
    static void wovenWithoutAot() {
        Path woven = Path.of("woven", "woven.jar");
        List<Path> added = new java.util.ArrayList<>();
        String cp = JvmFlags.wovenClasspath("game.jar" + java.io.File.pathSeparator + "other.jar", woven, added);
        assert cp.startsWith(woven + java.io.File.pathSeparator) : cp;
        assert cp.endsWith("game.jar" + java.io.File.pathSeparator + "other.jar") : "the launcher's own entries stay, in order: " + cp;
        assert added.get(0).equals(woven) : added;
        Path zb = Path.of("game", "ZombieBuddy.jar");
        String with = JvmFlags.withZombieBuddy(cp, zb, added);
        assert with.equals(cp + java.io.File.pathSeparator + zb) && added.get(added.size() - 1).equals(zb) : "last, where the agent puts it, and watched for updates: " + with;
        assert JvmFlags.withZombieBuddy(with, zb, added).equals(with) && java.util.Collections.frequency(added, zb) == 1 : "only once";
    }

    /** C-502: the saved copies are in the Zomboid folder; with that folder deleted the game's own jar must still start the game. */
    static void startsWithoutTheSavedJar() throws Exception {
        String sep = java.io.File.pathSeparator;
        Path dir = Files.createTempDirectory("woven502"), game = dir.resolve("projectzomboid.jar");
        try {
            try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(game)); var in = JvmFlagsTest.class.getResourceAsStream("JvmFlagsTest$Started.class")) {
                out.putNextEntry(new java.util.jar.JarEntry("pzbutter/JvmFlagsTest$Started.class")); in.transferTo(out); out.closeEntry();
            }
            String cp = JvmFlags.withGame("gone/woven/woven.jar" + sep + "gone/aot/game-unsigned.jar", game);
            assert cp.endsWith(sep + "projectzomboid.jar") : "last, so nothing loads from it while the copies are there: " + cp;
            assert JvmFlags.withGame(cp, game).equals(cp) : "only once";
            Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx64m", "-Djava.class.path=" + cp, "pzbutter.JvmFlagsTest$Started")
                .directory(dir.toFile()).redirectErrorStream(true).start();
            String said = new String(p.getInputStream().readAllBytes());
            assert p.waitFor() == 0 && said.contains("started") : said;
        } finally { Files.deleteIfExists(game); Files.deleteIfExists(dir); }
    }

    public static final class Started { public static void main(String[] a) { System.out.println("started"); } }

    /** C-309: a saved jar whose manifest lists a mod jar needs that jar on the class path, wovenJarMods or not. */
    static void wovenNeedsModJars() throws Exception {
        Path dir = Files.createTempDirectory("woven309");
        try {
            Path jar = dir.resolve("woven.jar"), list = dir.resolve("woven.txt");
            assert !WovenManifest.needsModJars(jar) : "no manifest: no mod jars";
            Files.writeString(list, "game\tg.jar\nruntime\tr\nclass\ta/B\n");
            assert !WovenManifest.needsModJars(jar) : "game classes only";
            Files.writeString(list, "game\tg.jar\nruntime\tr\nmodjar\t0\tdeadbeef\t/m/Mod.jar\nclass\ta/B\t0\n");
            assert WovenManifest.needsModJars(jar) : "a class that depends on a mod jar";
        } finally { Files.deleteIfExists(dir.resolve("woven.txt")); Files.deleteIfExists(dir); }
    }

    static void preflightDropsOnlyTheBadEdit() throws Exception {
        var saved = JvmJson.preflight;
        Path f = Files.createTempFile("pz64", ".json");
        try {
            Files.writeString(f, ZGC);
            JvmJson.preflight = (flags, cp) -> !flags.contains("-XX:+Bad");
            JvmJson.Edit good = new JvmJson.Edit("good", List.of("-XX:+Fine"), a -> false), bad = new JvmJson.Edit("bad", List.of("-XX:+Bad"), a -> false);
            assert JvmJson.run(f, List.of(good, bad));
            String out = Files.readString(f);
            assert out.contains("-XX:+Fine") && !out.contains("-XX:+Bad") : out;
            assert JvmJson.checked(ZGC, List.of(bad)).get(0).add().isEmpty();
        } finally { JvmJson.preflight = saved; Files.deleteIfExists(f); }
    }

    static void lastKnownGoodKept() throws Exception {
        Path f = Files.createTempFile("pz64", ".json");
        Path good = f.resolveSibling(f.getFileName() + ".pzbutter.good"), bak = f.resolveSibling(f.getFileName() + ".pzbutter.bak");
        try {
            Files.writeString(f, ZGC);
            assert JvmJson.run(f, List.of(new JvmJson.Edit("x", List.of("-XX:+Foo"), a -> false)));
            assert Files.readString(good).equals(ZGC) : "the file that started this JVM is kept as good";
            String once = Files.readString(f);
            JvmJson.run(f, List.of(new JvmJson.Edit("x", List.of(), a -> false)));
            assert Files.readString(good).equals(once) : "the next run keeps what it found, our edit included, because that launch started";
        } finally { Files.deleteIfExists(f); Files.deleteIfExists(good); Files.deleteIfExists(bak); }
    }

    static void sideFromCommandLine() {
        assert Side.serverCommand("zombie.network.GameServer -servername x") && !Side.serverCommand("zombie.gameStates.MainScreenState") && !Side.serverCommand(null);
    }

    static void goodCopyOnlyForOurFiles() throws Exception {
        Path f = Files.createTempFile("pz64", ".json");
        Path good = f.resolveSibling(f.getFileName() + ".pzbutter.good"), bak = f.resolveSibling(f.getFileName() + ".pzbutter.bak");
        try {
            Files.writeString(f, ZGC);
            JvmJson.run(f, List.of(new JvmJson.Edit("x", List.of(), a -> false)));
            assert !Files.exists(good) : "jvmJson off and nothing of ours in the file: nothing is written";
        } finally { Files.deleteIfExists(f); Files.deleteIfExists(good); Files.deleteIfExists(bak); }
    }

    // ---- jitMode ----

    static void directiveJsonExcludesC2() {
        assert JitGovernor.DIRECTIVE.contains("match: \"*.*\"") && JitGovernor.DIRECTIVE.contains("c2: { Exclude: true }");
        assert JitGovernor.wanted("c1play", 64).equals("c1play") && JitGovernor.wanted("auto", 4).equals("c1play") && JitGovernor.wanted("auto", 8).equals("tiered");
        assert JitGovernor.wanted("c2idle", 8).equals("c2idle") && JitGovernor.wanted("tiered", 2).equals("tiered") && JitGovernor.wanted("bogus", 2).equals("tiered");
    }

    static void appliedOnce() {
        JitGovernor.resetForTest();
        int[] n = {0};
        assert JitGovernor.apply("c1play", 8, () -> n[0]++, () -> n[0] += 10);
        assert !JitGovernor.apply("c1play", 8, () -> n[0]++, () -> n[0] += 10) && n[0] == 1;
        JitGovernor.resetForTest();
    }

    static void c2idleNonLinuxInert() throws Exception {
        boolean threw = false;
        try { JitGovernor.checkLinux("Windows 10"); } catch (JitGovernor.Inert e) { threw = true; }
        assert threw : "a Windows JVM (Proton) is inert";
        JitGovernor.checkLinux("Linux");
        JitGovernor.resetForTest();
        assert !JitGovernor.apply("c2idle", 8, () -> {}, () -> { throw new JitGovernor.Inert("not a Linux JVM"); }) : "inert is not applied";
        JitGovernor.resetForTest();
    }

    static void c2idleLateThreads() throws Exception {
        Path d = Files.createTempDirectory("proc");
        try {
            Files.writeString(Files.createDirectory(d.resolve("101")).resolve("comm"), "C2 CompilerThre\n");
            Files.writeString(Files.createDirectory(d.resolve("102")).resolve("comm"), "main\n");
            Files.createDirectory(d.resolve("self"));
            assert JitGovernor.c2Threads(d).equals(List.of(101)) : JitGovernor.c2Threads(d);
            java.util.Set<Integer> done = new java.util.HashSet<>();
            List<Integer> set = new java.util.ArrayList<>();
            assert JitGovernor.idleNew(d, done, t -> set.add(t)) == 1 && set.equals(List.of(101));
            Files.writeString(Files.createDirectory(d.resolve("103")).resolve("comm"), "C2 CompilerThre\n");
            assert JitGovernor.idleNew(d, done, t -> set.add(t)) == 1 && set.equals(List.of(101, 103)) : "a late C2 thread is set once: " + set;
            assert JitGovernor.idleNew(d, done, t -> set.add(t)) == 0 : "nothing new, nothing set";
            Files.writeString(Files.createDirectory(d.resolve("104")).resolve("comm"), "C2 CompilerThre\n");
            assert JitGovernor.idleNew(d, done, t -> false) == 0 : "a refused thread does not count";
        } finally {
            try (var w = Files.walk(d)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    static void failureLeavesJit() {
        JitGovernor.resetForTest();
        assert !JitGovernor.apply("c1play", 8, () -> { throw new IllegalStateException("x"); }, () -> {}) : "a throwing directive is logged, not thrown";
        JitGovernor.resetForTest();
    }
}
