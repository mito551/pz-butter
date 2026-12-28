package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** A top-level class (so it is the nest host) that an agent redefines while in use, with a lambda in its nested class. */
final class AotHole {
    public static void main(String[] a) { System.out.println("hole " + In.five()); }
    static final class In { static int five() { java.util.function.IntSupplier s = () -> 5; return s.getAsInt(); } }
    static final class Redefine {
        public static void premain(String a, java.lang.instrument.Instrumentation i) throws Exception {
            Class<?> c = Class.forName("pzbutter.AotHole");
            try (var in = ClassLoader.getSystemResourceAsStream("pzbutter/AotHole.class")) { i.redefineClasses(new java.lang.instrument.ClassDefinition(c, in.readAllBytes())); }
        }
    }
}

final class AotAssembleTest {
    static void run() throws Exception {
        Path d = Files.createTempDirectory("aot asm");
        try {
            createArgsQuoteAndKeepOnlyShapeFlags(d);
            createAcceptsARecordingMadeWithJitSteady(d);
            createFindsTheAgentsClasses(d);
            noCacheThatKillsTheJvm(d);
            pendingOnlyWhenConfigWaits(d);
            assembleRunsOnceAndRenames(d);
            jsonTopArrayOnlyAndSmallMarker();
            twoStepRecordFlags();
        } finally {
            try (var w = Files.walk(d)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
        System.out.println("AotAssembleTest ok");
    }

    static void createArgsQuoteAndKeepOnlyShapeFlags(Path d) throws Exception {
        List<String> jvm = List.of("-Xmx8g", "-XX:+UseG1GC", "-XX:+UseCompactObjectHeaders", "-XX:G1HeapRegionSize=4m", "-XX:-AOTClassLinking", "--add-opens=a/b=ALL-UNNAMED",
            "-javaagent:x.jar", "-agentlib:jdwp", "-XX:StartFlightRecording=x", "-Xlog:gc*:file=g", "-XX:AOTMode=record", "-XX:AOTConfiguration=old", "-XX:MaxGCPauseMillis=5");
        String a = Files.readString(AotAssemble.writeCreateArgs(d, d.resolve("c.config.busy"), d.resolve("c.aot"), jvm, "C:\\my game\\a.jar;b.jar"));
        for (String want : List.of("-XX:+UseG1GC", "UseCompactObjectHeaders", "G1HeapRegionSize=4m", "-XX:-AOTClassLinking", "--add-opens=a/b", "--add-modules=java.instrument", "--add-modules=jdk.jfr", "-Xmx1024m", "-XX:AOTMode=create",
                "c.config.busy", "c.aot.tmp", "c.aot.create.log", "\"-Djava.class.path=C:\\\\my game\\\\a.jar;b.jar\""))
            assert a.contains(want) : want + " missing: " + a;
        for (String not : List.of("-Xmx8g", "-javaagent", "-agentlib", "FlightRecording", "Xlog:gc", "=record", "=old", "MaxGCPause")) assert !a.contains(not) : not + " kept: " + a;
    }

    /** Two real JVMs: the create run must take a recording made with the flags jitSteady writes into the launcher. */
    static void createAcceptsARecordingMadeWithJitSteady(Path d) throws Exception {
        Path p = Files.createTempDirectory(d, "real"), jar = p.resolve("empty.jar"), config = p.resolve("client.aot.config"), cache = p.resolve("client.aot");
        try (var z = new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) { z.putNextEntry(new java.util.zip.ZipEntry("x")); }
        List<String> game = new java.util.ArrayList<>(List.of("-XX:+UseG1GC", "-XX:+UseCompactObjectHeaders", "-XX:-AOTClassLinking"));
        game.addAll(JvmFlags.STEADY);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<String> rec = new java.util.ArrayList<>(List.of(java, "-Djava.class.path=" + jar, "-Xmx256m", "-XX:AOTMode=record", "-XX:AOTConfiguration=" + config));
        rec.addAll(game); rec.add("-version");
        exec(p, rec);
        assert Files.isRegularFile(config) : "no recording: " + Files.readString(p.resolve("out"));
        exec(p, List.of(java, "@" + AotAssemble.writeCreateArgs(p, config, cache, game, jar.toString())));
        assert Files.isRegularFile(p.resolve("client.aot.tmp")) : "the create run refused the recording: " + Files.readString(p.resolve("out"));
    }

    static final class Agent { public static void premain(String a) { } }
    static class Lib { }
    static final class App {
        static Lib make(boolean child) { return child ? new Child() : null; }
        public static void main(String[] a) { System.out.println("made " + make(a.length > 0) + App.class.getDeclaredMethods().length); }
    }
    static final class Child extends Lib { }

    /** Real JVMs: like the mods with ZombieBuddy's ByteBuddy, a class on the class path uses one that only the agent brings. The cache is built and used. */
    static void createFindsTheAgentsClasses(Path d) throws Exception {
        Path p = Files.createTempDirectory(d, "agent"), app = p.resolve("app.jar"), agent = p.resolve("agent.jar"), config = p.resolve("client.aot.config");
        jar(app, null, App.class, Child.class);
        jar(agent, Agent.class.getName(), Agent.class, Lib.class);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString(), cp = JvmFlags.withZombieBuddy(app.toString(), agent, new java.util.ArrayList<>());
        List<String> game = List.of("-XX:+UseG1GC", "-XX:-AOTClassLinking", "-javaagent:" + agent, "-XX:StartFlightRecording=filename=" + p.resolve("x.jfr"));
        List<String> rec = new java.util.ArrayList<>(List.of(java, "-Djava.class.path=" + cp, "-Xmx256m", "-XX:AOTMode=record", "-XX:AOTConfiguration=" + config));
        rec.addAll(game); rec.add(App.class.getName());
        exec(p, rec);
        assert Files.isRegularFile(config) : "no recording: " + Files.readString(p.resolve("out"));
        exec(p, List.of(java, "@" + AotAssemble.writeCreateArgs(p, config, p.resolve("client.aot"), game, cp)));
        String out = Files.readString(p.resolve("out"));
        assert Files.isRegularFile(p.resolve("client.aot.tmp")) && !out.contains("[error]") : "the build: " + out;
        List<String> use = new java.util.ArrayList<>(List.of(java, "-Djava.class.path=" + cp, "-Xmx256m", "-XX:AOTMode=on", "-XX:AOTCache=" + p.resolve("client.aot.tmp"), "-Xlog:class+load"));
        use.addAll(game); use.add(App.class.getName());
        exec(p, use);
        out = Files.readString(p.resolve("out"));
        assert out.contains("made null") && out.lines().anyMatch(l -> l.contains(App.class.getName() + " source: shared objects file")) : "not served from the cache: " + out.lines().filter(l -> l.contains("App") || l.contains("rror")).toList();
    }


    /**
     * R-429: with class linking JDK 25 leaves a hole in the cache for a class that was redefined while recording and whose nested class has a lambda,
     * and every start with that cache dies before main. The build must leave no hole, and a cache that kills the JVM must not be taken.
     */
    static void noCacheThatKillsTheJvm(Path d) throws Exception {
        Path p = Files.createTempDirectory(d, "hole"), app = p.resolve("app.jar"), agent = p.resolve("agent.jar"), config = p.resolve("client.aot.config"), tmp = p.resolve("client.aot.tmp");
        jar(app, null, AotHole.class, AotHole.In.class);
        jar(agent, AotHole.Redefine.class.getName(), AotHole.Redefine.class);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString(), cp = app.toString();
        List<String> game = List.of("-XX:+UseG1GC", "-javaagent:" + agent);
        List<String> rec = new java.util.ArrayList<>(List.of(java, "-Djava.class.path=" + cp, "-Xmx256m", "-XX:AOTMode=record", "-XX:AOTConfiguration=" + config));
        rec.addAll(game); rec.add(AotHole.class.getName());
        exec(p, rec);
        assert Files.isRegularFile(config) : "no recording: " + Files.readString(p.resolve("out"));

        Path args = AotAssemble.writeCreateArgs(p, config, p.resolve("client.aot"), game, cp);
        assert AotAssemble.create(p) == 0 : "the build or its trial start failed: " + Files.readString(p.resolve("aot-create.out"));
        List<String> use = new java.util.ArrayList<>(List.of(java, "-Djava.class.path=" + cp, "-Xmx256m", "-XX:AOTMode=on", "-XX:AOTCache=" + tmp, "-Xlog:aot", "-XX:ErrorFile=" + p.resolve("use.err")));
        use.addAll(game); use.add(AotHole.class.getName());
        exec(p, use);
        String out = Files.readString(p.resolve("out"));
        assert out.contains("hole 5") && out.contains("Using AOT-linked classes: true") : "the linked cache does not start: " + out;

        Files.delete(tmp);
        Files.write(args, Files.readAllLines(args).stream().filter(l -> !l.contains("AOTInvokeDynamicLinking")).toList());
        int rc = AotAssemble.create(p);
        assert Files.isRegularFile(tmp) : "the build itself still works: " + Files.readString(p.resolve("aot-create.out"));
        assert rc != 0 : "a cache with a hole was accepted (or this JDK no longer makes one: then lambdas can be linked again)";
    }

    private static void jar(Path jar, String premain, Class<?>... classes) throws Exception {
        var m = new java.util.jar.Manifest();
        m.getMainAttributes().putValue("Manifest-Version", "1.0");
        if (premain != null) m.getMainAttributes().putValue("Premain-Class", premain);
        m.getMainAttributes().putValue("Can-Redefine-Classes", "true");
        try (var z = new java.util.jar.JarOutputStream(Files.newOutputStream(jar), m)) {
            for (Class<?> c : classes) {
                String n = c.getName().replace('.', '/') + ".class";
                z.putNextEntry(new java.util.zip.ZipEntry(n));
                try (var in = c.getClassLoader().getResourceAsStream(n)) { in.transferTo(z); }
                z.closeEntry();
            }
        }
    }

    private static void exec(Path p, List<String> cmd) throws Exception {
        Process r = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(p.resolve("out").toFile()).start();
        assert r.waitFor(60, java.util.concurrent.TimeUnit.SECONDS) : "still running: " + cmd;
    }

    static void pendingOnlyWhenConfigWaits(Path d) throws Exception {
        Path p = Files.createTempDirectory(d, "p");
        assert !AotAssemble.pending(p);
        Files.writeString(p.resolve("client.aot.config"), "x");
        assert !AotAssemble.pending(p) : "no create args: nothing can build it";
        Files.writeString(p.resolve("aot-create.args"), "x");
        assert AotAssemble.pending(p);
        Files.move(p.resolve("client.aot.config"), p.resolve("client.aot.config.busy"));
        assert AotAssemble.pending(p) : "an assembly under way counts";
        Files.setLastModifiedTime(p.resolve("client.aot.config.busy"), java.nio.file.attribute.FileTime.fromMillis(0));
        assert !AotAssemble.pending(p) : "a long-dead one does not";
    }

    static void assembleRunsOnceAndRenames(Path d) throws Exception {
        Path p = Files.createTempDirectory(d, "a");
        int[] runs = {0};
        AotAssemble.Runner ok = dir -> { runs[0]++; Files.writeString(dir.resolve("client.aot.tmp"), "cache"); return 0; };
        AotAssemble.assemble(p, ok);
        assert runs[0] == 0 : "no config, no run";
        Files.writeString(p.resolve("client.aot.config"), "x");
        AotAssemble.assemble(p, ok);
        AotAssemble.assemble(p, ok);
        assert runs[0] == 1 && Files.readString(p.resolve("client.aot")).equals("cache") : runs[0];
        assert !Files.exists(p.resolve("client.aot.config")) && !Files.exists(p.resolve("client.aot.config.busy")) && !Files.exists(p.resolve("client.aot.tmp"));
        Files.delete(p.resolve("client.aot"));
        Files.writeString(p.resolve("client.aot.config"), "x");
        AotAssemble.assemble(p, dir -> { Files.writeString(dir.resolve("client.aot.tmp"), "half"); return 1; });
        assert !Files.exists(p.resolve("client.aot")) && !Files.exists(p.resolve("client.aot.tmp")) && !Files.exists(p.resolve("client.aot.config.busy")) : "a failed run leaves no cache and no claim";
    }

    static void jsonTopArrayOnlyAndSmallMarker() {
        StringBuilder cp = new StringBuilder("projectzomboid.jar");
        for (int i = 0; i < 100; i++) cp.append(";C:\\\\Steam\\\\workshop\\\\content\\\\108600\\\\").append(i).append("\\\\mod.jar");
        String json = "{\n\t\"vmArgs\": [\n\t\t\"-Xmx4g\"\n\t],\n\t\"windows\": { \"10\": { \"vmArgs\": [ \"-XX:+UseZGC\" ] } }\n}\n";
        JvmJson.Edit e = JvmFlags.aotEdit(JvmFlags.Aot.USE, Path.of("/x/client.aot"), true, cp.toString());
        String on = JvmJson.apply(json, List.of(e));
        assert on.split("\"-Djava.class.path=").length == 2 : "one classpath only";
        assert on.contains("\"-XX:+UseZGC\" ] }") : "the platform array is left alone: " + on;
        int m = on.indexOf("\"-Dpzbutter.aot="), end = on.indexOf('"', m + 1);
        assert end - m < 150 : "marker " + (end - m);
        assert JvmJson.apply(on, List.of(e)).equals(on) : "stable";
        assert JvmJson.apply(on, List.of(JvmFlags.aotEdit(JvmFlags.Aot.LOOSE, Path.of("/x/client.aot"), true, "x.jar"))).equals(json) : "undone byte for byte";
        String player = json.replace("\"-XX:+UseZGC\"", "\"-Djava.class.path=mine.jar\"");
        assert JvmJson.apply(player, List.of(e)).equals(player) : "a player's classpath in a platform array keeps us out of the top one";
    }

    static void twoStepRecordFlags() {
        Path c = Path.of("/x/client.aot");
        List<String> r = JvmFlags.aotEdit(JvmFlags.Aot.RECORD, c, true, "a.jar", true).add();
        assert r.equals(List.of("-Djava.class.path=a.jar", "-XX:AOTMode=record", "-XX:AOTConfiguration=" + c + ".config", "-XX:-AOTClassLinking", "-Xlog:aot=info:file=" + c + ".record.%p.log")) : r;
        assert JvmFlags.aotEdit(JvmFlags.Aot.USE, c, true, "a.jar", true).add().equals(List.of("-Djava.class.path=a.jar", "-XX:AOTCache=" + c));
    }
}
