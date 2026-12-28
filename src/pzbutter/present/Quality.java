package pzbutter;

import java.io.File;

/**
 * qualityGovernor: once a second on the game thread, decide a quality tier from the frame window's p95/p99 and write the
 * tier's vanilla options. Off by default; the player's own values come back at rest, at the main menu and after a crash.
 */
public final class Quality {
    private Quality() {}

    public static final Guard guard = new Guard("qualityGovernor", Quality::onTripRestore);
    static { FrameEnd.join(guard, now -> onFrame()); }

    private static final long INTERVAL_MS = 1000;

    static QualityOptions.Game game;          // the real Core, or a fake in tests; null keeps the governor asleep
    private static QualityOptions.Tracker tracker;
    private static QualityOptions.Values pending;   // a dirty journal's baseline, written once the game has read its own
    private static final Governor.State state = new Governor.State();
    private static long worldStartMs = -1;
    private static long nextRunMs;
    private static int lastTier;
    private static File journal;
    private static int targetFps = 60;
    private static boolean scaleBlood = true;
    private static boolean viewpoint;

    static void init() {
        PressureLadder.guard.arm();   // Plan 38 T23
        guard.on = guard.arm();
        if (!guard.on) return;
        targetFps = Settings.num("qualityTargetFps");
        state.verify = Settings.flag("qualityVerifySteps");
        scaleBlood = Settings.flag("qualityScaleBlood");
        journal = Dirs.state("quality-baseline.properties");
        game = new CoreGame();
        tracker = new QualityOptions.Tracker();
        viewpoint = QualityOptions.viewpointActive(Targets.modIds.get());
        // Not here: this runs at premain, before Core.loadOptions() has read the player's file, so a write now lands on
        // a default Core and is overwritten. The journal is kept and applied when the world starts.
        pending = QualityJournal.readDirty(journal);
        Threads.onExit(Quality::onMainMenu, "PZ Butter quality restore");
        Log.say("qualityGovernor on: target " + targetFps + " fps, " + (viewpoint ? "Viewpoint active, blood only" : "four vanilla options and the lighting rate")
            + (pending != null ? ", a crash left the settings reduced; they come back when a world loads" : ""));
    }

    /** Writes a journal baseline to the game, then makes it the tracked baseline and marks the journal clean. */
    static void recover(QualityOptions.Game g, File f, QualityOptions.Values dirty) {
        try {
            if (tracker == null) tracker = new QualityOptions.Tracker();
            tracker.capture(g);
            tracker.apply(g, dirty);
            tracker.capture(g);
            QualityJournal.write(f, tracker.baseline(), false);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The world started: capture the player's values and start the grace. Public: called from the load path. */
    public static void onWorldStart() {
        if (!guard.on || game == null) return;
        try {
            tracker = new QualityOptions.Tracker();
            tracker.capture(game);
            // A session that crashed while reduced left the journal dirty and the options reduced in options.ini:
            // put the player's baseline back now that the game has read its own file, then make it the baseline so
            // the reduced values are never captured as the player's choice.
            if (pending != null) {
                tracker.apply(game, pending);
                tracker.capture(game);
                pending = null;
                QualityJournal.write(journal, tracker.baseline(), false);
                Log.say("quality: the last session's settings are back");
            }
            startTiers(System.nanoTime() / 1_000_000);
            viewpoint = QualityOptions.viewpointActive(Targets.modIds.get());
        } catch (Throwable t) { guard.fail(t); }
    }

    /** A new world starts at tier 0 with no memory of the last world's failed tier. */
    private static void startTiers(long nowMs) {
        state.tier = 0;
        state.down = 0;
        state.up = 0;
        state.holdUntilMs = 0;
        state.failedTier = -1;
        state.verifyFrom = -1;
        state.uselessSteps = 0;
        state.parkedUntilMs = 0;
        lastTier = 0;
        worldStartMs = nowMs;
        nextRunMs = nowMs + INTERVAL_MS;
    }

    /** The governor currently has the quality lowered (zombieAnimDistantUnderLoad). */
    static boolean underLoad() { return guard.on && lastTier > 0; }

    static int tier() { return lastTier; }

    /** Every frame on the game thread: one compare on the fast path. */
    public static void onFrame() {
        if (!guard.on || game == null) return;
        try {
            long now = System.nanoTime() / 1_000_000;
            if (now < nextRunMs) return;
            nextRunMs = now + INTERVAL_MS;
            everySecond(now);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static boolean lastFast;

    private static QualityOptions.Values target(int tier, boolean fast) {
        return QualityOptions.target(tracker.baseline(), tier, viewpoint, scaleBlood, 3, 2, fast);
    }

    /** Over 40 km/h: the picture moves too fast for light steps to be seen. */
    private static boolean inFastCar() {
        if (playerForTest != null) return false;
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
        zombie.vehicles.BaseVehicle v = p == null ? null : p.getVehicle();
        return v != null && Math.abs(v.getCurrentSpeedKmHour()) > 40f;
    }

    private static void everySecond(long now) {
        if (worldStartMs < 0 || !Governor.shouldRun(guard.on, gamePaused(), hasPlayer(), now - worldStartMs)) return;
        tracker.adopt(game);
        FrameWindow.Stats fs = FrameWindow.last(Governor.WINDOW_FRAMES);
        if (fs.frames() == 0) return;
        double budget = Governor.budgetMs(targetFps, DisplayPolicy.refreshHz, capFps());
        int tier = Governor.step(state, fs.p95Ms(), fs.p99Ms(), budget, now);
        if (tier > lastTier && !(PressureLadder.mayLower() && PressureLadder.mayDown("quality")) || tier < lastTier && !PressureLadder.mayUp("quality")) { state.tier = lastTier; return; }
        boolean fast = tier > 0 && inFastCar();
        if (tier == lastTier && fast == lastFast) return;
        lastFast = fast;
        if (tier == lastTier) { tracker.apply(game, target(tier, fast)); return; }
        int was = lastTier;
        // Dirty and recorded before the options move: a throw between these lines must not leave lastTier saying 0
        // with the player's options already reduced, because onMainMenu only restores when lastTier > 0.
        journalDirty(tier > 0);
        lastTier = tier;
        tracker.apply(game, target(tier, fast));
        viewpointTier(tier);
        Log.fmt("quality: tier %d -> %d (p95 %s ms, p99 %s ms, budget %s ms, bound %s)",
            was, tier, Fmt.f1(fs.p95Ms()), Fmt.f1(fs.p99Ms()), Fmt.f1(budget), boundName(FrameFeed.bound));
    }

    /** Back at the main menu, or on exit: the player's values come back. Public: called from the menu path and the shutdown hook. */
    public static void onMainMenu() {
        try {
            if (game == null || tracker == null) return;
            if (lastTier > 0) {
                tracker.restore(game);
                viewpointTier(0);
            }
            if (journal != null) QualityJournal.writeIfChanged(journal, tracker.baseline(), false);
            lastTier = 0;
        } catch (Throwable t) { /* exit path: nothing to gain from counting */ }
    }

    /** The game writes its options file, which it does in the middle of a game too: the player's own values go into it. Public (both): the hook calls them. */
    public static void beforeSave() {
        try {
            LoadScreen.boostRate(false);
            if (lastTier > 0) tracker.restore(game);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The options file is written: the lowered values again. */
    public static void afterSave() {
        try {
            if (lastTier > 0) tracker.apply(game, target(lastTier, lastFast));
            LoadScreen.boostRate(true);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The gate tripped while the options may be reduced: put the player's values back before it goes quiet. */
    private static void onTripRestore() { onMainMenu(); }

    /** Set by PZButter_Viewpoint (VPMC 2/3/5): Viewpoint's own live settings follow the tier. Null without it. */
    public static volatile java.util.function.IntConsumer viewpointKnobs;

    /** Called on every tier change, and with 0 when the player's values come back. Game thread. */
    static void viewpointTier(int tier) {
        java.util.function.IntConsumer k = viewpointKnobs;
        if (k == null) return;
        try { k.accept(tier); } catch (Throwable t) { guard.fail(t); }
    }

    private static void journalDirty(boolean dirty) {
        try {
            if (journal != null) QualityJournal.writeIfChanged(journal, tracker.baseline(), dirty);
        } catch (Throwable t) { guard.fail(t); }
    }

    static String boundName(int bound) {
        return switch (bound) {
            case FrameFeed.GPU -> "GPU";
            case FrameFeed.MAIN -> "MAIN";
            case FrameFeed.RCPU -> "RCPU";
            default -> "BALANCED";
        };
    }

    private static boolean gamePaused() {
        if (pausedForTest != null) return pausedForTest;
        try { return zombie.GameTime.instance != null && zombie.GameTime.instance.isGamePaused(); }
        catch (Throwable t) { return false; }
    }

    private static boolean hasPlayer() {
        if (playerForTest != null) return playerForTest;
        try { return zombie.characters.IsoPlayer.getInstance() != null; }
        catch (Throwable t) { return false; }
    }

    static int capFps() {
        try {
            int fps = zombie.core.PerformanceSettings.getLockFPS();
            return fps <= 0 || fps > 1000 ? 0 : fps;
        } catch (Throwable t) { return 0; }
    }

    // ---- test seams ----

    static void resetForTest(QualityOptions.Game g) {
        game = g;
        tracker = g == null ? null : new QualityOptions.Tracker();
        guard.on = g != null;
        state.tier = 0;
        state.down = 0;
        state.up = 0;
        state.holdUntilMs = 0;
        state.failedTier = -1;
        lastTier = 0;
        pending = null;
        worldStartMs = -1;
        nextRunMs = 0;
        journal = null;
        viewpoint = false;
        pausedForTest = g == null ? null : Boolean.FALSE;
        playerForTest = g == null ? null : Boolean.TRUE;
    }

    private static Boolean pausedForTest, playerForTest;

    static void journalForTest(File f) { journal = f; }

    static void guardOffForTest() { guard.on = false; }

    static void onWorldStartForTest(long nowMs) {
        if (game == null) return;
        tracker = new QualityOptions.Tracker();
        tracker.capture(game);
        startTiers(nowMs);
    }

    static void onFrameForTest(long nowMs) {
        if (game == null) return;
        if (nowMs < nextRunMs) return;
        nextRunMs = nowMs + INTERVAL_MS;
        everySecond(nowMs);
    }

    static int tierForTest() { return state.tier; }

    /** The real options, through zombie.core.Core's public accessors. */
    private static final class CoreGame implements QualityOptions.Game {
        private static zombie.core.Core core() { return zombie.core.Core.getInstance(); }
        public int blood() { return core().getOptionBloodDecals(); }
        public void blood(int v) { core().setOptionBloodDecals(v); }
        public int bloodMax() { return 10; }   // Core.newOption("bloodDecals", 0, 10, 10): min 0, max 10
        public int puddles() { return core().getPerfPuddles(); }
        public void puddles(int v) { core().setPerfPuddles(v); }
        public int skybox() { return core().getPerfSkybox(); }
        public void skybox(int v) { core().setPerfSkybox(v); }
        public boolean reflections() { return core().getPerfReflections(); }
        public void reflections(boolean v) { core().setPerfReflections(v); }
        public int lighting() { return LoadScreen.lightingFps(); }
        public void lighting(int v) { LoadScreen.lightingFps(v); }   // not setLightingFPS: it prints a line each time
    }
}
