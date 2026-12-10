package pzbutter;

import java.lang.invoke.VarHandle;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.WeakHashMap;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.LightingJNI;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * Plan 5a lighting checks (Task 1): occlusionSkipLightingOnly, lightInfoOncePerFrame, lightSwitchCheckMs and
 * lightingFps. The pure cores are tested in WorldTest; the holders in WorldPatches call them.
 */
final class LightChecks {
    private LightChecks() {}

    /** Every dirty flag except the lighting one (DIRTY_LIGHTING = 32). */
    static final long NON_LIGHT = ~FBORenderChunk.DIRTY_LIGHTING;

    static final class Cfg {
        static final int SWITCH_MS = Settings.num("lightSwitchCheckMs"), LIGHTING_FPS = Settings.num("lightingFps");
    }

    // private game members, read through handles (null when a member is missing: stock runs)
    private static VarHandle perPlayer, onScreenChunks;
    private static VarHandle square, updateTick, playerIndex;

    static void init() {
        WorldPatches.occlusionGuard.arm();
        WorldPatches.infoGuard.arm();
        WorldPatches.switchGuard.on = Settings.enabled && Settings.num("lightSwitchCheckMs") > 0;
        WorldPatches.fpsGuard.on = Settings.enabled && Settings.num("lightingFps") > 0;
        LightQueue.init();
        LightRead.guard.arm();
        LightRead.check = Settings.flag("devLightingReadCheck");
        RenderTopUp.init();
        ZoomRetain.init();
        TranslucentOrder.init();
        TreeLazy.init();
        SeeThroughBehind.init();
        WindGate.init();
        RoomSquares.init();
        CutawayReach.init();
        TreeDirect.init();
        ProgramGuards.init();
        PuddleCache.init();
        RenderPrep.init();
        HordeBatch.init();
        InvokeQueueStats.init();
        AtlasBatch.init();
        RenderPrewarm.init();
        PuddleVbo.init();
        FogPass.init();
        FogMask.init();
        if (Settings.enabled) initHandles();
    }

    private static void initHandles() {
        try {
            Class<?> data = Class.forName("zombie.iso.fboRenderChunk.FBORenderCell$PerPlayerData", false,
                                          FBORenderCell.class.getClassLoader());
            perPlayer = Game.field(FBORenderCell.class, "perPlayerData", Array.newInstance(data, 0).getClass());
            onScreenChunks = Game.field(data, "onScreenChunks", ArrayList.class);
            square = Game.field(LightingJNI.JNILighting.class, "square", IsoGridSquare.class);
            updateTick = Game.field(LightingJNI.JNILighting.class, "updateTick", int.class);
            playerIndex = Game.field(LightingJNI.JNILighting.class, "playerIndex", int.class);
        } catch (Throwable t) {
            Log.say("lighting handles not found: " + t);
        }
    }

    /** True when some on-screen level is dirty with a flag other than lighting. Levels dirty only for lighting do not count. */
    static boolean anyDirtyIgnoringLighting(long[] dirtyFlags, boolean[] dirty, boolean[] onScreen) {
        for (int i = 0; i < dirty.length; i++)
            if (onScreen[i] && dirty[i] && (dirtyFlags[i] & NON_LIGHT) != 0) return true;
        return false;
    }

    /** True when the on-screen chunk list can be read (the handles resolved). */
    static boolean hasChunkHandles() { return perPlayer != null && onScreenChunks != null; }

    /** The player's on-screen chunk list; null when a handle is missing. */
    static ArrayList<?> onScreen(Object cell, int p) {
        if (perPlayer == null || onScreenChunks == null) return null;
        Object[] players = (Object[]) perPlayer.get(cell);
        return (ArrayList<?>) onScreenChunks.get(players[p]);
    }

    /**
     * FBORenderCell.hasAnyDirtyChunkTextures for player p: the same walk over the on-screen chunks, asking each on-screen
     * level for dirt in {@code mask} (-1: any dirt, as stock asks). With {@code skipHeld} a level whose pair waits this
     * frame (bakeScheduler) does not count. Null when a handle is missing (the stock method then runs).
     */
    static Boolean anyDirty(Object cell, int p, long mask, boolean skipHeld) {
        ArrayList<?> chunks = onScreen(cell, p);
        if (chunks == null) return null;
        return anyDirty(chunks, p, mask, skipHeld, Core.getInstance().getZoom(p), FrameClock.frameNo);
    }

    /** The walk of {@link #anyDirty(Object, int, long, boolean)} over a given chunk list (the seam the tests use). */
    static Boolean anyDirty(ArrayList<?> chunks, int p, long mask, boolean skipHeld, float zoom, long frame) {
        for (int i = 0; i < chunks.size(); i++) {
            IsoChunk c = (IsoChunk) chunks.get(i);
            FBORenderLevels levels = c.getRenderLevels(p);
            for (int lvl = c.minLevel; lvl <= c.maxLevel; lvl++) {
                if (!levels.isOnScreen(lvl)) continue;
                if (!(mask == -1L ? levels.isDirty(lvl, zoom) : levels.isDirty(lvl, mask, zoom))) continue;
                if (skipHeld && !BakeHold.countsLevel(c, p, lvl, frame)) continue;
                return Boolean.TRUE;
            }
        }
        return Boolean.FALSE;
    }

    /**
     * True when a clean square may take this counter. A tick of -1 (never had lighting data) is never stamped: stock
     * invalidates the level on that first dirty square, and a stamp would hide it.
     */
    static boolean stampClean(int updateTick, int counter) {
        return updateTick != -1 && counter != -1 && updateTick != counter;
    }

    /** JNILighting.updateFBORenderChunk exit: a clean square takes the current counter, so later queries skip the native call. */
    static void lightInfoStamp(Object jni) {
        if (square == null || updateTick == null || playerIndex == null) return;
        IsoGridSquare sq = (IsoGridSquare) square.get(jni);
        if (sq.chunk == null) return;
        int counter = LightingJNI.getUpdateCounter((int) playerIndex.get(jni));
        int tick = (int) updateTick.get(jni);
        if (stampClean(tick, counter)) updateTick.set(jni, counter);
    }

    // lightSwitchCheckMs: the answer per switch, with the real time (ms at frame start) it was asked at. Weak keys; identity (IsoObject
    // does not override equals).
    private static final WeakHashMap<Object, long[]> switches = new WeakHashMap<>();

    // With FastTransform's field on the switch, the answer and its frame share one long; 0 means never stored.
    private static volatile boolean elecBound;
    private static java.lang.invoke.VarHandle elec;

    static long encode(long frame, boolean answer) { return frame * 2 + (answer ? 1 : 0) + 2; }
    static long decodeFrame(long v) { return (v - 2) >> 1; }
    static boolean decodeAnswer(long v) { return ((v - 2) & 1) != 0; }

    private static java.lang.invoke.VarHandle elec() {
        if (!elecBound) { elec = Game.field(zombie.iso.objects.IsoLightSwitch.class, "pzb$elec", long.class); elecBound = true; }
        return elec;
    }

    /** The stored answer when it is younger than ttl (same unit as now: milliseconds in the game), else null (ask again). */
    static Boolean switchMemo(Object sw, long frame, int ttl) {
        var h = elec();
        if (h == null || !(sw instanceof zombie.iso.objects.IsoLightSwitch s)) return mapMemo(sw, frame, ttl);
        long v = (long) h.get(s);
        if (v == 0) return null;
        long age = frame - decodeFrame(v);
        if (age < 0 || age >= ttl) return null;
        return decodeAnswer(v) ? Boolean.TRUE : Boolean.FALSE;
    }

    static void switchStore(Object sw, long frame, boolean answer) {
        var h = elec();
        if (h == null || !(sw instanceof zombie.iso.objects.IsoLightSwitch s)) { mapStore(sw, frame, answer); return; }
        h.set(s, encode(frame, answer));
    }

    private static synchronized Boolean mapMemo(Object sw, long frame, int ttl) {
        long[] e = switches.get(sw);
        if (e == null) return null;
        long age = frame - e[0];
        if (age < 0 || age >= ttl) return null;
        return e[1] != 0 ? Boolean.TRUE : Boolean.FALSE;
    }

    private static synchronized void mapStore(Object sw, long frame, boolean answer) {
        switches.put(sw, new long[] {frame, answer ? 1 : 0});
    }

    static synchronized void resetForTest() { switches.clear(); }

    /** Whether lightingFps is applied at this world start: only a rate above 0 (0 leaves the game's value). */
    static boolean applyFps(int n) { return n > 0; }

    /** IngameState.enter exit: sets the lighting thread's rate on every world start (the game clamps it to 1..120). */
    static void applyLightingFps() {
        if (!applyFps(Cfg.LIGHTING_FPS)) return;
        PerformanceSettings.instance.setLightingFPS(Cfg.LIGHTING_FPS);
    }
}
