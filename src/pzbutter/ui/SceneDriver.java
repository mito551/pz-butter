package pzbutter;

import java.nio.file.Path;

/**
 * Dev: scene clock (stand/walk/drive/pan/ui/training), weather/time/wind/teleport/wounds, population spawning,
 * and window marks behind one {@link SceneWorld} seam. Off by default; gated on Settings.enabled and devScene != off.
 */
public final class SceneDriver {
    private SceneDriver() {}

    public static final Guard guard = new Guard("devScene");

    public enum Phase { IDLE, SETTLE, WINDOW, DONE }

    /** The action a concrete scene performs. */
    public interface Action {
        default void prepare() { }
        /** Each settle frame after prepare(). */
        default void settleFrame(long nowMs) { }
        void start();
        void frame(long nowMs);
        void stop();
    }

    /** Single cohesive seam to the game world (tests substitute a fake). */
    public static volatile SceneWorld world = SceneWorld.LIVE;

    public static volatile Action action;

    /** Every per-run mutable value; resetForTest() replaces the whole object, so a field cannot be left behind. */
    private static final class RunState {
        volatile Phase phase = Phase.IDLE;
        volatile boolean worldReady, sceneSet, populationSpawned, weatherApplied, prepared, devSceneQuit, devReenter;
        volatile long readyMs, quitAtMs;
        volatile int populationSpawnCount;
        long watchMs;
        /** The scene player's cheat set, when god mode did not take. */
        volatile Object godCheats;
        int settleSec = 20, sceneSec = 60;
        boolean settleAuto, autoSettled;
        long autoStartAtMs, windowStartMs, lastSettleCheckMs, stableSec, lastStatesStep = -1, nextZoomMs, nextIsoMs;
        float zoomLogged = -1;
    }

    private static volatile RunState state = new RunState();


    static void init() {
        guard.on = !"off".equalsIgnoreCase(Settings.text("devScene"));   // C-383: a stock arm runs the scene too (devScene is a DEV key, allowed when disabled)
        state.sceneSet = guard.on;
        state.devSceneQuit = Settings.flag("devSceneQuit");
        state.devReenter = Settings.flag("devReenter");
        state.settleSec = Settings.num("devSceneSettleSec");
        state.sceneSec = Math.max(1, Settings.num("devSceneSec"));
        state.settleAuto = "auto".equalsIgnoreCase(Settings.text("devSceneSettle"));
        if (!guard.on) return;
        Log.say("devScene: " + Settings.text("devScene") + " settle=" + state.settleSec + " scene=" + state.sceneSec);
        String scene = Settings.text("devScene");
        if ("walk".equalsIgnoreCase(scene)) action = new SceneWalk();
        else if ("drive".equalsIgnoreCase(scene)) action = new SceneDrive();
        else if ("pan".equalsIgnoreCase(scene)) action = new ScenePan();
        else if ("training".equalsIgnoreCase(scene)) action = TrainingScene.game();
        else if ("stand".equalsIgnoreCase(scene) && !Settings.text("devSceneShotName").isEmpty()) action = new SceneStill();
        else if ("ui".equalsIgnoreCase(scene) || "map".equalsIgnoreCase(scene) || "horse".equalsIgnoreCase(scene) || "hop".equalsIgnoreCase(scene)) action = new SceneUi(scene.toLowerCase());
    }

    public static Phase phase() { return state.phase; }
    public static boolean sceneSet() { return state.sceneSet; }

    public static void resetForTest() {
        guard.on = false;
        guard.rearm();
        state = new RunState();
        world = SceneWorld.LIVE;
        action = null;
        DevAutoBoot.resetForTest();
    }

    /** The scene player's cheat set: PlayerCheats.isSet answers true for GOD_MODE on this object only (DevPatches.GodModeSet). */
    public static Object godCheats() { return state.godCheats; }

    static Phase autoPhase(boolean settled, long winStartMs, long nowMs, double sSec) {
        if (!settled || winStartMs == 0) return Phase.SETTLE;
        return nowMs - winStartMs < (long) sSec * 1000L ? Phase.WINDOW : Phase.DONE;
    }

    public static Phase phaseAt(long sinceReadyMs, int settleS, int sceneS) {
        long settleMs = (long) settleS * 1000L;
        long endMs = settleMs + (long) sceneS * 1000L;
        if (sinceReadyMs < settleMs) return Phase.SETTLE;
        if (sinceReadyMs < endMs) return Phase.WINDOW;
        return Phase.DONE;
    }

    public static void onWorldReady() {
        ZbAccess.audit("world");
        if (Training.overlay("devNewSave") != null
                && !Training.allowWorld(GameCompat.saveWorld(), world.isMultiplayer(), false)) {
            guard.on = false;
            state.sceneSet = false;
            DevAutoBoot.disable();
            state.devSceneQuit = false;
            return;
        }
        DevMarks.writeAt("world.ready", System.currentTimeMillis());
        try {
            if (action != null && state.phase != Phase.IDLE && state.phase != Phase.DONE) {
                try { action.stop(); } catch (Throwable t) { guard.fail(t); }
            }
            try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
            state.phase = Phase.IDLE;
            state.worldReady = true;
            state.populationSpawned = false;
            state.weatherApplied = false;
            state.prepared = false;
            state.readyMs = 0;
            state.quitAtMs = 0;
        } catch (Throwable t) { guard.fail(t); }
    }

    @Guarded("guard")
    public static void onWorldExit() {
        if (state.sceneSet && state.worldReady && state.phase != Phase.IDLE && state.phase != Phase.DONE) end("left world");
        state.worldReady = false;
        DevAutoBoot.leftWorld();
    }

    private static void prepareAction(long nowMs) {
        state.prepared = true;
        if (action == null) return;
        try { action.prepare(); } catch (Throwable t) { guard.fail(t); end("prepare failed", nowMs); }
    }

    private static void settleStart() {
        try { state.godCheats = world.protectPlayer(); } catch (Throwable t) { guard.fail(t); }
        try { unpause("settle start"); } catch (Throwable t) { guard.fail(t); }
        try { spawnPopulationIfNeeded(); } catch (Throwable t) { guard.fail(t); }
        try { applyWeatherOnce(); } catch (Throwable t) { guard.fail(t); }
        try { if (Settings.flag("devViewpoint")) lua("PZButterDevViewpoint"); } catch (Throwable t) { guard.fail(t); }
    }

    /** C-004: Viewpoint takes up the view it had last and has no call for one view, only "the next one": asked again until the isometric view is there. */
    private static void isometric(long nowMs) {
        if (nowMs < state.nextIsoMs || !Settings.flag("devIsometric")) return;
        state.nextIsoMs = nowMs + 2000L;
        try { lua("PZButterDevIsometric"); } catch (Throwable t) { guard.fail(t); }
    }

    private static void cycleStates(long sinceMs) {
        long step = sinceMs / 2000L;
        if (step == state.lastStatesStep || !Settings.flag("devStates")) return;
        state.lastStatesStep = step;
        try { lua("PZButterDevStates", (double) step); } catch (Throwable t) { guard.fail(t); }
    }

    /** For the "nothing moves" logs of the walk and drive scenes: is the world clock running? */
    public static String clock() { return world.clockSummary(); }

    private static void lua(String function, Object... args) { world.callLua(function, args); }

    private static void unpause(String when) { world.unpause(when); }

    // ---- Weather, wind, teleport, wounds (folded from SceneWeather) ----

    public static String applyWeather(String kind, int hour, SceneWorld w) {
        String k = kind == null ? "off" : kind.trim();
        boolean wOff = k.isEmpty() || "off".equalsIgnoreCase(k);
        if (wOff && hour == -1) return "";
        String out;
        if ("storm".equalsIgnoreCase(k)) {
            w.storm();
            out = "storm";
        } else if ("fog".equalsIgnoreCase(k)) {
            w.fog(1.0f);
            out = "fog";
        } else if ("puddles".equalsIgnoreCase(k)) {
            w.puddles(1.0f);
            out = "puddles";
        } else {
            out = wOff ? "off" : k + " (only storm, fog and puddles are built)";
        }
        if (hour >= 0 && hour <= 23) {
            w.setHour(hour);
            out += ", hour " + hour + " set";
        } else if (hour != -1) {
            out += ", hour " + hour + " ignored";
        }
        return out;
    }

    public static String applyWind(String kind, SceneWorld w) {
        String k = kind == null ? "off" : kind.trim();
        if (k.isEmpty() || "off".equalsIgnoreCase(k)) return "";
        float v;
        if ("calm".equalsIgnoreCase(k)) v = 0f;
        else if ("windy".equalsIgnoreCase(k)) v = 0.5f;
        else {
            try { v = Float.parseFloat(k); } catch (NumberFormatException e) { return k + " ignored"; }
            if (!(v >= 0f && v <= 1f)) return k + " ignored";
        }
        w.wind(v);
        return "wind " + v;
    }

    public static String applyTeleport(String spec, SceneWorld w) {
        String k = spec == null ? "off" : spec.trim();
        if (k.isEmpty() || "off".equalsIgnoreCase(k)) return "";
        String[] a = k.split(",");
        try {
            if (a.length < 2 || a.length > 3) return k + " ignored";
            int x = Integer.parseInt(a[0].trim()), y = Integer.parseInt(a[1].trim()), z = a.length == 3 ? Integer.parseInt(a[2].trim()) : 0;
            if (z < 0 || z > 7) return k + " ignored";
            w.teleport(x, y, z);
            return "teleport " + x + "," + y + "," + z;
        } catch (NumberFormatException e) { return k + " ignored"; }
    }

    public static String applyWounds(String spec, SceneWorld w) {
        String k = spec == null ? "off" : spec.trim();
        if (k.isEmpty() || "off".equalsIgnoreCase(k)) return "";
        try {
            int n = Integer.parseInt(k);
            if (n < 1 || n > 15) return k + " ignored";
            return "wounds " + w.wound(n);
        } catch (NumberFormatException e) { return k + " ignored"; }
    }

    private static void applyWeatherOnce() {
        if (state.weatherApplied) return;
        state.weatherApplied = true;
        SceneWorld w = world;
        String kind = Settings.text("devWeather");
        int hour;
        try { hour = Integer.parseInt(Settings.text("devHour").trim()); }
        catch (NumberFormatException e) { hour = -1; }
        String t = applyWeather(kind, hour, w);
        if (!t.isEmpty()) Log.say("devScene: weather " + t);
        String wi = applyWind(Settings.text("devWind"), w);
        if (!wi.isEmpty()) Log.say("devScene: " + wi);
        String tp = applyTeleport(Settings.text("devTeleport"), w);
        if (!tp.isEmpty()) Log.say("devScene: " + tp);
        String wd = applyWounds(Settings.text("devWounds"), w);
        if (!wd.isEmpty()) { Log.say("devScene: " + wd); try { lua("PZButterDevXegWindow"); } catch (Throwable x) { Log.say("devScene: bhs check " + x); } }
    }

    public static void tick(long nowMs) {
        if (!state.sceneSet || !state.worldReady || !Threads.main()) return;
        if (!guard.on) {
            if (state.phase == Phase.SETTLE || state.phase == Phase.WINDOW) end("devScene off after failures", nowMs);
            fireQuitIfNeeded(nowMs);
            return;
        }
        try {
            if (state.readyMs == 0) state.readyMs = nowMs;
            long since = Math.max(0, nowMs - state.readyMs);
            Phase next = state.settleAuto
                ? autoPhase(state.autoSettled, state.windowStartMs, nowMs, state.sceneSec)
                : phaseAt(since, state.settleSec, state.sceneSec);
            if (next == state.phase) {
                if (state.phase == Phase.SETTLE || state.phase == Phase.WINDOW) try { unpause(state.phase == Phase.SETTLE ? "settle" : "scene"); } catch (Throwable t) { guard.fail(t); }
                if (state.phase == Phase.SETTLE && state.settleAuto && autoSettleTick(nowMs)) {
                    startWindow(nowMs);
                    fireQuitIfNeeded(nowMs);
                    return;
                } else if (!state.settleAuto && state.phase == Phase.SETTLE && !state.prepared && since >= (long) state.settleSec * 500L) {
                    prepareAction(nowMs);
                    if (state.phase == Phase.DONE) { fireQuitIfNeeded(nowMs); return; }
                } else if (state.phase == Phase.SETTLE && state.prepared && action != null) {
                    try { action.settleFrame(nowMs); } catch (Throwable t) { guard.fail(t); }
                }
                if (state.phase == Phase.WINDOW && action != null) {
                    try { action.frame(nowMs); } catch (Throwable t) { guard.fail(t); }
                }
                if (state.phase == Phase.SETTLE || state.phase == Phase.WINDOW) { cycleStates(since); isometric(nowMs); holdZoom(nowMs); watchZombies(nowMs); }
                if (state.phase == Phase.WINDOW) pzbutter.DevToggle.sceneTick(nowMs - state.windowStartMs, nowMs, world.marksFile());   // never throws
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (state.phase == Phase.DONE) {
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (state.phase == Phase.IDLE && next == Phase.SETTLE) {
                state.phase = Phase.SETTLE;
                settleStart();
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (next == Phase.WINDOW) {
                if (state.phase == Phase.IDLE) {
                    settleStart();
                    if (state.phase == Phase.DONE) { fireQuitIfNeeded(nowMs); return; }
                }
                startWindow(nowMs);
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (next == Phase.DONE) {
                state.phase = Phase.DONE;
                pzbutter.DevToggle.sceneEnd();   // never throws: every toggled key back on before the end reports
                if (action != null) try { action.stop(); } catch (Throwable t) { guard.fail(t); }
                try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
                Path f = world.marksFile();
                DevMarks.write(f, DevMarks.line("measure.end", nowMs, null));
                DevMarks.write(f, DevMarks.line("scene.end", nowMs, null));
                FastTransform.report("fast at scene end: ");
                try { DrawRecorder.report(); } catch (Throwable t) { guard.fail(t); }   // @dev
                ZombieMemo.report();   // never throws (C-024 dev checks)
                DeliveryPatches.reportInputLatch();   // never throws (C-030, R-196)
                InvokeQueueStats.report();   // never throws (C-271)   // @dev
                LootTiming.report();         // never throws (C-272)   // @dev
                LootDefer.report();          // never throws (C-272)
                SeeThrough.report();         // never throws (C-515)
                HordeBatch.report();   // never throws; the harness quits at scene end, before the world-exit report (C-184)
                scheduleQuit(nowMs);
                fireQuitIfNeeded(nowMs);
                return;
            }
            state.phase = next;
            fireQuitIfNeeded(nowMs);
        } catch (Throwable t) { guard.fail(t); }
    }

    /**
     * devZoom (C-371): "max" or a zoom level; every second of the settle and the scene, local player 0's camera zoom is put back to it,
     * so the frame log measures the far-zoom case (cutawayRadius, bakeMipLevels). The level is clamped to the game's own
     * range (getMaxZoom is the farthest out). Never throws.
     */
    private static void holdZoom(long nowMs) {
        if (nowMs < state.nextZoomMs) return;
        state.nextZoomMs = nowMs + 1000;
        try {
            String v = Settings.text("devZoom");
            if (v == null || v.isBlank()) return;
            float[] range = world.zoomRange();
            if (range == null) return;
            float z = "max".equalsIgnoreCase(v.trim()) ? range[1] : Float.parseFloat(v.trim());
            z = Math.max(range[0], Math.min(range[1], z));
            world.setZoom(0, z);
            if (z != state.zoomLogged) { state.zoomLogged = z; Log.say("devZoom: camera zoom held at " + z + " (game range " + range[0] + " to " + range[1] + ")"); }
        } catch (Throwable t) { state.nextZoomMs = Long.MAX_VALUE; Log.say("devZoom: " + t); }
    }

    private static void startWindow(long nowMs) {
        if (!state.prepared) {
            prepareAction(nowMs);
            if (state.phase == Phase.DONE) return;
        }
        state.phase = Phase.WINDOW;
        state.windowStartMs = nowMs;
        try { unpause("scene start"); } catch (Throwable t) { guard.fail(t); }
        Path f = world.marksFile();
        DevMarks.write(f, DevMarks.line("measure.start", nowMs, null));
        DevMarks.write(f, DevMarks.line("scene.start", nowMs, null));
        if (action != null) try { action.start(); } catch (Throwable t) { guard.fail(t); }
    }

    private static boolean autoSettleTick(long nowMs) {
        if (state.autoStartAtMs > 0) return nowMs >= state.autoStartAtMs;
        if (state.lastSettleCheckMs == 0) state.lastSettleCheckMs = nowMs;
        if (nowMs - state.lastSettleCheckMs < 1000) return false;
        state.lastSettleCheckMs = nowMs;
        boolean stable = Settle.stable(FrameWindow.last(300));
        boolean empty = ChunkPacer.queueEmpty();
        state.stableSec = stable && empty ? state.stableSec + 1 : 0;
        double waited = (nowMs - state.readyMs) / 1000.0;
        int r = Settle.step(empty, stable, state.stableSec, waited);
        if (r == Settle.WAIT) return false;
        state.autoSettled = true;
        DevMarks.write("settle.done", "settled=" + (r == Settle.SETTLED) + " after=" + Math.round(waited));
        prepareAction(nowMs);
        state.autoStartAtMs = nowMs + 1000;
        return false;
    }

    public static int[][] parseRoute(String s) {
        if (s == null) s = "";
        String t = s.trim();
        if (t.isEmpty()) return new int[0][];
        String[] parts = t.split(";", -1);
        java.util.List<int[]> out = new java.util.ArrayList<>();
        for (String part : parts) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String[] nums = p.split(",", -1);
            if (nums.length != 2) {
                Log.say("devScene walk: bad devRoute: " + s);
                return null;
            }
            try {
                int x = Integer.parseInt(nums[0].trim());
                int y = Integer.parseInt(nums[1].trim());
                out.add(new int[] {x, y});
            } catch (NumberFormatException e) {
                Log.say("devScene walk: bad devRoute: " + s);
                return null;
            }
        }
        return out.isEmpty() ? new int[0][] : out.toArray(new int[0][]);
    }

    /** With devPopulation, every 5 s: whether the crowd notices the player and closes in (R-396 compares it with horde on and off). */
    private static void watchZombies(long nowMs) {
        if (state.populationSpawnCount == 0 || nowMs - state.watchMs < 5000) return;
        state.watchMs = nowMs;
        try { String s = world.zombieWatch(); if (s != null) Log.say(s); } catch (Throwable t) { guard.fail(t); }
    }

    /** The rings are Viewpoint's rate steps for a zombie without a target: 12, 24 and 48 squares. */
    static String watchLine(float[] dist, int targets) {
        float[] d = dist.clone();
        java.util.Arrays.sort(d);
        int n = d.length, a = 0, b = 0, c = 0;
        for (float x : d) if (x <= 12) a++; else if (x <= 24) b++; else if (x <= 48) c++;
        return String.format(java.util.Locale.ROOT, "devPopulation: %d zombies in the cell, %d with a target; squares away: nearest %.1f, 10th %.1f, median %.1f; up to 12: %d, 24: %d, 48: %d, farther: %d",
            n, targets, n == 0 ? -1f : d[0], n < 10 ? -1f : d[9], n == 0 ? -1f : d[n / 2], a, b, c, n - a - b - c);
    }

    static void spawnPopulationIfNeeded() {
        if (state.populationSpawned) return;
        state.populationSpawned = true;
        int count = Settings.num("devPopulation");
        if (count <= 0) return;
        SceneWorld w = world;
        int[] c;
        try { c = w.playerOrigin(); } catch (Throwable t) { guard.fail(t); return; }
        if (c == null) { Log.say("devPopulation: no player, nothing spawned"); return; }
        int cz = c[2];
        int[][] pts = ringPoints(count, 10, 16, c[0], c[1]);
        boolean failed = false;
        for (int[] pt : pts) {
            try {
                boolean ok = w.spawnZombies(pt[0], pt[1], cz, pt[2]);
                if (!ok) { guard.fail(new RuntimeException("devPopulation spawn failed")); failed = true; break; }
                state.populationSpawnCount += pt[2];
            } catch (Throwable t) { guard.fail(t); failed = true; break; }
        }
        if (failed) { SceneDriver.end("population spawn failed"); return; }
        Log.say("devPopulation: spawned " + state.populationSpawnCount + " zombies");
    }

    public static int[][] ringPoints(int count, int perPoint, int radius, int cx, int cy) {
        if (count <= 0 || perPoint <= 0) return new int[0][];
        int n = (count + perPoint - 1) / perPoint;
        int[][] out = new int[n][3];
        for (int i = 0; i < n; i++) {
            double angle = (Math.PI * 2.0 * i) / n;
            int x = cx + (int) Math.round((double) radius * Math.cos(angle));
            int y = cy + (int) Math.round((double) radius * Math.sin(angle));
            int batch = (i == n - 1) ? (count - i * perPoint) : perPoint;
            out[i][0] = x;
            out[i][1] = y;
            out[i][2] = batch;
        }
        return out;
    }

    public static void end(String reason) { end(reason, System.currentTimeMillis()); }

    /** Package-private seam: one timestamp drives both the scene.end mark and the quit base. */
    static void end(String reason, long nowMs) {
        if (state.phase == Phase.DONE) return;
        try {
            if (action != null && state.phase == Phase.WINDOW) try { action.stop(); } catch (Throwable t) { guard.fail(t); }
            try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
            pzbutter.DevToggle.sceneEnd();   // never throws
            state.phase = Phase.DONE;
            Path f = world.marksFile();
            DevMarks.write(f, DevMarks.line("measure.end", nowMs, "failed: " + reason));
            DevMarks.write(f, DevMarks.line("scene.end", nowMs, "failed: " + reason));
            scheduleQuit(nowMs);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void scheduleQuit(long eventNowMs) {
        if (!state.devSceneQuit) return;
        state.quitAtMs = eventNowMs + 3000L;
    }

    /** devReenter: instead of the first quit, leave to the menu and Continue; the scene then runs again from a fresh state and quits. */
    private static void reenter() {
        Log.say("devReenter: leaving to the menu, then Continue and the scene again");
        try {
            state = new RunState();
            action = null;
            init();
            state.devReenter = false;
            DevAutoBoot.again();
            world.exitToMenu();
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void fireQuitIfNeeded(long nowMs) {
        if (state.quitAtMs == 0 || nowMs < state.quitAtMs) return;
        state.quitAtMs = 0;
        try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
        if (state.devReenter) { reenter(); return; }
        try { world.quit(); } catch (Throwable t) { guard.fail(t); }
    }
}
