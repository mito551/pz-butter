package pzbutter;

import java.lang.invoke.VarHandle;

/**
 * Dev main-menu automation (devAutoContinue, devNewSave, devJoin, Click to Start, and missing-mod modal):
 * split from SceneDriver so menu-boot state has its own guard and complete reset.
 */
public final class DevAutoBoot {
    private DevAutoBoot() {}

    public static final Guard guard = new Guard("devAutoContinue");

    private static final VarHandle FORCE_DONE_VH =
        Game.field(zombie.gameStates.GameLoadingState.class, "forceDone", boolean.class);

    private static volatile boolean autoContinue;
    private static volatile boolean autoContinued;
    private static volatile String newSave = "";
    private static volatile String newSaveAt = "13652,3136,0";
    private static volatile String join = "";
    private static boolean joinStarted, joinDone, modsModalAnswered, inWorld;
    private static Object lastModal;
    private static int modalsAnswered;

    /** devResetLua: 0 = off or done, 1 = the menu settles, 2 = asked for the reload, 3 = the new menu settles. */
    private static int resetStage;
    private static long resetNs;
    private static Object oldMenu;
    private static String shotName = "";

    /** True while it is busy. The reload runs in the menu's own update; the menu it builds is another Lua table. */
    private static boolean resetTick(Object menu, long now) {
        if (resetStage == 0) return false;
        if (resetNs == 0) resetNs = now;
        if (resetStage == 2 ? menu == oldMenu : now - resetNs < 20_000_000_000L) return true;
        switch (resetStage) {
            case 1 -> {
                zombie.core.Core.getInstance().TakeFullScreenshot(shotName + "reset-before.png");
                oldMenu = menu;
                // what low memory does to every large texture that is not on the screen (C-438b)
                if (MipTailStreaming.guard.on) Log.say("devResetLua: mipTailStreaming let go of " + MipTailStreaming.scanCold(Long.MAX_VALUE, HostMemGovernor.Level.CRITICAL, 1_000_000) + " of " + MipTailStreaming.trackedCount() + " textures");
                zombie.core.Core.getInstance().DelayResetLua("default", "devResetLua");
                Log.say("devResetLua: reload asked for");
            }
            case 2 -> Log.say("devResetLua: reloaded");
            default -> {
                zombie.core.Core.getInstance().TakeFullScreenshot(shotName + "reset-after.png");
                resetStage = -1;
                oldMenu = null;
                if (MipTailStreaming.guard.on) Log.say("devResetLua: mipTailStreaming loaded " + MipTailStreaming.promotions + " textures again, " + MipTailStreaming.demotedCount() + " not asked for");
            }
        }
        resetStage++;
        resetNs = now;
        return resetStage != 0;
    }

    static void init() {
        autoContinue = Settings.flag("devAutoContinue");
        resetStage = autoContinue && Settings.flag("devResetLua") ? 1 : 0;
        resetNs = 0;
        shotName = Settings.text("devSceneShotName");
        guard.on = autoContinue;
        if (autoContinue) Log.say("devAutoContinue: presses Continue and Click to Start once");
        newSave = Settings.enabled ? Settings.text("devNewSave").trim() : "";
        newSaveAt = Settings.text("devNewSaveAt").trim();
        join = Settings.enabled ? Settings.text("devJoin").trim() : "";
        if (!newSave.isEmpty() && autoContinue)
            Log.say("devNewSave: creates Sandbox world " + newSave + " at " + newSaveAt + " instead of Continue");
    }

    public static boolean active() { return autoContinue; }

    public static void disable() { autoContinue = false; }

    public static void clickToStart(Object self) {
        if (!autoContinue) return;
        if (FORCE_DONE_VH == null) return;
        if (IntroSkip.fastRejoin && IntroSkip.multiplayer()) return;   // then the world opens through fastRejoin or not at all: the join run proves it
        try { FORCE_DONE_VH.set(self, true); } catch (Throwable t) { guard.fail(t); }
    }

    public static boolean shouldContinue(boolean menuBuilt, boolean firedBefore) {
        return menuBuilt && !firedBefore;
    }

    /**
     * C-220 / R-261: Continue on a save whose mod list names a mod that is not installed makes vanilla's MainScreen ask
     * "continue without it?" (checkSavefileModal, Yes/No) and wait for a click; a save from an older game build then gets a
     * second "convert this save?" dialog in the same slot. Answers each new dialog with Yes, up to three.
     */
    static void answerModsModal() {
        if (modalsAnswered >= 3 || !guard.on || !Threads.main()) return;
        try {
            Object ms = zombie.Lua.LuaManager.env.rawget("MainScreen");
            Object inst = ms instanceof se.krka.kahlua.vm.KahluaTable k ? k.rawget("instance") : null;
            Object modal = inst instanceof se.krka.kahlua.vm.KahluaTable i ? i.rawget("checkSavefileModal") : null;
            if (!(modal instanceof se.krka.kahlua.vm.KahluaTable m) || m == lastModal) return;
            Object cls = zombie.Lua.LuaManager.env.rawget("ISModalRichText");
            Object click = cls instanceof se.krka.kahlua.vm.KahluaTable c ? c.rawget("onClick") : null;
            Object yes = m.rawget("yes");
            if (click == null || yes == null) return;
            modsModalAnswered = true;
            lastModal = m;
            modalsAnswered++;
            Log.say("devAutoContinue: the save names a missing mod, answering the continue-without-it dialog with Yes");
            zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, click, m, yes);
        } catch (Throwable t) { guard.fail(t); }
    }

    /**
     * Called every frame from Patches.onFrameEnd (GameWindow.frameStep, menu included). A hook on MainScreenState.update
     * never installs: that class is the game's entry point and loads before ZombieBuddy patches.
     */
    public static void tick() {
        if (!autoContinue || inWorld) return;
        if (joinStarted && !joinDone) { joinTick(); return; }
        if (autoContinued) { answerModsModal(); return; }
        if (!guard.on) return;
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
            if (resetTick(inst, System.nanoTime())) return;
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
        } catch (Throwable t) { guard.fail(t); }
    }

    private static int joinTicks;

    private static void joinTick() {
        if (!Threads.main()) return;
        try {
            Object tf = zombie.Lua.LuaManager.env.rawget("PZButterDevJoinTick");
            boolean say = ++joinTicks % 600 == 0;
            if (tf == null) {   // the connect is reloading Lua: DevJoin.lua is not back yet
                if (say) Log.say("devJoin: tick " + joinTicks + ", no tick function; PZButter " + (zombie.Lua.LuaManager.env.rawget("PZButter") != null)
                    + ", MainScreen " + (zombie.Lua.LuaManager.env.rawget("MainScreen") != null)
                    + ", ISContextMenu " + (zombie.Lua.LuaManager.env.rawget("ISContextMenu") != null)
                    + ", mods " + zombie.ZomboidFileSystem.instance.getModIDs());
                return;
            }
            Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, tf, Boolean.TRUE);
            if (say) Log.say("devJoin: tick " + joinTicks + ", returned " + java.util.Arrays.toString(r));
            if (r != null && r.length > 1 && Boolean.TRUE.equals(r[0]) && Boolean.TRUE.equals(r[1])) joinDone = true;
        } catch (Throwable t) { guard.fail(t); joinDone = true; }
    }

    /** devReenter: press Continue once more (the save just left, so never devNewSave again). */
    static void again() {
        inWorld = true;   // the pause menu is MainScreen too: nothing is pressed until the world is gone
        autoContinued = false;
        newSave = "";
    }

    static void leftWorld() { inWorld = false; }

    public static void resetForTest() {
        guard.on = false;
        autoContinue = false;
        autoContinued = false;
        inWorld = false;
        modsModalAnswered = false;
        lastModal = null;
        modalsAnswered = 0;
        newSave = "";
        newSaveAt = "13652,3136,0";
        join = "";
        joinStarted = false;
        joinDone = false;
    }
}
