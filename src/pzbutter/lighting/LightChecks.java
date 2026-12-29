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
 * Plan 5a lighting checks (Task 1): occlusionSkipLightingOnly, lightInfoOncePerFrame and
 * lightSwitchCheckMs. The pure cores are tested in WorldTest; the holders in WorldPatches call them.
 */
final class LightChecks {
    private LightChecks() {}

    /** Every dirty flag except the lighting one (DIRTY_LIGHTING = 32). */
    static final long NON_LIGHT = ~FBORenderChunk.DIRTY_LIGHTING;

    static final class Cfg {
        static final int SWITCH_MS = Settings.num("lightSwitchCheckMs");
    }

    /** Static-final handles in a lazy holder so C2 folds every field access without VarHandleGuards. */
    private static final class Handles {
        static final VarHandle PER_PLAYER, ON_SCREEN_CHUNKS, SQUARE, UPDATE_TICK, PLAYER_INDEX;
        static final boolean CHUNK_OK, JNI_OK;
        static {
            VarHandle pp = null, osc = null, sq = null, ut = null, pi = null;
            try {
                Class<?> data = Class.forName("zombie.iso.fboRenderChunk.FBORenderCell$PerPlayerData", false,
                                              FBORenderCell.class.getClassLoader());
                pp = Game.field(FBORenderCell.class, "perPlayerData", Array.newInstance(data, 0).getClass());
                osc = Game.field(data, "onScreenChunks", ArrayList.class);
                sq = Game.field(LightingJNI.JNILighting.class, "square", IsoGridSquare.class);
                ut = Game.field(LightingJNI.JNILighting.class, "updateTick", int.class);
                pi = Game.field(LightingJNI.JNILighting.class, "playerIndex", int.class);
            } catch (Throwable t) {
                Log.say("lighting handles not found: " + t);
            }
            PER_PLAYER = pp; ON_SCREEN_CHUNKS = osc; SQUARE = sq; UPDATE_TICK = ut; PLAYER_INDEX = pi;
            CHUNK_OK = pp != null && osc != null;
            JNI_OK = sq != null && ut != null && pi != null;
        }
    }

    static void init() {
        WorldPatches.occlusionGuard.arm();
        WorldPatches.infoGuard.arm();
        WorldPatches.switchGuard.on = Settings.enabled && Settings.num("lightSwitchCheckMs") > 0;
        LightQueue.init();
        LightRead.guard.arm();
        LightRead.check = Settings.flag("devLightingReadCheck");
        RenderTopUp.init();
        ZoomRetain.init();
        TranslucentOrder.init();
        SeeThrough.init();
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
        InvokeQueueStats.init();   // @dev
        AtlasBatch.init();
        RenderPrewarm.init();
        PuddleVbo.init();
        FogPass.init();
        FogMask.init();
        if (Settings.enabled) initHandles();
    }

    private static void initHandles() {
        // Trigger lazy holder initialization once when enabled.
        boolean ignored = Handles.JNI_OK;
    }

    /** True when some on-screen level is dirty with a flag other than lighting. Levels dirty only for lighting do not count. */
    static boolean anyDirtyIgnoringLighting(long[] dirtyFlags, boolean[] dirty, boolean[] onScreen) {
        for (int i = 0; i < dirty.length; i++)
            if (onScreen[i] && dirty[i] && (dirtyFlags[i] & NON_LIGHT) != 0) return true;
        return false;
    }

    /** True when the on-screen chunk list can be read (the handles resolved). */
    static boolean hasChunkHandles() { return Handles.CHUNK_OK; }

    /** The player's on-screen chunk list; null when a handle is missing. */
    static ArrayList<?> onScreen(Object cell, int p) {
        if (!Handles.CHUNK_OK) return null;
        Object[] players = (Object[]) Handles.PER_PLAYER.get((FBORenderCell) cell);
        return (ArrayList<?>) Handles.ON_SCREEN_CHUNKS.get(players[p]);
    }

    /**
     * FBORenderCell.hasAnyDirtyChunkTextures for player p: the same walk over the on-screen chunks, asking each on-screen
     * level for dirt in {@code mask} (-1: any dirt, as stock asks). With {@code skipHeld} a level whose pair waits this
     * frame (bakeScheduler) does not count, if it has a square count to draw by. Null when a handle is missing (the stock method then runs).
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
                // F-021: a waiting level with no counted squares must be counted again: stock draws nothing of it and frees its texture (C-376)
                if (skipHeld && levels.getRenderedSquaresCount(lvl) > 0 && !BakeHold.countsLevel(c, p, lvl, frame)) continue;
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
        if (!Handles.JNI_OK) return;
        LightingJNI.JNILighting jl = (LightingJNI.JNILighting) jni;
        IsoGridSquare sq = (IsoGridSquare) Handles.SQUARE.get(jl);
        if (sq.chunk == null) return;
        int counter = LightingJNI.getUpdateCounter((int) Handles.PLAYER_INDEX.get(jl));
        int tick = (int) Handles.UPDATE_TICK.get(jl);
        if (stampClean(tick, counter)) Handles.UPDATE_TICK.set(jl, counter);
    }

    // lightSwitchCheckMs: the answer per switch, with the real time (ms at frame start) it was asked at. Weak keys; identity (IsoObject
    // does not override equals).
    private static final WeakHashMap<Object, long[]> switches = new WeakHashMap<>();

    // With FastTransform's field on the switch, the answer and its frame share one long; 0 means never stored.
    private static final class ElecHandle {
        static final VarHandle VH = Game.field(zombie.iso.objects.IsoLightSwitch.class, "pzb$elec", long.class);
    }

    static long encode(long frame, boolean answer) { return frame * 2 + (answer ? 1 : 0) + 2; }
    static long decodeFrame(long v) { return (v - 2) >> 1; }
    static boolean decodeAnswer(long v) { return ((v - 2) & 1) != 0; }

    /** Primitive version for hot advice: -1 = miss, 0 = false, 1 = true. */
    static int switchMemoInt(Object sw, long frame, int ttl) {
        VarHandle h = ElecHandle.VH;
        if (h == null || !(sw instanceof zombie.iso.objects.IsoLightSwitch s)) return mapMemoInt(sw, frame, ttl);
        long v = (long) h.get(s);
        if (v == 0) return -1;
        long age = frame - decodeFrame(v);
        if (age < 0 || age >= ttl) return -1;
        return (int) ((v - 2) & 1);
    }

    /** The stored answer when it is younger than ttl (same unit as now: milliseconds in the game), else null (ask again). */
    static Boolean switchMemo(Object sw, long frame, int ttl) {
        int r = switchMemoInt(sw, frame, ttl);
        return r < 0 ? null : (r != 0 ? Boolean.TRUE : Boolean.FALSE);
    }

    static void switchStore(Object sw, long frame, boolean answer) {
        VarHandle h = ElecHandle.VH;
        if (h == null || !(sw instanceof zombie.iso.objects.IsoLightSwitch s)) { mapStore(sw, frame, answer); return; }
        h.set(s, encode(frame, answer));
    }

    private static synchronized int mapMemoInt(Object sw, long frame, int ttl) {
        long[] e = switches.get(sw);
        if (e == null) return -1;
        long age = frame - e[0];
        if (age < 0 || age >= ttl) return -1;
        return e[1] != 0 ? 1 : 0;
    }

    private static synchronized void mapStore(Object sw, long frame, boolean answer) {
        long[] e = switches.get(sw);
        if (e == null) switches.put(sw, new long[] {frame, answer ? 1 : 0});
        else { e[0] = frame; e[1] = answer ? 1 : 0; }
    }

    static synchronized void resetForTest() { switches.clear(); }
}
