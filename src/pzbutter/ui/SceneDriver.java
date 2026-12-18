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
    public static volatile boolean devSceneQuit;
    public static volatile int populationSpawnCount;
    /** The scene player's cheat set: PlayerCheats.isSet answers true for GOD_MODE on this object only (DevPatches.GodModeSet). */
    public static volatile Object godCheats;

    private static volatile Phase phase = Phase.IDLE;
    private static volatile boolean worldReady;
    private static volatile boolean sceneSet;
    private static volatile boolean populationSpawned;
    private static volatile boolean weatherApplied;
    private static volatile boolean prepared;
    private static volatile long readyMs;
    private static volatile long quitAtMs;
    private static int settleSec = 20;
    private static int sceneSec = 60;
    private static boolean settleAuto;
    private static boolean autoSettled;
    private static long autoStartAtMs;
    private static long windowStartMs;
    private static long lastSettleCheckMs;
    private static long stableSec;
    private static long lastStatesStep = -1;

    static void init() {
        guard.on = Settings.enabled && !"off".equalsIgnoreCase(Settings.text("devScene"));
        sceneSet = guard.on;
        devSceneQuit = Settings.flag("devSceneQuit");
        settleSec = Settings.num("devSceneSettleSec");
        sceneSec = Math.max(1, Settings.num("devSceneSec"));
        settleAuto = "auto".equalsIgnoreCase(Settings.text("devSceneSettle"));
        if (!guard.on) return;
        Log.say("devScene: " + Settings.text("devScene") + " settle=" + settleSec + " scene=" + sceneSec);
        String scene = Settings.text("devScene");
        if ("walk".equalsIgnoreCase(scene)) action = new SceneWalk();
        else if ("drive".equalsIgnoreCase(scene)) action = new SceneDrive();
        else if ("pan".equalsIgnoreCase(scene)) action = new ScenePan();
        else if ("training".equalsIgnoreCase(scene)) action = TrainingScene.game();
        else if ("ui".equalsIgnoreCase(scene) || "map".equalsIgnoreCase(scene) || "horse".equalsIgnoreCase(scene) || "hop".equalsIgnoreCase(scene)) action = new SceneUi(scene.toLowerCase());
    }

    public static Phase phase() { return phase; }
    public static boolean sceneSet() { return sceneSet; }

    public static void resetForTest() {
        guard.on = false;
        guard.rearm();
        phase = Phase.IDLE;
        worldReady = false;
        sceneSet = false;
        populationSpawned = false;
        weatherApplied = false;
        prepared = false;
        readyMs = 0;
        quitAtMs = 0;
        world = SceneWorld.LIVE;
        action = null;
        populationSpawnCount = 0;
        settleSec = 20;
        sceneSec = 60;
        settleAuto = false;
        autoSettled = false;
        autoStartAtMs = 0;
        windowStartMs = 0;
        lastSettleCheckMs = 0;
        stableSec = 0;
        lastStatesStep = -1;
        devSceneQuit = false;
        DevAutoBoot.resetForTest();
    }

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
                && !Training.allowWorld(GameCompat.saveWorld(), zombie.network.GameClient.client, zombie.network.GameServer.server)) {
            guard.on = false;
            sceneSet = false;
            DevAutoBoot.disable();
            devSceneQuit = false;
            return;
        }
        DevMarks.writeAt("world.ready", System.currentTimeMillis());
        try {
            if (action != null && phase != Phase.IDLE && phase != Phase.DONE) {
                try { action.stop(); } catch (Throwable t) { guard.fail(t); }
            }
            try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
            phase = Phase.IDLE;
            worldReady = true;
            populationSpawned = false;
            weatherApplied = false;
            prepared = false;
            readyMs = 0;
            quitAtMs = 0;
        } catch (Throwable t) { guard.fail(t); }
    }

    @Guarded("guard")
    public static void onWorldExit() {
        if (sceneSet && worldReady && phase != Phase.IDLE && phase != Phase.DONE) end("left world");
        worldReady = false;
    }

    private static void prepareAction(long nowMs) {
        prepared = true;
        if (action == null) return;
        try { action.prepare(); } catch (Throwable t) { guard.fail(t); end("prepare failed", nowMs); }
    }

    private static void settleStart() {
        try { protectPlayer(); } catch (Throwable t) { guard.fail(t); }
        try { unpause("settle start"); } catch (Throwable t) { guard.fail(t); }
        try { spawnPopulationIfNeeded(); } catch (Throwable t) { guard.fail(t); }
        try { applyWeatherOnce(); } catch (Throwable t) { guard.fail(t); }
        try { if (Settings.flag("devViewpoint")) lua("PZButterDevViewpoint"); } catch (Throwable t) { guard.fail(t); }
    }

    private static void cycleStates(long sinceMs) {
        long step = sinceMs / 2000L;
        if (step == lastStatesStep || !Settings.flag("devStates")) return;
        lastStatesStep = step;
        try { lua("PZButterDevStates", (double) step); } catch (Throwable t) { guard.fail(t); }
    }

    private static void lua(String function, Object... args) {
        Object f = zombie.Lua.LuaManager.env.rawget(function);
        if (f == null) { Log.say(function + " is not defined"); return; }
        Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, args);
        if (r.length > 0 && Boolean.FALSE.equals(r[0])) Log.say(function + " failed: " + (r.length > 1 ? r[1] : "?"));
    }

    private static void protectPlayer() throws ReflectiveOperationException {
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
        if (p == null) return;
        p.setInvincible(true);
        if (!p.isInvincible()) {
            java.lang.reflect.Field f = zombie.characters.IsoGameCharacter.class.getDeclaredField("invincible");
            f.setAccessible(true);
            f.setBoolean(p, true);
        }
        try { GameCompat.godMode(p, true); } catch (Throwable t) { Log.say("devScene: god mode " + t); }
        if (!p.isGodMod()) {
            java.lang.reflect.Field cf = zombie.characters.PlayerCheats.class.getDeclaredField("cheats");
            cf.setAccessible(true);
            @SuppressWarnings("unchecked") java.util.EnumSet<zombie.characters.CheatType> set = (java.util.EnumSet<zombie.characters.CheatType>) cf.get(p.getCheats());
            set.add(zombie.characters.CheatType.GOD_MODE);
        }
        if (!p.isGodMod()) godCheats = p.getCheats();
        Log.say("devScene: player invincible " + p.isInvincible() + ", god mode " + p.isGodMod());
    }

    /** For the "nothing moves" logs of the walk and drive scenes: is the world clock running? */
    public static String clock() {
        try {
            zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
            return ", gameSpeed " + (sc == null ? "?" : sc.getCurrentGameSpeed()) + ", worldHours " + zombie.GameTime.getInstance().getWorldAgeHours() + player();
        } catch (Throwable t) { return ", clock: " + t; }
    }

    /** The player's footing for the same logs: z, state, falling, and whether its square has a solid floor. */
    private static String player() {
        try {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return ", player null";
            zombie.iso.IsoGridSquare q = p.getCurrentSquare();
            return ", player z " + p.getZ() + " state " + (p.getCurrentState() == null ? null : p.getCurrentState().getClass().getSimpleName()) + " falling " + p.isFalling()
                + " fallTime " + p.getFallTime() + ", square " + (q == null ? "null" : "solidFloor " + q.isSolidFloor() + " floor " + (q.getFloor() != null));
        } catch (Throwable t) { return ", player: " + t; }
    }

    private static void unpause(String when) {
        zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
        if (sc == null || sc.getCurrentGameSpeed() != 0) return;
        sc.SetCurrentGameSpeed(1);
        Log.say("devScene: game was paused at " + when + "; speed set to 1");
    }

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
        if (weatherApplied) return;
        weatherApplied = true;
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
        if (!sceneSet || !worldReady || !Threads.main()) return;
        if (!guard.on) {
            if (phase == Phase.SETTLE || phase == Phase.WINDOW) end("devScene off after failures", nowMs);
            fireQuitIfNeeded(nowMs);
            return;
        }
        try {
            if (readyMs == 0) readyMs = nowMs;
            long since = Math.max(0, nowMs - readyMs);
            Phase next = settleAuto
                ? autoPhase(autoSettled, windowStartMs, nowMs, sceneSec)
                : phaseAt(since, settleSec, sceneSec);
            if (next == phase) {
                if (phase == Phase.SETTLE || phase == Phase.WINDOW) try { unpause(phase == Phase.SETTLE ? "settle" : "scene"); } catch (Throwable t) { guard.fail(t); }
                if (phase == Phase.SETTLE && settleAuto && autoSettleTick(nowMs)) {
                    startWindow(nowMs);
                    fireQuitIfNeeded(nowMs);
                    return;
                } else if (!settleAuto && phase == Phase.SETTLE && !prepared && since >= (long) settleSec * 500L) {
                    prepareAction(nowMs);
                    if (phase == Phase.DONE) { fireQuitIfNeeded(nowMs); return; }
                } else if (phase == Phase.SETTLE && prepared && action != null) {
                    try { action.settleFrame(nowMs); } catch (Throwable t) { guard.fail(t); }
                }
                if (phase == Phase.WINDOW && action != null) {
                    try { action.frame(nowMs); } catch (Throwable t) { guard.fail(t); }
                }
                if (phase == Phase.SETTLE || phase == Phase.WINDOW) { cycleStates(since); holdZoom(nowMs); }
                if (phase == Phase.WINDOW) pzbutter.DevToggle.sceneTick(nowMs - windowStartMs, nowMs, world.marksFile());   // never throws
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (phase == Phase.DONE) {
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (phase == Phase.IDLE && next == Phase.SETTLE) {
                phase = Phase.SETTLE;
                settleStart();
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (next == Phase.WINDOW) {
                if (phase == Phase.IDLE) {
                    settleStart();
                    if (phase == Phase.DONE) { fireQuitIfNeeded(nowMs); return; }
                }
                startWindow(nowMs);
                fireQuitIfNeeded(nowMs);
                return;
            }
            if (next == Phase.DONE) {
                phase = Phase.DONE;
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
                HordeBatch.report();   // never throws; the harness quits at scene end, before the world-exit report (C-184)
                scheduleQuit(nowMs);
                fireQuitIfNeeded(nowMs);
                return;
            }
            phase = next;
            fireQuitIfNeeded(nowMs);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static long nextZoomMs;
    private static float zoomLogged = -1;

    /**
     * devZoom (C-371): "max" or a zoom level; every second of the settle and the scene, local player 0's camera zoom is put back to it,
     * so the frame log measures the far-zoom case (persistentVbo, cutawayRadius, bakeMipLevels). The level is clamped to the game's own
     * range (getMaxZoom is the farthest out). Never throws.
     */
    private static void holdZoom(long nowMs) {
        if (nowMs < nextZoomMs) return;
        nextZoomMs = nowMs + 1000;
        try {
            String v = Settings.text("devZoom");
            if (v == null || v.isBlank()) return;
            var fbo = zombie.core.Core.getInstance().offscreenBuffer;
            float z = "max".equalsIgnoreCase(v.trim()) ? fbo.getMaxZoom() : Float.parseFloat(v.trim());
            z = Math.max(fbo.getMinZoom(), Math.min(fbo.getMaxZoom(), z));
            fbo.setZoomAndTargetZoom(0, z);
            if (z != zoomLogged) { zoomLogged = z; Log.say("devZoom: camera zoom held at " + z + " (game range " + fbo.getMinZoom() + " to " + fbo.getMaxZoom() + ")"); }
        } catch (Throwable t) { nextZoomMs = Long.MAX_VALUE; Log.say("devZoom: " + t); }
    }

    private static void startWindow(long nowMs) {
        if (!prepared) {
            prepareAction(nowMs);
            if (phase == Phase.DONE) return;
        }
        phase = Phase.WINDOW;
        windowStartMs = nowMs;
        try { unpause("scene start"); } catch (Throwable t) { guard.fail(t); }
        Path f = world.marksFile();
        DevMarks.write(f, DevMarks.line("measure.start", nowMs, null));
        DevMarks.write(f, DevMarks.line("scene.start", nowMs, null));
        if (action != null) try { action.start(); } catch (Throwable t) { guard.fail(t); }
    }

    private static boolean autoSettleTick(long nowMs) {
        if (autoStartAtMs > 0) return nowMs >= autoStartAtMs;
        if (lastSettleCheckMs == 0) lastSettleCheckMs = nowMs;
        if (nowMs - lastSettleCheckMs < 1000) return false;
        lastSettleCheckMs = nowMs;
        boolean stable = Settle.stable(FrameWindow.last(300));
        boolean empty = ChunkPacer.queueEmpty();
        stableSec = stable && empty ? stableSec + 1 : 0;
        double waited = (nowMs - readyMs) / 1000.0;
        int r = Settle.step(empty, stable, stableSec, waited);
        if (r == Settle.WAIT) return false;
        autoSettled = true;
        DevMarks.write("settle.done", "settled=" + (r == Settle.SETTLED) + " after=" + Math.round(waited));
        prepareAction(nowMs);
        autoStartAtMs = nowMs + 1000;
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

    static void spawnPopulationIfNeeded() {
        if (populationSpawned) return;
        populationSpawned = true;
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
                populationSpawnCount += pt[2];
            } catch (Throwable t) { guard.fail(t); failed = true; break; }
        }
        if (failed) { SceneDriver.end("population spawn failed"); return; }
        Log.say("devPopulation: spawned " + populationSpawnCount + " zombies");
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
        if (phase == Phase.DONE) return;
        try {
            if (action != null && phase == Phase.WINDOW) try { action.stop(); } catch (Throwable t) { guard.fail(t); }
            try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
            pzbutter.DevToggle.sceneEnd();   // never throws
            phase = Phase.DONE;
            Path f = world.marksFile();
            DevMarks.write(f, DevMarks.line("measure.end", nowMs, "failed: " + reason));
            DevMarks.write(f, DevMarks.line("scene.end", nowMs, "failed: " + reason));
            scheduleQuit(nowMs);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void scheduleQuit(long eventNowMs) {
        if (!devSceneQuit) return;
        quitAtMs = eventNowMs + 3000L;
    }

    private static void fireQuitIfNeeded(long nowMs) {
        if (quitAtMs == 0 || nowMs < quitAtMs) return;
        quitAtMs = 0;
        try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
        try { world.quit(); } catch (Throwable t) { guard.fail(t); }
    }
}
