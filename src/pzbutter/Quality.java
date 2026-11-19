package pzbutter;

import java.io.File;

/**
 * qualityGovernor: once a second on the game thread, decide a quality tier from the frame window's p95/p99 and write the
 * tier's vanilla options. Off by default; the player's own values come back at rest, at the main menu and after a crash.
 */
public final class Quality {
    private Quality() {}

    public static final Guard guard = new Guard("qualityGovernor");

    private static final long GRACE_MS = 10_000;
    private static final long INTERVAL_MS = 1000;

    static QualityOptions.Game game;          // the real Core, or a fake in tests; null keeps the governor asleep
    private static QualityOptions.Tracker tracker;
    private static final Governor.State state = new Governor.State();
    private static long worldStartMs = -1;
    private static long nextRunMs;
    private static int lastTier;
    private static File journal;
    private static int targetFps = 60;
    private static boolean scaleBlood = true;
    private static boolean viewpoint;

    static void init() {
        guard.on = guard.arm();
        if (!guard.on) return;
        targetFps = Settings.num("qualityTargetFps", 60, 30, 144);
        scaleBlood = Settings.flag("qualityScaleBlood");
        journal = Dirs.state("quality-baseline.properties");
        game = new CoreGame();
        tracker = new QualityOptions.Tracker();
        viewpoint = QualityOptions.viewpointActive(ThirdParty.modIds.get());
        QualityOptions.Values dirty = QualityJournal.readDirty(journal);
        if (dirty != null) recover(game, journal, dirty);
        Runtime.getRuntime().addShutdownHook(new Thread(Quality::onMainMenu, "PZ Butter quality restore"));
        Log.say("qualityGovernor on: target " + targetFps + " fps, " + (viewpoint ? "Viewpoint active, blood only" : "four vanilla options")
            + (dirty != null ? ", the last session's settings restored" : ""));
    }

    /** Writes the journal's baseline to the game and marks the journal clean. Public for the advice-free start path. */
    static void recover(QualityOptions.Game g, File f, QualityOptions.Values dirty) {
        try {
            if (tracker == null) tracker = new QualityOptions.Tracker();
            tracker.capture(g);
            tracker.apply(g, dirty);
            QualityJournal.write(f, dirty, false);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The world started: capture the player's values and start the grace. Public: called from the load path. */
    public static void onWorldStart() {
        if (!guard.on || game == null) return;
        try {
            tracker = new QualityOptions.Tracker();
            tracker.capture(game);
            state.tier = 0;
            lastTier = 0;
            worldStartMs = System.nanoTime() / 1_000_000;
            nextRunMs = worldStartMs + INTERVAL_MS;
            viewpoint = QualityOptions.viewpointActive(ThirdParty.modIds.get());
        } catch (Throwable t) { guard.fail(t); }
    }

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

    private static void everySecond(long now) {
        if (worldStartMs < 0 || !Governor.shouldRun(guard.on, gamePaused(), hasPlayer(), now - worldStartMs)) return;
        tracker.adopt(game);
        FrameWindow.Stats fs = FrameWindow.last(300);
        if (fs.frames() == 0) return;
        double budget = Governor.budgetMs(targetFps, Caps.refreshHz, capFps());
        String cls = FrameClass.of(fs.p50Ms(), Double.NaN, Double.NaN, Double.NaN, budget, 90, 70);
        int tier = Governor.step(state, fs.p95Ms(), fs.p99Ms(), budget, cls, now);
        if (tier == lastTier) return;
        tracker.apply(game, QualityOptions.target(tracker.baseline(), tier, viewpoint, scaleBlood, 3, 2));
        journalDirty(tier > 0);
        viewpointTier(tier);
        Log.fmt("quality: tier %d -> %d (p95 %s ms, p99 %s ms, budget %s ms, %s)",
            lastTier, tier, Fmt.f1(fs.p95Ms()), Fmt.f1(fs.p99Ms()), Fmt.f1(budget), cls);
        lastTier = tier;
    }

    /** Back at the main menu, or on exit: the player's values come back. Public: called from the menu path and the shutdown hook. */
    public static void onMainMenu() {
        try {
            if (game == null || tracker == null) return;
            if (lastTier > 0) tracker.restore(game);
            if (journal != null) QualityJournal.write(journal, tracker.baseline(), false);
            lastTier = 0;
        } catch (Throwable t) { /* exit path: nothing to gain from counting */ }
    }

    /** Plan 21 fills this with the Viewpoint knob table; called on every tier change. */
    static void viewpointTier(int tier) { }

    private static void journalDirty(boolean dirty) {
        try {
            if (journal != null) QualityJournal.write(journal, tracker.baseline(), dirty);
        } catch (Throwable t) { guard.fail(t); }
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

    private static int capFps() {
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
        lastTier = 0;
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
        state.tier = 0;
        state.down = 0;
        state.up = 0;
        state.holdUntilMs = 0;
        lastTier = 0;
        worldStartMs = nowMs;
        nextRunMs = nowMs + INTERVAL_MS;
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
    }
}
