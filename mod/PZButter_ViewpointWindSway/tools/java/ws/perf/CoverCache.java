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

    private static final class Block { byte[] v = new byte[64]; long at; Block() { java.util.Arrays.fill(v, (byte) -1); } }

    private static final HashMap<Long, Block> blocks = new HashMap<>();
    public static volatile LongSupplier clockMs = () -> System.nanoTime() / 1_000_000;
    static long hits, misses;

    /** Fills out[(row + 56) * 113 + col] for the rows [from, to] (clamped to -56..56) of the grid whose corner is (x0, y0). */
    public static void fill(byte[] out, int x0, int y0, int from, int to, Probe probe) {
        long now = clockMs.getAsLong();
        if (blocks.size() > MAX_BLOCKS) blocks.clear();
        for (int row = Math.max(from, -SIDE); row <= Math.min(to, SIDE); row++) {
            int y = y0 + SIDE + row;
            for (int col = 0; col < WIDTH; col++) {
                int x = x0 + col;
                long key = ((long) (x >> 3) << 32) ^ ((y >> 3) & 0xffffffffL);
                Block b = blocks.get(key);
                if (b == null || now - b.at > TTL_MS || now < b.at) {
                    b = new Block();
                    b.at = now;
                    blocks.put(key, b);
                }
                int i = ((y & 7) << 3) | (x & 7);
                int n = b.v[i];
                if (n < 0) { n = probe.storeys(x, y); b.v[i] = (byte) n; misses++; } else hits++;
                out[(row + SIDE) * WIDTH + col] = (byte) n;
            }
        }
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

    public static void forget() { blocks.clear(); hits = misses = 0; }
}
