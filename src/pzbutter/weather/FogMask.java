package pzbutter;

import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * fogMaskCache (Plan 33 C5 step 1): ImprovedFog.renderRowsBehind asks for every grid position whether fog covers it (no square, or outdoors and
 * not in a room). The answer is kept per chunk level as two 64-bit words and asked again after fogMaskFrames frames, or when the chunk
 * level's cached squares are cleared (a bake follows a change). Game thread only.
 */
public final class FogMask {
    private FogMask() {}

    private static final class Entry {
        Object map;
        int cx, cy, z;
        long built, known, covers;
    }

    /** Direct-mapped by chunk and level; two chunks on one slot only cost a rebuild. */
    private static final Entry[] TABLE = new Entry[1 << 12];
    static volatile int frames = 30;
    private static volatile boolean broken;

    static void init() {
        frames = Settings.num("fogMaskFrames");
        WorldExit.join("fogMaskCache", () -> java.util.Arrays.fill(TABLE, null)).holds(() -> WorldExit.filled(TABLE));
    }

    /** The stock expression of renderRowsBehind. */
    interface Source { boolean covers(Object map, int x, int y, int z); }

    private static final Source STOCK = (map, x, y, z) -> {
        IsoGridSquare sq = ((IsoChunkMap) map).getGridSquare(x, y, z);
        return sq == null || sq.isExteriorCache && !sq.isInARoom();
    };

    /** Replaces the span "square lookup .. covers" in renderRowsBehind. A failure of the cache puts the stock expression back for good. */
    public static boolean covers(IsoChunkMap map, int x, int y, int z) {
        if (!broken) {
            try {
                return cached(map, x, y, z, FrameClock.frameNo, STOCK);
            } catch (Throwable t) {
                broken = true;
                Log.say("fogMaskCache off: " + t);
            }
        }
        return STOCK.covers(map, x, y, z);
    }

    private static int slot(int cx, int cy, int z) { return (cx & 31) | (cy & 31) << 5 | (z & 3) << 10; }

    // TODO: Variant rounds (V-018)
    static boolean cached(Object map, int x, int y, int z, long frame, Source source) {
        int cx = x >> 3, cy = y >> 3, i = slot(cx, cy, z);
        Entry e = TABLE[i];
        if (e == null) TABLE[i] = e = new Entry();
        if (e.map != map || e.cx != cx || e.cy != cy || e.z != z || frame - e.built >= frames) {
            e.map = map;
            e.cx = cx;
            e.cy = cy;
            e.z = z;
            e.built = frame;
            e.known = 0;
            e.covers = 0;
        }
        long bit = 1L << ((x & 7) | (y & 7) << 3);
        if ((e.known & bit) == 0) {
            if (source.covers(map, x, y, z)) e.covers |= bit;
            e.known |= bit;
        }
        return (e.covers & bit) != 0;
    }

    /** FBORenderLevels.clearCachedSquares(level) clears a level pair. */
    public static void invalidate(Object levels, int level) {
        try {
            IsoChunk c = ((FBORenderLevels) levels).getChunk();
            if (c != null) forget(c.wx, c.wy, level);
        } catch (Throwable t) {
            broken = true;
        }
    }

    static void forget(int cx, int cy, int level) {
        int lo = level & ~1;
        for (int z = lo; z <= lo + 1; z++) {
            Entry e = TABLE[slot(cx, cy, z)];
            if (e != null && e.cx == cx && e.cy == cy && e.z == z) e.known = e.covers = 0;
        }
    }

    static void reset() {
        java.util.Arrays.fill(TABLE, null);
        broken = false;
    }
}
