package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class AotAssembleTest {
    static void run() throws Exception {
        Path d = Files.createTempDirectory("aot asm");
        try {
            createArgsQuoteAndKeepOnlyShapeFlags(d);
            createAcceptsARecordingMadeWithJitSteady(d);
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
        for (String want : List.of("-XX:+UseG1GC", "UseCompactObjectHeaders", "G1HeapRegionSize=4m", "-XX:-AOTClassLinking", "--add-opens=a/b", "-Xmx1024m", "-XX:AOTMode=create",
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
