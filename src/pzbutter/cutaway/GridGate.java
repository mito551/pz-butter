package pzbutter;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.fboRenderChunk.FBORenderCutaways;

/**
 * Plan 5a buildings-in-front gate (Task 2): gridStackInterval runs the three building scans of recalculateGridStacks less often
 * while the player stays put (Plan 33 C2: points of interest, buildings to collapse, hidden levels, decided together),
 * and roofHideDebounceFrames holds the orphan-structure (carport roof) flag. The pure cores are tested in WorldTest;
 * the holder in WorldPatches calls them.
 */
final class GridGate {
    private GridGate() {}

    static final int PLAYERS = 4;
    private static final class Cfg {
        static final int INTERVAL = Settings.num("gridStackInterval"), ROOF_FRAMES = Settings.num("roofHideDebounceFrames");
    }

    // per-player state for the scan gate
    private static final boolean[] seen = new boolean[PLAYERS];
    private static final long[] lastRun = new long[PLAYERS];
    private static final int[] lastX = new int[PLAYERS], lastY = new int[PLAYERS], lastZ = new int[PLAYERS], lastFacing = new int[PLAYERS];

    // the roof flag's debounce, one per player (each player's scan writes the cell flag in turn): the held value, the frame a
    // differing reading first appeared (if pending), and where the held value was last confirmed
    private static final boolean[] held = new boolean[PLAYERS], pending = new boolean[PLAYERS];
    private static final long[] firstDiff = new long[PLAYERS];
    private static final float[] anchorX = new float[PLAYERS], anchorY = new float[PLAYERS];
    /** roofHideSpatial: this far from the anchor, a differing reading is a real crossing. */
    static final float CROSSING = 0.6f;
    private static boolean spatialOn;

    static void init() {
        spatialOn = Settings.flag("roofHideSpatial");
        WorldPatches.gridGuard.on = Settings.enabled && Settings.num("gridStackInterval") > 0;
        WorldPatches.roofGuard.on = Settings.enabled && Settings.num("roofHideDebounceFrames") > 0;
    }

    /** True when the scan must run for this player now; records the run. Runs every frame when interval is 0 or less. */
    static boolean shouldRun(int player, long frame, int camX, int camY, int camZ, int facing, boolean dirty, int interval) {
        facing &= 7;   // eight octants: 360° quantises to 8, which is the same octant as 0 (plan 5a follow-up)
        if (player < 0 || player >= PLAYERS) return true;
        boolean run = !seen[player] || dirty || frame - lastRun[player] >= interval
                || camX != lastX[player] || camY != lastY[player] || camZ != lastZ[player] || facing != lastFacing[player];
        if (run) {
            seen[player] = true;
            lastRun[player] = frame;
            lastX[player] = camX;
            lastY[player] = camY;
            lastZ[player] = camZ;
            lastFacing[player] = facing;
        }
        return run;
    }

    /**
     * Player p's held roof flag after one real scan. A reading that differs from the held value flips it once it has
     * differed for n frames; time is counted in frames, so several calls in one frame count once. With spatial, it also
     * flips at once when the player is {@link #CROSSING} tiles from where the held value was last confirmed, so only
     * jitter on a boundary (and a reading that changes while standing) waits.
     */
    static boolean debounce(int p, boolean raw, long frame, int n, float x, float y, boolean spatial) {
        if (raw == held[p]) { pending[p] = false; anchorX[p] = x; anchorY[p] = y; return raw; }
        float dx = x - anchorX[p], dy = y - anchorY[p];
        if (spatial && dx * dx + dy * dy >= CROSSING * CROSSING) { flip(p, raw, x, y); return raw; }
        if (!pending[p]) { pending[p] = true; firstDiff[p] = frame; return held[p]; }
        if (frame - firstDiff[p] >= n) flip(p, raw, x, y);
        return held[p];
    }

    private static void flip(int p, boolean raw, float x, float y) {
        held[p] = raw;
        pending[p] = false;
        anchorX[p] = x;
        anchorY[p] = y;
    }

    static boolean held(int p) { return held[p]; }

    /** What the last {@link #decide} said for each player: skip this call's three scans. */
    private static final boolean[] skipping = new boolean[PLAYERS];

    /**
     * Entry of the first scan (CalculatePointsOfInterest): decides for it and for the two that follow it in the same call.
     * An aiming or climbing player always runs: the points of interest then follow the mouse or the climb target, which
     * can move while the square and facing stay.
     */
    static boolean decide(long frame) {
        IsoCamera.FrameState fs = IsoCamera.frameState;
        IsoGridSquare sq = fs.camCharacterSquare;
        int p = fs.playerIndex;
        if (p < 0 || p >= PLAYERS) return false;
        if (sq == null) return skipping[p] = false;
        IsoPlayer pl = p < IsoPlayer.players.length ? IsoPlayer.players[p] : null;
        boolean forced = pl != null && (pl.dirtyRecalcGridStack || pl.isAiming() || pl.isClimbing());
        int facing = pl == null ? 0 : Math.round(pl.getDirectionAngle() / 45f);
        return skipping[p] = !shouldRun(p, frame, sq.getX(), sq.getY(), sq.getZ(), facing, forced, Cfg.INTERVAL);
    }

    /** The standing decision for the player being rendered. */
    static boolean skipped(int p) { return p >= 0 && p < PLAYERS && skipping[p]; }

    /** A gate that failed or was switched off leaves nothing skipped. */
    static void runAll() { java.util.Arrays.fill(skipping, false); }

    /** Exit of a real scan: the stock reading is in the cell flag; write this player's held value back. */
    static void scanned(Object cutaways, long frame) {
        IsoCell cell = ((FBORenderCutaways) cutaways).cell;
        int p = IsoCamera.frameState.playerIndex;
        if (cell == null || p < 0 || p >= PLAYERS) return;
        boolean raw = cell.occludedByOrphanStructureFlag;
        if (Cfg.ROOF_FRAMES <= 0) { held[p] = raw; pending[p] = false; return; }
        IsoPlayer pl = p < IsoPlayer.players.length ? IsoPlayer.players[p] : null;
        cell.occludedByOrphanStructureFlag = debounce(p, raw, frame, Cfg.ROOF_FRAMES,
            pl == null ? 0f : pl.getX(), pl == null ? 0f : pl.getY(), spatialOn && pl != null);
    }

    /** A skipped scan: the cell flag may hold another player's value; put this player's back. */
    static void skippedScan(Object cutaways) {
        IsoCell cell = ((FBORenderCutaways) cutaways).cell;
        int p = IsoCamera.frameState.playerIndex;
        if (cell != null && p >= 0 && p < PLAYERS) cell.occludedByOrphanStructureFlag = held[p];
    }

    static void resetForTest() {
        seen[0] = seen[1] = seen[2] = seen[3] = false;
        java.util.Arrays.fill(held, false);
        java.util.Arrays.fill(pending, false);
        java.util.Arrays.fill(firstDiff, 0);
        java.util.Arrays.fill(anchorX, 0);
        java.util.Arrays.fill(anchorY, 0);
        runAll();
    }
}
