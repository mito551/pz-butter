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

    /**
     * Flat packed per-player scan state (4 longs per player, zero pointer chase):
     * [base + 0] = (camX << 32) | (camY & 0xFFFFFFFFL)
     * [base + 1] = ((long) camZ << 4) | (facing & 7)   (-1L when unseen; valid values have bit 3 == 0 so never equal -1L)
     * [base + 2] = lastRun frame
     */
    private static final long[] RUN = new long[PLAYERS * 4];
    /** Packed debounce bitmask for all 4 players: bits 0..3 = held[p], bits 4..7 = pending[p] (zero array loads on hot path). */
    private static int debBits;
    private static final long[] FIRST_DIFF = new long[PLAYERS];
    private static final float[] ANCHOR_X = new float[PLAYERS], ANCHOR_Y = new float[PLAYERS];
    private static int skipMask;

    static { resetForTest(); }

    /** roofHideSpatial: this far from the anchor, a differing reading is a real crossing. */
    static final float CROSSING = 0.6f;
    private static final float CROSSING_SQ = CROSSING * CROSSING;
    private static boolean spatialOn;

    static void init() {
        spatialOn = Settings.flag("roofHideSpatial");
        WorldPatches.gridGuard.on = Settings.enabled && Settings.num("gridStackInterval") > 0;
        WorldPatches.roofGuard.on = Settings.enabled && Settings.num("roofHideDebounceFrames") > 0;
    }

    /** True when the scan must run for this player now; records the run. Runs every frame when interval is 0 or less. */
    static boolean shouldRun(int player, long frame, int camX, int camY, int camZ, int facing, boolean dirty, int interval) {
        if ((player & ~3) != 0) return true;
        int base = player << 2;
        long xy = ((long) camX << 32) | (camY & 0xFFFFFFFFL);
        long zf = ((long) camZ << 4) | (facing & 7);
        long[] r = RUN;
        if (!dirty && r[base] == xy && r[base + 1] == zf && frame - r[base + 2] < interval) {
            return false;
        }
        r[base] = xy;
        r[base + 1] = zf;
        r[base + 2] = frame;
        return true;
    }

    /**
     * Player p's held roof flag after one real scan. A reading that differs from the held value flips it once it has
     * differed for n frames; time is counted in frames, so several calls in one frame count once. With spatial, it also
     * flips at once when the player is {@link #CROSSING} tiles from where the held value was last confirmed, so only
     * jitter on a boundary (and a reading that changes while standing) waits.
     */
    static boolean debounce(int p, boolean raw, long frame, int n, float x, float y, boolean spatial) {
        int b = debBits;
        // Hot path: held == raw and pending == false -> single bit-test on debBits, zero array accesses when !spatial
        if (((b >>> p) & 0x11) == (raw ? 1 : 0)) {
            if (spatial) { ANCHOR_X[p] = x; ANCHOR_Y[p] = y; }
            return raw;
        }
        return debounceSlow(p, raw, b, frame, n, x, y, spatial);
    }

    private static boolean debounceSlow(int p, boolean raw, int b, long frame, int n, float x, float y, boolean spatial) {
        int bit = 1 << p;
        int pbit = bit << 4;
        boolean h = (b & bit) != 0;
        if (raw == h) {
            debBits = b & ~pbit;
            if (spatial) { ANCHOR_X[p] = x; ANCHOR_Y[p] = y; }
            return raw;
        }
        if (spatial) {
            float dx = x - ANCHOR_X[p], dy = y - ANCHOR_Y[p];
            if (dx * dx + dy * dy >= CROSSING_SQ) {
                debBits = (raw ? (b | bit) : (b & ~bit)) & ~pbit;
                ANCHOR_X[p] = x; ANCHOR_Y[p] = y;
                return raw;
            }
        }
        if ((b & pbit) == 0) {
            debBits = b | pbit;
            FIRST_DIFF[p] = frame;
            return h;
        }
        if (frame - FIRST_DIFF[p] >= n) {
            debBits = (raw ? (b | bit) : (b & ~bit)) & ~pbit;
            if (spatial) { ANCHOR_X[p] = x; ANCHOR_Y[p] = y; }
            return raw;
        }
        return h;
    }

    static boolean held(int p) { return (debBits & (1 << p)) != 0; }

    /**
     * Entry of the first scan (CalculatePointsOfInterest): decides for it and for the two that follow it in the same call.
     * An aiming or climbing player always runs: the points of interest then follow the mouse or the climb target, which
     * can move while the square and facing stay.
     */
    static boolean decide(long frame) {
        IsoCamera.FrameState fs = IsoCamera.frameState;
        int p = fs.playerIndex;
        if ((p & ~3) != 0) return false;
        int bit = 1 << p;
        IsoGridSquare sq = fs.camCharacterSquare;
        if (sq == null) { skipMask &= ~bit; return false; }
        IsoPlayer[] pls = IsoPlayer.players;
        IsoPlayer pl = p < pls.length ? pls[p] : null;
        boolean forced = pl != null && (pl.dirtyRecalcGridStack || pl.isAiming() || pl.isClimbing());
        int facing = pl == null ? 0 : Math.round(pl.getDirectionAngle() / 45f);
        boolean skip = !shouldRun(p, frame, sq.getX(), sq.getY(), sq.getZ(), facing, forced, Cfg.INTERVAL);
        if (skip) skipMask |= bit; else skipMask &= ~bit;
        return skip;
    }

    /** The standing decision for the player being rendered. */
    static boolean skipped(int p) { return (p & ~3) == 0 && (skipMask & (1 << p)) != 0; }

    /** A gate that failed or was switched off leaves nothing skipped. */
    static void runAll() { skipMask = 0; }

    /** Exit of a real scan: the stock reading is in the cell flag; write this player's held value back. */
    static void scanned(Object cutaways, long frame) {
        IsoCell cell = ((FBORenderCutaways) cutaways).cell;
        int p = IsoCamera.frameState.playerIndex;
        if (cell == null || (p & ~3) != 0) return;
        boolean raw = cell.occludedByOrphanStructureFlag;
        int roofFrames = Cfg.ROOF_FRAMES;
        if (roofFrames <= 0) {
            int bit = 1 << p;
            int pbit = bit << 4;
            debBits = (raw ? (debBits | bit) : (debBits & ~bit)) & ~pbit;
            return;
        }
        IsoPlayer[] pls = IsoPlayer.players;
        IsoPlayer pl = p < pls.length ? pls[p] : null;
        boolean sp = spatialOn && pl != null;
        cell.occludedByOrphanStructureFlag = debounce(p, raw, frame, roofFrames,
            sp ? pl.getX() : 0f, sp ? pl.getY() : 0f, sp);
    }

    /** A skipped scan: the cell flag may hold another player's value; put this player's back. */
    static void skippedScan(Object cutaways) {
        IsoCell cell = ((FBORenderCutaways) cutaways).cell;
        int p = IsoCamera.frameState.playerIndex;
        if (cell != null && (p & ~3) == 0) cell.occludedByOrphanStructureFlag = (debBits & (1 << p)) != 0;
    }

    static void resetForTest() {
        for (int p = 0; p < PLAYERS; p++) {
            int base = p << 2;
            RUN[base] = 0L;
            RUN[base + 1] = -1L;   // bit 3 set: never matches any ((long) camZ << 4) | (facing & 7)
            RUN[base + 2] = 0L;
            FIRST_DIFF[p] = 0L;
            ANCHOR_X[p] = 0f;
            ANCHOR_Y[p] = 0f;
        }
        debBits = 0;
        skipMask = 0;
    }
}
