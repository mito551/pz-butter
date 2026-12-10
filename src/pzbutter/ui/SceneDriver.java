package pzbutter;

import java.io.File;
import java.nio.file.Path;

/**
 * Dev: scene clock (stand/walk/drive) and its window mark; plus the auto-continue decision.
 * Off by default; gated on Settings.enabled and devScene != off.
 */
public final class SceneDriver {
    private SceneDriver() {}

    public static final Guard guard = new Guard("devScene");
    public static final Guard autoGuard = new Guard("devAutoContinue");

    public enum Phase { IDLE, SETTLE, WINDOW, DONE }

    /** The action a concrete scene performs; assigned by the scene tasks. */
    public interface Action {
        default void prepare() { }
        /** Each settle frame after prepare(). */
        default void settleFrame(long nowMs) { }
        void start();
        void frame(long nowMs);
        void stop();
    }

    /** Replaceable quit seam (tests override). */
    public static volatile Runnable quit;

    /** Replaceable marks file seam (tests override). */
    public static volatile Path marksFile;

    public static volatile Action action;

    public static volatile boolean devSceneQuit;

    /** Spawn seam for devPopulation (tests override). */
    public interface Spawner {
        boolean spawn(int x, int y, int z, int count);
        /** The ring's centre {x, y, z}, or null with no player. Tests keep the default. */
        default int[] centre() { return new int[] {0, 0, 0}; }
    }

    public static final class GameSpawner implements Spawner {
        public int[] centre() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) return null;
            return new int[] {(int) Math.floor(p.getX()), (int) Math.floor(p.getY()), (int) Math.floor(p.getZ())};
        }
        public boolean spawn(int x, int y, int z, int count) {
            try {
                java.util.ArrayList<?> spawned = zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(x, y, z, count, null, 50);
                int n = spawned == null ? count : spawned.size();
                Log.say("devPopulation: spawned " + n + " at " + x + "," + y + "," + z);
                return true;
            } catch (Throwable t) { guard.fail(t); return false; }
        }
    }

    /** Replaceable spawn seams (tests override any one of them). */
    public static volatile Spawner spawner;
    public static volatile int populationSpawnCount;

    private static volatile Phase phase = Phase.IDLE;
    private static volatile boolean worldReady;
    private static volatile boolean sceneSet;
    /** The scene player's cheat set: PlayerCheats.isSet answers true for GOD_MODE on this object only (DevPatches.GodModeSet). */
    public static volatile Object godCheats;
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
    private static volatile boolean autoContinue;
    private static volatile boolean autoContinued;
    /** devNewSave: the name of a new Sandbox world to create on the main menu instead of pressing Continue ("" = off). */
    private static volatile String newSave = "";
    private static volatile String newSaveAt = "13652,3136,0";
    /** devJoin: host:port:user:password of a server to join from the main menu instead of pressing Continue ("" = off). */
    private static volatile String join = "";
    private static boolean joinStarted, joinDone;

    static void init() {
        guard.on = Settings.enabled && !"off".equalsIgnoreCase(Settings.text("devScene"));
        sceneSet = guard.on;
        devSceneQuit = Settings.flag("devSceneQuit");
        settleSec = Settings.num("devSceneSettleSec");
        sceneSec = Math.max(1, Settings.num("devSceneSec"));
        settleAuto = "auto".equalsIgnoreCase(Settings.text("devSceneSettle"));
        autoContinue = Settings.flag("devAutoContinue");
        autoGuard.on = autoContinue;
        if (autoContinue) Log.say("devAutoContinue: presses Continue and Click to Start once");
        newSave = Settings.enabled ? Settings.text("devNewSave").trim() : "";
        newSaveAt = Settings.text("devNewSaveAt").trim();
        join = Settings.enabled ? Settings.text("devJoin").trim() : "";
        if (!newSave.isEmpty() && autoContinue)
            Log.say("devNewSave: creates Sandbox world " + newSave + " at " + newSaveAt + " instead of Continue");
        if (!guard.on) return;
        Log.say("devScene: " + Settings.text("devScene") + " settle=" + settleSec + " scene=" + sceneSec);
        String scene = Settings.text("devScene");
        if ("walk".equalsIgnoreCase(scene)) action = new SceneWalk();
        else if ("drive".equalsIgnoreCase(scene)) action = new SceneDrive();
        else if ("pan".equalsIgnoreCase(scene)) action = new ScenePan();
        else if ("training".equalsIgnoreCase(scene)) action = TrainingScene.game();
        else if ("ui".equalsIgnoreCase(scene) || "map".equalsIgnoreCase(scene)) action = new SceneUi(scene.toLowerCase());
    }

    public static Phase phase() { return phase; }
    public static boolean sceneSet() { return sceneSet; }
    public static boolean autoContinue() { return autoContinue; }

    private static final java.lang.invoke.VarHandle FORCE_DONE_VH =
        Game.field(zombie.gameStates.GameLoadingState.class, "forceDone", boolean.class);

    public static void clickToStart(Object self) {
        if (!autoContinue) return;
        if (FORCE_DONE_VH == null) return;
        try { FORCE_DONE_VH.set(self, true); } catch (Throwable t) { autoGuard.fail(t); }
    }

    public static void resetForTest() {
        guard.on = false;
        autoGuard.on = false;
        phase = Phase.IDLE;
        worldReady = false;
        sceneSet = false;
        populationSpawned = false;
        weatherApplied = false;
        prepared = false;
        readyMs = 0;
        quitAtMs = 0;
        autoContinued = false; modsModalAnswered = false;
        newSave = "";
        newSaveAt = "13652,3136,0";
        action = null;
        marksFile = null;
        spawner = null;
        populationSpawnCount = 0;
        quit = null;
        settleSec = 20;
        sceneSec = 60;
        settleAuto = false;
        autoSettled = false;
        autoStartAtMs = 0;
        windowStartMs = 0;
        lastSettleCheckMs = 0;
        stableSec = 0;
        devSceneQuit = false;
        autoContinue = false;
    }

    /**
     * The phase the auto settle asks for. It stays in SETTLE until the settle itself starts the window: before that
     * {@code windowStartMs} is still 0, and comparing against it would end the scene one tick after it settled.
     */
    static Phase autoPhase(boolean autoSettled, long windowStartMs, long nowMs, double sceneSec) {
        if (!autoSettled || windowStartMs == 0) return Phase.SETTLE;
        return nowMs - windowStartMs < (long) sceneSec * 1000L ? Phase.WINDOW : Phase.DONE;
    }

    public static Phase phaseAt(long sinceReadyMs, int settleSec, int sceneSec) {
        long settleMs = (long) settleSec * 1000L;
        long endMs = settleMs + (long) sceneSec * 1000L;
        if (sinceReadyMs < settleMs) return Phase.SETTLE;
        if (sinceReadyMs < endMs) return Phase.WINDOW;
        return Phase.DONE;
    }

    public static void onWorldReady() {
        DevAudit.report("world");
        // aotTraining: in any world but its own, the driver (invincibility, weather, input, quit) stays out
        if (Training.overlay("devNewSave") != null
                && !Training.allowWorld(zombie.core.Core.gameSaveWorld, zombie.network.GameClient.client, zombie.network.GameServer.server)) {
            guard.on = false;
            sceneSet = false;
            autoContinue = false;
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

    /** Settle start: devPopulation, then the devWeather/devHour hook. Both run once per scene (S6/S8). */
    private static void settleStart() {
        try { protectPlayer(); } catch (Throwable t) { guard.fail(t); }
        try { unpause("settle start"); } catch (Throwable t) { guard.fail(t); }
        try { spawnPopulationIfNeeded(); } catch (Throwable t) { guard.fail(t); }
        try { applyWeatherOnce(); } catch (Throwable t) { guard.fail(t); }
        try { if (Settings.flag("devViewpoint")) lua("PZButterDevViewpoint"); } catch (Throwable t) { guard.fail(t); }
    }

    private static long lastStatesStep = -1;

    /** devStates: one step every 2 s (DevScene.lua swaps which character stats are high). */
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

    /**
     * A scene measures a living player: S6 stands among 200 zombies and the player died partway, at a different time
     * in each run. Zombies still attack (the same work); the player takes no damage. setInvincible needs a role
     * capability that a single-player game without debug may lack, so the field is set directly when it did not take.
     */
    private static void protectPlayer() throws ReflectiveOperationException {
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
        if (p == null) return;
        p.setInvincible(true);
        if (!p.isInvincible()) {
            java.lang.reflect.Field f = zombie.characters.IsoGameCharacter.class.getDeclaredField("invincible");
            f.setAccessible(true);
            f.setBoolean(p, true);
        }
        // invincible alone did not keep the player alive: the S4 and S8 walks ended "player dead" about 50 s in (2026-11-17), so god mode
        // too; the two-argument form sets it without the role capability a single-player game may lack
        try { p.setGodMod(true, true); } catch (Throwable t) { Log.say("devScene: god mode " + t); }
        if (!p.isGodMod()) {
            // PlayerCheats.set(type, bool) is a no-op unless Core.debug or a client/server (isCheatAllowed), so a plain single-player run
            // never got god mode ("god mode false" in every log, the player died in S3/S4/S5/S6 with zombies); add it to the set directly
            java.lang.reflect.Field cf = zombie.characters.PlayerCheats.class.getDeclaredField("cheats");
            cf.setAccessible(true);
            @SuppressWarnings("unchecked") java.util.EnumSet<zombie.characters.CheatType> set = (java.util.EnumSet<zombie.characters.CheatType>) cf.get(p.getCheats());
            set.add(zombie.characters.CheatType.GOD_MODE);
        }
        // adding to the set is not enough: PlayerCheats.isSet itself returns false unless isCheatAllowed (Core.debug, client or server), so
        // isGodMod() stayed false in every single-player run even with the set filled (2026-12-03 logs, godmode-scene merged); DevPatches.GodModeSet answers true
        if (!p.isGodMod()) godCheats = p.getCheats();
        Log.say("devScene: player invincible " + p.isInvincible() + ", god mode " + p.isGodMod());
    }

    /**
     * A scene measures a running world. Mods such as Pause on Start (3392136394) set the game speed to 0 a few ticks
     * after OnGameStart; the full-list runs of 2026-11-05 then measured a paused world (the walk moved 0 tiles).
     * Checked at the settle start, on every settle frame and at the scene start, because the pause lands after the
     * settle start; a settle spent paused moves the mods' warm-up into the scene window.
     */
    private static void unpause(String when) {
        zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
        if (sc == null || sc.getCurrentGameSpeed() != 0) return;
        sc.SetCurrentGameSpeed(1);
        Log.say("devScene: game was paused at " + when + "; speed set to 1");
    }

    private static void applyWeatherOnce() {
        if (weatherApplied) return;
        weatherApplied = true;
        String kind = Settings.text("devWeather");
        int hour;
        try { hour = Integer.parseInt(Settings.text("devHour").trim()); }
        catch (NumberFormatException e) { hour = -1; }
        String t = SceneWeather.apply(kind, hour, SceneWeather.weather);
        if (!t.isEmpty()) Log.say("devScene: weather " + t);
        String wi = SceneWeather.applyWind(Settings.text("devWind"), SceneWeather.weather);
        if (!wi.isEmpty()) Log.say("devScene: " + wi);
        String tp = SceneWeather.applyTeleport(Settings.text("devTeleport"), SceneWeather.weather);
        if (!tp.isEmpty()) Log.say("devScene: " + tp);
        String wd = SceneWeather.applyWounds(Settings.text("devWounds"), SceneWeather.weather);
        if (!wd.isEmpty()) { Log.say("devScene: " + wd); try { lua("PZButterDevXegWindow"); } catch (Throwable x) { Log.say("devScene: bhs check " + x); } }
    }

    public static void tick(long nowMs) {
        if (!sceneSet) return;
        if (!worldReady) return;
        if (!Threads.main()) return;
        if (!guard.on) {
            if (phase == Phase.SETTLE || phase == Phase.WINDOW) end("devScene off after failures", nowMs);
            fireQuitIfNeeded(nowMs);
            return;
        }
        try {
            if (readyMs == 0) readyMs = nowMs;
            long since = nowMs - readyMs;
            if (since < 0) since = 0;
            Phase next;
            if (settleAuto) {
                next = autoPhase(autoSettled, windowStartMs, nowMs, sceneSec);
            } else {
                next = phaseAt(since, settleSec, sceneSec);
            }
            if (next == phase) {
                // a mod's pause lands after the settle start (Pause on Start: tick 5 after OnGameStart); the settle
                // must run the world, or the mods' warm-up lands in the scene window
                if (phase == Phase.SETTLE) try { unpause("settle"); } catch (Throwable t) { guard.fail(t); }
                // the action prepares halfway through the settle: a car spawned on the first in-game frame
                // lands in a chunk the game drops a moment later (BaseVehicle.update: chunk.refs empty)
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
                if (phase == Phase.SETTLE || phase == Phase.WINDOW) cycleStates(since);
                fireQuitIfNeeded(nowMs);
                return;
            }
            // advancing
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
                if (action != null) try { action.stop(); } catch (Throwable t) { guard.fail(t); }
                try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
                Path f = marksFileForWrite();
                DevMarks.write(f, DevMarks.line("measure.end", nowMs, null));
                DevMarks.write(f, DevMarks.line("scene.end", nowMs, null));
                FastTransform.report("fast at scene end: ");
                try { DrawRecorder.report(); } catch (Throwable t) { guard.fail(t); }
                ZombieMemo.report();   // never throws (C-024 dev checks)
                DeliveryPatches.reportInputLatch();   // never throws (C-030, R-196)
                InvokeQueueStats.report();   // never throws (C-271)
                LootTiming.report();         // never throws (C-272)
                HordeBatch.report();   // never throws; the harness quits at scene end, before the world-exit report (C-184)
                scheduleQuit(nowMs);
                fireQuitIfNeeded(nowMs);
                return;
            }
            phase = next;
            fireQuitIfNeeded(nowMs);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void startWindow(long nowMs) {
        if (!prepared) {
            prepareAction(nowMs);
            if (phase == Phase.DONE) return;
        }
        phase = Phase.WINDOW;
        windowStartMs = nowMs;
        try { unpause("scene start"); } catch (Throwable t) { guard.fail(t); }
        Path f = marksFileForWrite();
        DevMarks.write(f, DevMarks.line("measure.start", nowMs, null));
        DevMarks.write(f, DevMarks.line("scene.start", nowMs, null));
        if (action != null) try { action.start(); } catch (Throwable t) { guard.fail(t); }
    }

    /** One decision a second while devSceneSettle=auto; returns true when the window may start. */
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
        // a car spawned and entered on the same game frame is refused by enter(); give prepare a tick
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
        if (out.isEmpty()) return new int[0][];
        return out.toArray(new int[0][]);
    }

    private static Spawner resolveSpawner() {
        if (spawner != null) return spawner;
        return new GameSpawner();
    }

    static void spawnPopulationIfNeeded() {
        if (populationSpawned) return;
        populationSpawned = true;
        int count = Settings.num("devPopulation");
        if (count <= 0) return;
        Spawner s = resolveSpawner();
        int[] c; // centre = the player's square
        try { c = s.centre(); } catch (Throwable t) { guard.fail(t); return; }
        if (c == null) { Log.say("devPopulation: no player, nothing spawned"); return; }
        int cz = c[2];
        int[][] pts = ringPoints(count, 10, 16, c[0], c[1]);
        boolean failed = false;
        for (int[] pt : pts) {
            try {
                boolean ok = s.spawn(pt[0], pt[1], cz, pt[2]);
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

    public static void end(String reason) {
        end(reason, System.currentTimeMillis());
    }


    /** Package-private seam: one timestamp drives both the scene.end mark and the quit base. */
    static void end(String reason, long nowMs) {
        if (phase == Phase.DONE) return;
        try {
            if (action != null && phase == Phase.WINDOW) try { action.stop(); } catch (Throwable t) { guard.fail(t); }
            try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
            phase = Phase.DONE;
            Path f = marksFileForWrite();
            DevMarks.write(f, DevMarks.line("measure.end", nowMs, "failed: " + reason));
            DevMarks.write(f, DevMarks.line("scene.end", nowMs, "failed: " + reason));
            scheduleQuit(nowMs);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static boolean modsModalAnswered;

    /**
     * C-220 / R-261: Continue on a save whose mod list names a mod that is not installed makes vanilla's MainScreen ask "continue without
     * it?" (checkSavefileModal, Yes/No) and wait for a click, so a harness run with a missing mod sits in the menu forever. Answers Yes
     * through the modal's own click handler, once.
     */
    static void answerModsModal() {
        if (modsModalAnswered || !autoGuard.on || !Threads.main()) return;
        try {
            Object ms = zombie.Lua.LuaManager.env.rawget("MainScreen");
            Object inst = ms instanceof se.krka.kahlua.vm.KahluaTable k ? k.rawget("instance") : null;
            Object modal = inst instanceof se.krka.kahlua.vm.KahluaTable i ? i.rawget("checkSavefileModal") : null;
            if (!(modal instanceof se.krka.kahlua.vm.KahluaTable m)) return;
            Object cls = zombie.Lua.LuaManager.env.rawget("ISModalRichText");
            Object click = cls instanceof se.krka.kahlua.vm.KahluaTable c ? c.rawget("onClick") : null;
            Object yes = m.rawget("yes");
            if (click == null || yes == null) return;
            modsModalAnswered = true;
            Log.say("devAutoContinue: the save names a missing mod, answering the continue-without-it dialog with Yes");
            zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, click, m, yes);
        } catch (Throwable t) { autoGuard.fail(t); }
    }

    public static boolean shouldContinue(boolean menuBuilt, boolean firedBefore) {
        return menuBuilt && !firedBefore;
    }

    /**
     * Called every frame from ZombiePatches.onFrameEnd (GameWindow.frameStep, menu included). A hook on
     * MainScreenState.update never installs: that class is the game's entry point and loads before ZombieBuddy patches.
     */
    public static void autoContinueTick() {
        if (!autoContinue) return;
        if (joinStarted && !joinDone) { joinTick(); return; }
        if (autoContinued) { answerModsModal(); return; }
        if (!autoGuard.on) return;
        if (!Threads.main()) return;
        try {
            Object ms = zombie.Lua.LuaManager.env.rawget("MainScreen");
            se.krka.kahlua.vm.KahluaTable t = ms instanceof se.krka.kahlua.vm.KahluaTable k ? k : null;
            boolean menuBuilt = t != null && t.rawget("instance") != null;
            if (!shouldContinue(menuBuilt, autoContinued)) return;
            Object inst = menuBuilt ? t.rawget("instance") : null;
            if (inst instanceof se.krka.kahlua.vm.KahluaTable it) {
                Object d = it.rawget("delay");
                if (d instanceof Number n && n.doubleValue() > 0) return;
            }
            if (!join.isEmpty()) {
                Object jf = zombie.Lua.LuaManager.env.rawget("PZButterDevJoin");
                autoContinued = true;
                if (jf == null) { Log.say("devJoin off: PZButterDevJoin not loaded"); return; }
                DevMarks.writeAt("menu.ready", System.currentTimeMillis());
                joinStarted = true;
                Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, jf, join);
                if (r == null || r.length == 0 || !Boolean.TRUE.equals(r[0])) {
                    Log.say("devJoin: failed: " + (r != null && r.length > 1 ? r[1] : "no result"));
                    joinDone = true;
                }
                return;
            }
            if (!newSave.isEmpty()) {
                // a fresh save on the active mod list, through vanilla's own new-game calls (DevNewSave.lua)
                Object nf = zombie.Lua.LuaManager.env.rawget("PZButterDevNewSave");
                autoContinued = true;
                if (nf == null) { Log.say("devNewSave off: PZButterDevNewSave not loaded"); return; }
                DevMarks.writeAt("menu.ready", System.currentTimeMillis());
                Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, nf, newSave, newSaveAt);
                if (r == null || r.length == 0 || !Boolean.TRUE.equals(r[0]))
                    Log.say("devNewSave: failed: " + (r != null && r.length > 1 ? r[1] : "no result"));
                return;
            }
            Object fn = t.rawget("continueLatestSave");
            Object mode = t.rawget("latestSaveGameMode");
            Object world = t.rawget("latestSaveWorld");
            if (mode == null || world == null) {
                Log.say("devAutoContinue: no latest save");
                autoContinued = true;
                return;
            }
            if (fn == null) {
                Log.say("devAutoContinue off: MainScreen.continueLatestSave not found");
                autoContinued = true;
                return;
            }
            DevMarks.writeAt("menu.ready", System.currentTimeMillis());
            Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, fn, mode, world);
            if (r == null || r.length == 0 || !Boolean.TRUE.equals(r[0]))
                Log.say("devAutoContinue: continueLatestSave failed: " + (r != null && r.length > 1 ? r[1] : "no result"));
            autoContinued = true;
        } catch (Throwable t) { autoGuard.fail(t); }
    }

    /** After devJoin starts: the Lua tick clicks through the menus every frame until the world runs. */
    private static void joinTick() {
        if (!Threads.main()) return;
        try {
            Object tf = zombie.Lua.LuaManager.env.rawget("PZButterDevJoinTick");
            if (tf == null) { joinDone = true; return; }
            Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, tf);
            if (r != null && r.length > 1 && Boolean.TRUE.equals(r[0]) && Boolean.TRUE.equals(r[1])) joinDone = true;
        } catch (Throwable t) { autoGuard.fail(t); joinDone = true; }
    }

    private static Path marksFileForWrite() {
        Path p = marksFile;
        if (p == null) p = DevMarks.defaultMarksFile();
        return p;
    }

    private static void scheduleQuit(long eventNowMs) {
        if (!devSceneQuit) return;
        quitAtMs = eventNowMs + 3000L;
    }

    private static void fireQuitIfNeeded(long nowMs) {
        if (quitAtMs == 0) return;
        if (nowMs < quitAtMs) return;
        quitAtMs = 0;
        try { VirtualKeys.releaseAll(); } catch (Throwable t) { guard.fail(t); }
        Runnable q = resolveQuit();
        try { q.run(); } catch (Throwable t) { guard.fail(t); }
    }

    private static Runnable resolveQuit() {
        if (quit != null) return quit;
        return () -> zombie.core.Core.getInstance().quitToDesktop();
    }
}
