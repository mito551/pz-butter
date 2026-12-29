package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.concurrent.atomic.LongAdder;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.network.ServerMap;

/**
 * serverLosFast: for each player who has moved, the server's LOS thread asks ServerMap for each of 96 x 96 x 16 squares by its
 * coordinates, 60 % of that thread's time (eight players, 2026-12-23), and the game thread waits for it before an area is finished or
 * unloaded. Consecutive squares lie in the same map chunk and vertical column: L0 caches the active (x, y) column's squares[][] table
 * (15/16 hits in the z loop), L1 caches the last chunk, and L2 caches the 16x16 chunk window so inner y-sweeps never re-walk ServerMap.
 * Before that, 640,000 answers for the last player are emptied one by one; here row by row. ServerMap changes only while this thread is stopped.
 */
@On(Threads.Kind.ANY)
public final class LosColumns {
    private LosColumns() {}

    public static final Guard guard = Guard.auto("serverLosFast");
    static final String CLS = "zombie/network/ServerLOS$LOSThread";
    private static final LongAdder WORK = Work.counter("serverLosFast");
    private static final IsoGridSquare[][] EMPTY_SQ = new IsoGridSquare[0][];

    // the LOS thread only
    private static long lastXY = Long.MIN_VALUE;
    private static IsoGridSquare[][] lastSquares = EMPTY_SQ;
    private static int lastMin, lastSpan, lastSlot;
    private static int lastCx = Integer.MIN_VALUE, lastCy;

    private static final int SHIFT = 4, MASK = (1 << SHIFT) - 1, SLOTS = 1 << (SHIFT * 2);
    private static final IsoChunk[] cache = new IsoChunk[SLOTS];
    private static final int[] cacheGen = new int[SLOTS];
    private static final long[] cacheKey = new long[SLOTS];
    private static int gen = 1;

    static { WorldExit.join("serverLosFast", LosColumns::clear); }

    private static void clear() {
        lastXY = Long.MIN_VALUE;
        lastSquares = EMPTY_SQ;
        lastSpan = 0;
        lastCx = Integer.MIN_VALUE;
        Arrays.fill(cache, null);
        Arrays.fill(cacheGen, 0);
        gen = 1;
    }

    /** calcLOS starts. Public (both): the rewritten class calls them. */
    public static void begin() {
        lastXY = Long.MIN_VALUE;
        lastSquares = EMPTY_SQ;
        lastSpan = 0;
        lastCx = Integer.MIN_VALUE;
        Arrays.fill(cache, null);   // drops strong refs to unloaded chunks between LOS passes (~80 ns vs 147k squares)
        if (++gen == 0) { Arrays.fill(cacheGen, 0); gen = 1; }
        WORK.increment();
    }

    /** ServerMap.getGridSquare(x, y, z). */
    public static IsoGridSquare at(ServerMap map, int x, int y, int z) {
        if (!guard.on) return map.getGridSquare(x, y, z);
        long xy = ((long) x << 32) | (y & 0xFFFFFFFFL);
        if (xy == lastXY) {
            int zi = z - lastMin;
            if (Integer.compareUnsigned(zi, lastSpan) < 0) {
                IsoGridSquare[] level = lastSquares[zi];
                return level != null ? level[lastSlot] : null;
            }
            return null;
        }
        return atSlow(map, x, y, z, xy);
    }

    private static IsoGridSquare atSlow(ServerMap map, int x, int y, int z, long xy) {
        int cx = x >> 3, cy = y >> 3;
        int slot = ((y & 7) << 3) | (x & 7);
        lastXY = xy;
        lastSlot = slot;
        if (cx == lastCx && cy == lastCy) {
            int zi = z - lastMin;
            if (Integer.compareUnsigned(zi, lastSpan) < 0) {
                IsoGridSquare[] level = lastSquares[zi];
                return level != null ? level[slot] : null;
            }
            return null;
        }
        int idx = ((cx & MASK) << SHIFT) | (cy & MASK);
        long key = ((long) cx << 32) | (cy & 0xFFFFFFFFL);
        IsoChunk c;
        if (cacheGen[idx] == gen && cacheKey[idx] == key) {
            c = cache[idx];
        } else {
            c = IsoWorld.instance.isValidSquare(x, y, 0) ? map.getChunk(cx, cy) : null;   // the world ends on a chunk's edge
            cache[idx] = c;
            cacheKey[idx] = key;
            cacheGen[idx] = gen;
        }
        lastCx = cx;
        lastCy = cy;
        if (c == null || c.squares == null) {
            lastSquares = EMPTY_SQ;
            lastSpan = 0;
            return null;
        }
        IsoGridSquare[][] sq = c.squares;
        int min = c.minLevel;
        int span = Math.min(sq.length, c.maxLevel - min + 1);
        lastSquares = sq;
        lastMin = min;
        lastSpan = Math.max(0, span);
        int zi = z - min;
        if (Integer.compareUnsigned(zi, lastSpan) < 0) {
            IsoGridSquare[] level = sq[zi];
            return level != null ? level[slot] : null;
        }
        return null;
    }

    /** LosUtil.sizeX where the loop that empties the last player's answers asks for it: they are emptied row by row, and 0 ends the loop. */
    public static int emptied() {
        if (!guard.on) return LosUtil.sizeX;
        for (byte[][] column : LosUtil.cachedresults[0].cachedresults) for (byte[] row : column) Arrays.fill(row, (byte) 0);
        return 0;
    }

    /** Null unless calcLOS asks ServerMap for a square, and for the size of the answers, exactly once each. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        byte[] out = Rewrites.swap(CLS, "calcLOS", "zombie/network/ServerMap.getGridSquare(III)Lzombie/iso/IsoGridSquare;", 1, "pzbutter.LosColumns", "at").apply(bytes, loader);
        ClassDesc self = ClassDesc.of("pzbutter.LosColumns");
        return Edit.in(out, loader, CLS, "calcLOS", Edit.start(b -> b.invokestatic(self, "begin", ConstantDescs.MTD_void)),
            Edit.at(1, Edit.field(Opcode.GETSTATIC, "zombie/iso/LosUtil", "sizeX"), (b, e, n) -> b.invokestatic(self, "emptied", MethodTypeDesc.of(ConstantDescs.CD_int))));
    }
}
