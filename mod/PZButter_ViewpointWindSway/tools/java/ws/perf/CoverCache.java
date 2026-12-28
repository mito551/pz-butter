package ws.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.HashMap;
import java.util.function.LongSupplier;

/**
 * Wind Sway plan P2 (F2). LeafFall.coverRows(from, to) fills the leaf scan's cover grid (113 x 113 columns, byte = storeys under a roof or
 * indoors) with about 8100 getGridSquare + getRoom/isOutside calls per scan tick. Held (-Dpzbutter.ws.coverCache=true): each column's answer is
 * remembered per 8 x 8 block of squares for TTL_MS, so a scan walks only what has not been seen lately. The answer for a column is the target's own
 * rule: count z = 0.. while the square exists and has a room or is not outside. A roof built or removed shows up after at most TTL_MS.
 * Single player, game thread (the scan runs in Lua on the game thread).
 */
public final class CoverCache {
    private CoverCache() {}

    public static final Gate gate = Gate.held("coverCache");
    public static final long TTL_MS = 20_000;
    static final int MAX_BLOCKS = 20_000;
    static final int SIDE = 56, WIDTH = 113, STOREYS = 8;

    /** The storeys of cover over one column; the live one asks the game's cell. */
    public interface Probe { int storeys(int x, int y); }

    private static final class Block {
        final byte[] v = new byte[64];
        long at;
        int missing = 64;
        Block() { java.util.Arrays.fill(v, (byte) -1); }
    }

    // Primitive open-addressed long -> Block table (zero Long boxing; block-hoisted lookups across 8-row strips).
    private static final long EMPTY = Long.MIN_VALUE;
    private static long[] bKeys = new long[512];
    private static Block[] bVals = new Block[512];
    private static int bSize;
    /** Scratch strip of blocks for one 8-row chunk band (WIDTH=113 spans at most 16 blocks horizontally). */
    private static final Block[] stripBlocks = new Block[16];
    static { java.util.Arrays.fill(bKeys, EMPTY); }

    public static volatile LongSupplier clockMs = () -> System.nanoTime() / 1_000_000;
    static long hits, misses;

    private static int mix(long k) {
        k ^= (k >>> 33);
        k *= 0xff51afd7ed558ccdL;
        return (int) (k ^ (k >>> 33));
    }

    private static void growBlocks() {
        int n = bKeys.length << 1, mask = n - 1;
        long[] nk = new long[n];
        Block[] nv = new Block[n];
        java.util.Arrays.fill(nk, EMPTY);
        for (int i = 0; i < bKeys.length; i++) {
            long k = bKeys[i];
            if (k == EMPTY) continue;
            int s = mix(k) & mask;
            while (nk[s] != EMPTY) s = (s + 1) & mask;
            nk[s] = k; nv[s] = bVals[i];
        }
        bKeys = nk; bVals = nv;
    }

    private static Block getOrCreate(long key, long now) {
        if (key == EMPTY) key = EMPTY + 1;
        long[] ks = bKeys;
        int mask = ks.length - 1, s = mix(key) & mask;
        while (true) {
            long k = ks[s];
            if (k == key) {
                Block b = bVals[s];
                if (now - b.at > TTL_MS || now < b.at) {
                    java.util.Arrays.fill(b.v, (byte) -1);
                    b.missing = 64;
                    b.at = now;
                }
                return b;
            }
            if (k == EMPTY) {
                if ((bSize + 1) * 3 >= ks.length * 2) {
                    growBlocks();
                    ks = bKeys; mask = ks.length - 1; s = mix(key) & mask;
                    while (ks[s] != EMPTY) s = (s + 1) & mask;
                }
                Block b = new Block();
                b.at = now;
                ks[s] = key;
                bVals[s] = b;
                bSize++;
                return b;
            }
            s = (s + 1) & mask;
        }
    }

    /** Fills out[(row + 56) * 113 + col] for the rows [from, to] (clamped to -56..56) of the grid whose corner is (x0, y0). */
    public static void fill(byte[] out, int x0, int y0, int from, int to, Probe probe) {
        long now = clockMs.getAsLong();
        if (bSize > MAX_BLOCKS) { java.util.Arrays.fill(bKeys, EMPTY); java.util.Arrays.fill(bVals, null); bSize = 0; }
        int r0 = Math.max(from, -SIDE), r1 = Math.min(to, SIDE);
        if (r0 > r1) return;
        int bx0 = x0 >> 3, bx1 = (x0 + WIDTH - 1) >> 3;
        int nBlocks = bx1 - bx0 + 1;
        int firstLx = x0 & 7;
        int cachedBy = Integer.MIN_VALUE;
        Block[] strip = stripBlocks;
        long hAcc = 0, mAcc = 0;
        for (int row = r0; row <= r1; row++) {
            int y = y0 + SIDE + row;
            int by = y >> 3;
            if (by != cachedBy) {
                cachedBy = by;
                long byLow = by & 0xffffffffL;
                for (int bi = 0; bi < nBlocks; bi++) {
                    strip[bi] = getOrCreate(((long) (bx0 + bi) << 32) ^ byLow, now);
                }
            }
            int ly = (y & 7) << 3;
            int rowOff = (row + SIDE) * WIDTH;
            int col = 0;
            for (int bi = 0; bi < nBlocks; bi++) {
                Block b = strip[bi];
                byte[] bv = b.v;
                int lx = bi == 0 ? firstLx : 0;
                int run = Math.min(8 - lx, WIDTH - col);
                if (b.missing == 0) {
                    System.arraycopy(bv, ly | lx, out, rowOff + col, run);
                    hAcc += run;
                } else {
                    int x = x0 + col;
                    for (int k = 0; k < run; k++) {
                        int idx = ly | (lx + k);
                        int n = bv[idx];
                        if (n < 0) {
                            n = probe.storeys(x + k, y);
                            bv[idx] = (byte) n;
                            b.missing--;
                            mAcc++;
                        } else {
                            hAcc++;
                        }
                        out[rowOff + col + k] = (byte) n;
                    }
                }
                col += run;
            }
        }
        hits += hAcc;
        misses += mAcc;
    }

    // ---- the live side: the target's private state, reached through handles resolved once; a failure turns the item off ----
    private static VarHandle building2;
    private static MethodHandle x0, y0, storeys;

    private static void resolve() throws ReflectiveOperationException {
        Class<?> fall = Gate.cls("viewpointwind.LeafFall"), cover = Gate.cls("viewpointwind.LeafFall$Cover");
        building2 = Gate.staticField(fall, "building2", cover);
        var l = MethodHandles.privateLookupIn(cover, MethodHandles.lookup());
        x0 = l.findVirtual(cover, "x0", MethodType.methodType(int.class)).asType(MethodType.methodType(int.class, Object.class));
        y0 = l.findVirtual(cover, "y0", MethodType.methodType(int.class)).asType(MethodType.methodType(int.class, Object.class));
        storeys = l.findVirtual(cover, "storeys", MethodType.methodType(byte[].class)).asType(MethodType.methodType(byte[].class, Object.class));
    }

    static int liveStoreys(zombie.iso.IsoCell cell, int x, int y) {
        int n = 0;
        for (int z = 0; z < STOREYS; z++) {
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, z);
            if (sq == null || (sq.getRoom() == null && sq.isOutside())) break;
            n++;
        }
        return n;
    }

    /** True when the original coverRows must be skipped (its job is done here). Never throws. */
    public static boolean skip(int from, int to) {
        if (!gate.on) return false;
        try {
            if (building2 == null) resolve();
            Object cover = building2.get();
            zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
            zombie.iso.IsoCell cell = w == null ? null : w.getCell();
            if (cover == null || cell == null) return false;   // the original returns at once in this case too
            fill((byte[]) storeys.invokeExact(cover), (int) x0.invokeExact(cover), (int) y0.invokeExact(cover), from, to,
                (x, y) -> liveStoreys(cell, x, y));
            return true;
        } catch (Throwable t) {
            gate.fail(t);
            return false;
        }
    }

    public static void forget() { java.util.Arrays.fill(bKeys, EMPTY); java.util.Arrays.fill(bVals, null); bSize = 0; hits = misses = 0; }
}
