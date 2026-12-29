package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/** C-521: with PZ Butter's folder gone the guard resets the launcher file and ends the start; else the start goes on. Real child JVMs. */
final class WovenGuardTest {
    private WovenGuardTest() {}

    static void run() throws Exception {
        removed();
        present();
        cannotReset();
    }

    private static final String STOCK = """
        {
        \t"mainClass": "zombie/gameStates/MainScreenState",
        \t"classpath": [
        \t\t".",
        \t\t"projectzomboid.jar"
        \t],
        \t"vmArgs": [
        \t\t"-Dzomboid.steam=1",
        \t\t"-Xmx3072m"
        \t]
        }
        """;

    /** A game folder with a launcher file PZ Butter has edited, its mod folder, its caches and the guard. */
    private static final class Setup implements AutoCloseable {
        final Path dir = Files.createTempDirectory("guard521"), game = dir.resolve("game"), mod = dir.resolve("mods/PZButter"),
            modJar = mod.resolve("42/media/java/common/PZButter.jar"), cache = dir.resolve("cache"), json = game.resolve("ProjectZomboid64.json"),
            woven = cache.resolve("woven/woven.jar"), unsigned = cache.resolve("aot/game-unsigned.jar");
        final String flag, cp;

        Setup() throws Exception {
            for (Path f : new Path[] {modJar, woven, unsigned}) { Files.createDirectories(f.getParent()); Files.writeString(f, "x"); }
            Files.createDirectories(game);
            try (var out = new JarOutputStream(Files.newOutputStream(game.resolve("projectzomboid.jar")));
                    var in = JvmFlagsTest.class.getResourceAsStream("JvmFlagsTest$Started.class")) {
                out.putNextEntry(new JarEntry("pzbutter/JvmFlagsTest$Started.class")); in.transferTo(out); out.closeEntry();
            }
            flag = WovenGuard.install(game, modJar, cache);
            cp = woven + File.pathSeparator + "projectzomboid.jar";
            Files.writeString(json, JvmJson.apply(STOCK, List.of(
                new JvmJson.Edit("heap", List.of("-Xmx6000m"), a -> false, null, a -> a.startsWith("-Xmx")),
                new JvmJson.Edit("aot", List.of("-Djava.class.path=" + cp, flag), a -> false))));
        }

        /** The launcher's start, as far as the guard sees it. harness: no window. */
        String start() throws Exception {
            var p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx64m", "-Djava.awt.headless=true",
                    "-Dpzbutter.harness=1", "-Djava.class.path=" + cp, flag, "pzbutter.JvmFlagsTest$Started")
                .directory(game.toFile()).redirectErrorStream(true).start();
            String said = new String(p.getInputStream().readAllBytes());
            check(p.waitFor() == 0, "exit: " + said);
            return said;
        }

        @Override public void close() { SelfTest.delete(dir.toFile()); }
    }

    private static void removed() throws Exception {
        try (var s = new Setup()) {
            SelfTest.delete(s.mod.toFile());
            String said = s.start(), json = Files.readString(s.json);
            check(said.contains("was removed") && said.contains("Please restart the game now!") && !said.contains("started"), "the start ends with the message: " + said);
            check(!json.contains("pzbutter") && !json.contains("woven") && !json.contains("-Xmx6000m"), "nothing of ours stays: " + json);
            check(json.contains("\"-Xmx3072m\"") && json.contains("\"-Dzomboid.steam=1\""), "the game's own items come back: " + json);
            check(!Files.exists(s.woven) && !Files.exists(s.unsigned), "the caches go");
        }
    }

    private static void present() throws Exception {
        try (var s = new Setup()) {
            String before = Files.readString(s.json), said = s.start();
            check(said.contains("started"), "the game starts: " + said);
            check(Files.readString(s.json).equals(before) && Files.exists(s.woven), "nothing is touched");
            Path guard = s.game.resolve("pzbutter-guard.jar");
            var old = FileTime.fromMillis(1_000_000_000L);
            Files.setLastModifiedTime(guard, old);
            check(WovenGuard.install(s.game, s.modJar, s.cache).equals(s.flag) && Files.getLastModifiedTime(guard).equals(old), "an equal guard is not written again");
        }
    }

    private static void cannotReset() throws Exception {
        try (var s = new Setup()) {
            SelfTest.delete(s.mod.toFile());
            s.json.toFile().setWritable(false);
            String before = Files.readString(s.json), said = s.start();
            check(said.contains("Verify integrity") && !said.contains("started"), "says what to do: " + said);
            check(Files.readString(s.json).equals(before) && Files.exists(s.woven), "nothing is deleted while the launcher still names it");
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("WovenGuardTest: " + what); }
}
