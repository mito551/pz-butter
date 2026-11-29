package pzbutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

/**
 * aotTraining (Plan 33 I3 and the Plan 34 S-WARM Beat; opt-in, once): a launch that records the AOT cache creates a new world,
 * runs {@link TrainingScene} in it and quits, so the cache's method profiles come from the game's work and not from the main menu.
 * Rules: nothing of the run happens in any other world ({@link #allowWorld}); the key unticks itself as the run starts; the
 * save that Continue opens is put back afterwards. The new world stays in the load list.
 * The run is the dev scene driver, switched on by settings held in memory only ({@link #overlay}).
 */
@On(Threads.Kind.ANY)
public final class Training {
    private Training() {}

    private static final String LATEST = "latestSave.ini", KEPT = "latestSave.kept", NONE = "latestSave.none";

    private static volatile Map<String, String> overlay = Map.of();
    private static volatile String world;

    static void reset() {
        overlay = Map.of();
        world = null;
    }

    /** A setting this launch's training run holds in memory, or null. */
    static String overlay(String key) { return overlay.get(key); }

    /** Premain, after the woven jar's decision. */
    static void preInit() {
        try {
            Path zomboid = Dirs.zomboid().toPath(), state = Dirs.out("training").toPath();
            restoreLatestSave(zomboid, state);   // a run that crashed
            boolean asked = Settings.flag("aotTraining") && Settings.flag("aotCache") && Settings.flag("jvmJson") && !Side.server();
            if (begin(asked, java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments(), WovenJar.mode == WovenJar.Mode.DUMP,
                    zomboid, state, System.currentTimeMillis() / 1000, () -> Settings.setFromUi("aotTraining", "false")))
                Runtime.getRuntime().addShutdownHook(new Thread(() -> restoreLatestSave(zomboid, state), "PZButter-training"));
        } catch (Throwable t) {
            reset();
            Log.say("aotTraining off: " + t);
        }
    }

    /** True when this launch is the training run. A launch that records nothing, or whose recording is discarded, waits. */
    static boolean begin(boolean asked, List<String> jvmArgs, boolean savingTheJar, Path zomboid, Path state, long stamp, Runnable disarm) throws IOException {
        if (!asked) return false;
        if (savingTheJar || jvmArgs.stream().noneMatch(a -> a.startsWith("-XX:AOTCacheOutput="))) {
            Log.say("aotTraining: waiting for a launch that records the AOT cache");
            return false;
        }
        Files.createDirectories(state);
        Path latest = zomboid.resolve(LATEST);   // before the game can write it; without this the run does not start
        if (Files.isRegularFile(latest)) Files.copy(latest, state.resolve(KEPT), StandardCopyOption.REPLACE_EXISTING);
        else Files.writeString(state.resolve(NONE), "");
        disarm.run();
        world = "PZButterTraining-" + stamp;
        overlay = Map.of("devAutoContinue", "true", "devNewSave", world, "devScene", "training", "devSceneSettle", "fixed", "devSceneSettleSec", "20",
            "devSceneSec", String.valueOf(TrainingScene.seconds() + 5), "devSceneQuit", "true", "devRoute", "20,0;40,0;20,0;0,0", "devDriveKmh", "30",
            "devPopulation", "0");
        Log.say("aotTraining: this launch is the training run. It creates the new world " + world + ", plays it for about "
            + (TrainingScene.seconds() + 25) / 60 + " minutes and quits; do not press anything. Your saves are not opened.");
        return true;
    }

    /** True only in the world this run created, in single player. */
    static boolean ourWorld(String loaded, boolean client, boolean server) {
        String own = world;
        return own != null && own.equals(loaded) && !client && !server;
    }

    /** A world was entered: false cancels the run and keeps the scene driver out of it. True when no run is on. */
    static boolean allowWorld(String loaded, boolean client, boolean server) {
        if (world == null && overlay.isEmpty()) return true;
        if (ourWorld(loaded, client, server)) return true;
        overlay = Map.of();
        world = null;
        Log.say("aotTraining: cancelled, the loaded world (" + loaded + ") is not the training world. Nothing was changed in it.");
        return false;
    }

    /** Puts back the save Continue opened before the run, once. */
    static void restoreLatestSave(Path zomboid, Path state) {
        try {
            Path kept = state.resolve(KEPT), none = state.resolve(NONE);
            if (Files.isRegularFile(kept)) Files.move(kept, zomboid.resolve(LATEST), StandardCopyOption.REPLACE_EXISTING);
            else if (Files.deleteIfExists(none)) Files.deleteIfExists(zomboid.resolve(LATEST));
        } catch (IOException io) {
            Log.say("aotTraining: " + LATEST + " not restored: " + io);
        }
    }
}
