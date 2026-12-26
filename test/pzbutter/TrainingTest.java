package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** aotTraining (Plan 33 I3 / Plan 34 S-WARM Beat): the opt-in training run in a throwaway world. */
final class TrainingTest {
    private TrainingTest() {}

    static void run() throws Exception {
        onlyARecordingLaunchTrains();
        onlyItsOwnWorldIsTouched();
        continueStaysOnThePlayersSave();
        thePlannerRecordsWhileTrainingWaits();
        stepsRunInOrderAndStopOutsideTheTrainingWorld();
        theKeyDoesNotMakeTheJarStale();
        thePlayerOptsInOnce();
        theRunKeepsTheSavedJar();
        Training.reset();
        System.out.println("TrainingTest ok");
    }

    private static final List<String> RECORDING = List.of("-Xmx8g", "-XX:AOTCacheOutput=c.aot"), USING = List.of("-XX:AOTCache=c.aot");

    private static void onlyARecordingLaunchTrains() throws Exception {
        try (var t = new Tmp()) {
            int[] disarmed = {0};
            check(!t.begin(false, RECORDING, false, disarmed), "not asked");
            check(!t.begin(true, USING, false, disarmed), "this launch records nothing: it waits");
            check(JvmFlags.isAotRecording(List.of("-XX:AOTMode=record", "-XX:AOTConfiguration=c.config")) && JvmFlags.isAotRecording(RECORDING) && !JvmFlags.isAotRecording(USING), "one-step and two-step recording alike");
            check(!t.begin(true, RECORDING, true, disarmed), "the launch that saves the woven jar: its recording is thrown away");
            check(disarmed[0] == 0 && Training.overlay("devNewSave") == null, "still waiting, nothing changed");
            check(t.begin(true, RECORDING, false, disarmed), "a recording launch");
            check(disarmed[0] == 1, "one shot: the key is unticked as the run starts, so a crash cannot repeat it");
            String world = Training.overlay("devNewSave");
            check(world.startsWith("PZButterTraining-"), "its own world: " + world);
            check("true".equals(Training.overlay("devAutoContinue")) && "training".equals(Training.overlay("devScene")) && "true".equals(Training.overlay("devSceneQuit"))
                && Integer.parseInt(Training.overlay("devSceneSec")) >= TrainingScene.seconds(), "the scripted run");
            check(world.equals(Settings.raw("devNewSave")), "every settings read sees it");
        }
    }

    /** The guard that keeps a real save safe: Continue pressed first, a server joined, any other world. */
    private static void onlyItsOwnWorldIsTouched() throws Exception {
        for (String[] other : new String[][] {{"2026-11-27_20-35-09", "", ""}, {null, "", ""}, {"=", "client", ""}, {"=", "", "server"}}) {
            try (var t = new Tmp()) {
                t.begin(true, RECORDING, false, new int[1]);
                String own = Training.overlay("devNewSave");
                check(Training.ourWorld(own, false, false), "its own world, single player");
                String loaded = "=".equals(other[0]) ? own : other[0];
                check(!Training.allowWorld(loaded, !other[1].isEmpty(), !other[2].isEmpty()), "refused: " + loaded + " " + other[1] + other[2]);
                check(Training.overlay("devScene") == null && !Training.ourWorld(own, false, false), "cancelled for the rest of the session");
            }
        }
        Training.reset();
        check(Training.allowWorld("any", false, false), "no training: the dev scenes run as before");
    }

    private static void continueStaysOnThePlayersSave() throws Exception {
        try (var t = new Tmp()) {
            Path latest = Files.writeString(t.zomboid.resolve("latestSave.ini"), "2026-11-27_20-35-09\r\nSandbox\r\n");
            t.begin(true, RECORDING, false, new int[1]);
            Files.writeString(latest, "PZButterTraining-1\r\nSandbox\r\n");   // what the game writes
            Training.restoreLatestSave(t.zomboid, t.state);
            check(Files.readString(latest).startsWith("2026-11-27"), "put back");
            Files.writeString(latest, "a newer one the player made");
            Training.restoreLatestSave(t.zomboid, t.state);
            check(Files.readString(latest).equals("a newer one the player made"), "only once");
        }
        try (var t = new Tmp()) {   // no save yet: there is nothing for Continue to open afterwards either
            t.begin(true, RECORDING, false, new int[1]);
            Path latest = Files.writeString(t.zomboid.resolve("latestSave.ini"), "PZButterTraining-1");
            Training.restoreLatestSave(t.zomboid, t.state);
            check(!Files.exists(latest), "removed again");
        }
    }

    private static void thePlannerRecordsWhileTrainingWaits() {
        check(!JvmFlags.usableWhileTraining(true, true, JvmFlags.Aot.USE), "a good cache is dropped so that the next launch records and trains");
        check(JvmFlags.usableWhileTraining(true, true, JvmFlags.Aot.RECORD), "recording now: leave it");
        check(JvmFlags.usableWhileTraining(true, false, JvmFlags.Aot.USE) && !JvmFlags.usableWhileTraining(false, false, JvmFlags.Aot.USE), "not asked: as before");
        Runnable stock = JvmJson.rewrite;
        int[] runs = {0};
        JvmJson.rewrite = () -> runs[0]++;
        try { JvmJson.afterUiWrite("aotTraining"); }
        finally { JvmJson.rewrite = stock; }
        check(runs[0] == 1, "ticking it writes the launcher at once: one restart");
    }

    private static void stepsRunInOrderAndStopOutsideTheTrainingWorld() {
        var log = new ArrayList<String>();
        class A implements SceneDriver.Action {
            final String n;
            A(String n) { this.n = n; }
            @Override public void prepare() { log.add(n + " prepare"); }
            @Override public void settleFrame(long now) { log.add(n + " settle"); }
            @Override public void start() { log.add(n + " start"); }
            @Override public void frame(long now) { log.add(n + " frame"); }
            @Override public void stop() { log.add(n + " stop"); }
        }
        boolean[] ours = {true};
        var ended = new ArrayList<String>();
        var scene = new TrainingScene(List.of(new TrainingScene.Step("a", 0, 10, new A("a")), new TrainingScene.Step("b", 5, 10, new A("b"))), () -> ours[0], ended::add);
        scene.start();
        for (long now : new long[] {1000, 1005, 1010, 1012, 1015, 1020, 1030, 1040}) scene.frame(now);
        check(log.equals(List.of("a prepare", "a start", "a frame", "a stop", "b prepare", "b settle", "b settle", "b start", "b frame", "b stop")), "order: " + log);
        check(ended.isEmpty(), "the scene clock ends it");

        log.clear();
        scene.start();
        scene.frame(0);
        ours[0] = false;
        scene.frame(1);
        scene.frame(100);
        scene.stop();
        check(log.equals(List.of("a prepare", "a start")) && ended.size() == 1, "not our world: no further step acts, not even stop: " + log + " " + ended);
        check(TrainingScene.seconds() >= 180, "60 s of walking, a hot save, a craft, a drive and a horde");
    }

    private static void theKeyDoesNotMakeTheJarStale() throws Exception {
        try (var t = new Tmp()) {
            Path settings = Files.writeString(t.zomboid.resolve("s.properties"), "wovenJar=true\naotTraining=true\n");
            Path jar = t.state.resolve("woven.jar"), list = t.state.resolve("woven.txt");
            WovenManifest.write(jar, list, java.util.Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), settings, t.state.resolve("game.jar"), null);
            Files.writeString(settings, "wovenJar=true\naotTraining=false\n");
            check(WovenManifest.stale(WovenManifest.read(list)) == null, "the run unticks its own key");
        }
    }

    /** The startup cache alone never starts a training run, and the run unticks its key for good: a cache in use is kept (it was dropped at every start). */
    private static void thePlayerOptsInOnce() throws Exception {
        try {
            Settings.load(SelfTest.writeRaw("enabled=true\njvmJson=true\naotCache=true\n"));
            check(!Settings.flag("aotTraining"), "the startup cache does not ask for the training run");
            check(JvmFlags.usableWhileTraining(true, Settings.flag("aotTraining"), JvmFlags.Aot.USE), "its cache stays in use");
            Settings.load(SelfTest.writeRaw("enabled=true\njvmJson=true\naotCache=true\naotTraining=true\n"));
            check(Settings.flag("aotTraining"), "asked for in the file");
            Settings.setFromUi("aotTraining", "false");
            check(!Settings.flag("aotTraining"), "unticked by the run");
        } finally { Settings.load(SelfTest.writeRaw("enabled=true\n")); }
    }

    /** The run holds the scene's settings in memory and unticks its key; a jar saved with other answers for those still serves the next launch. */
    private static void theRunKeepsTheSavedJar() throws Exception {
        try (var t = new Tmp()) {
            Path jar = t.state.resolve("woven.jar"), list = t.state.resolve("woven.txt");
            var keys = java.util.Map.of("aotTraining", "true", "devScene", Settings.effective("devScene"));
            WovenManifest.write(jar, list, java.util.Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), null, t.state.resolve("game.jar"), null, keys);
            t.begin(true, RECORDING, false, new int[1]);
            Settings.load(SelfTest.writeRaw("enabled=true\n"));   // Main loads the settings again, now with the run's on top
            check(Settings.effective("devScene").equals("training"), "the run is on");
            check(WovenManifest.stale(WovenManifest.read(list)) == null, "during the run: " + WovenManifest.stale(WovenManifest.read(list)));
        } finally { Settings.load(SelfTest.writeRaw("enabled=true\n")); }
    }

    private static final class Tmp implements AutoCloseable {
        final Path root, zomboid, state;
        Tmp() throws Exception {
            Training.reset();
            root = Files.createTempDirectory("pzbtrain");
            zomboid = Files.createDirectories(root.resolve("Zomboid"));
            state = Files.createDirectories(root.resolve("training"));
        }
        boolean begin(boolean asked, List<String> args, boolean saving, int[] disarmed) throws Exception {
            return Training.begin(asked, args, saving, zomboid, state, 1, () -> disarmed[0]++);
        }
        @Override public void close() throws Exception {
            Training.reset();
            try (var all = Files.walk(root)) { for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p); }
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("TrainingTest: " + what); }
}
