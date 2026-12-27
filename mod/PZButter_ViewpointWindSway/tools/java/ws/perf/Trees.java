package ws.perf;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.function.LongSupplier;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.objects.IsoTree;

/**
 * The Lua side's tree scans (ViewpointWindSway's leaf scan tree rows and scanTrees) walk
 * hundreds of squares per tick with getGridSquare + HasTree. This helper walks each loaded
 * chunk once into a cache entry and answers rect queries from it, so a scan over the same
 * area costs a map lookup per chunk instead of a per-square walk. A chunk's entry is
 * re-walked when the chunk object moved (IsoChunk objects are recycled on unload: wx/wy
 * mismatch) or is older than TTL_MS, so a chopped tree is gone within one rescan cycle.
 * Failures flip the gate off and answer null; the Lua side then uses its own loop.
 */
public final class Trees {
    private Trees() {}

    public static final Gate gate = new Gate("trees");
    static final int CHUNK = 8;           // IsoChunkMap.CHUNK_SIZE_IN_SQUARES
    static final long TTL_MS = 30000;

    /** Injectable for tests (ms). */
    public static volatile LongSupplier clockMs = () -> System.nanoTime() / 1_000_000L;

    private static final IdentityHashMap<IsoChunk, Entry> cache = new IdentityHashMap<>();

    private static final class Entry {
        int wx, wy;
        long at;
        /** lx, ly, size, evergreen (1/0) per tree. */
        int[] data;
    }

    private static final String[] EVERGREENS = { "e_americanholly", "e_canadianhemlock", "e_virginiapine" };

    /** Number of loaded chunks across all chunk maps: the Lua scan gate's "area changed" signal. */
    @LuaMethod(name = "WS_Trees_chunkCount", global = true)
    public static int chunkCount(IsoCell cell) {
        try {
            if (cell == null || cell.chunkMap == null) return 0;
            int n = 0;
            for (IsoChunkMap m : cell.chunkMap) {
                if (m == null) continue;
                IsoChunk[] cs = m.getChunks();
                if (cs == null) continue;
                for (IsoChunk c : cs) if (c != null) n++;
            }
            return n;
        } catch (Throwable t) {
            gate.fail(t);
            return -1;
        }
    }

    private static Entry entry(IsoChunk chunk, long now) {
        Entry e = cache.get(chunk);
        if (e == null) {
            e = new Entry();
            walkInto(e, chunk, now);
            cache.put(chunk, e);
        } else if (e.wx != chunk.wx || e.wy != chunk.wy || now - e.at > TTL_MS) {
            walkInto(e, chunk, now);
        }
        return e;
    }

    /**
     * Trees whose squares lie in [x0,y0]..[x1,y1] (world square coords, z 0), packed
     * "x,y,size,e" separated by ';' — evergreen flag so the Lua side can keep its own
     * filter. Null on gate-off/failure so the caller falls back to its own loop.
     */
    @LuaMethod(name = "WS_Trees_rect", global = true)
    public static String rect(IsoCell cell, int x0, int y0, int x1, int y1) {
        try {
            if (cell == null) return "";
            long now = clockMs.getAsLong();
            StringBuilder sb = new StringBuilder();
            int cx0 = Math.floorDiv(x0, CHUNK), cx1 = Math.floorDiv(x1, CHUNK);
            int cy0 = Math.floorDiv(y0, CHUNK), cy1 = Math.floorDiv(y1, CHUNK);
            for (int cy = cy0; cy <= cy1; cy++) {
                for (int cx = cx0; cx <= cx1; cx++) {
                    IsoChunk chunk = cell.getChunk(cx, cy);
                    if (chunk == null) continue;
                    Entry e = entry(chunk, now);
                    int[] data = e.data;
                    int bx = e.wx * CHUNK, by = e.wy * CHUNK;
                    for (int i = 0; i < data.length; i += 4) {
                        int x = bx + data[i], y = by + data[i + 1];
                        if (x < x0 || x > x1 || y < y0 || y > y1) continue;
                        if (sb.length() > 0) sb.append(';');
                        sb.append(x).append(',').append(y).append(',').append(data[i + 2]).append(',').append(data[i + 3]);
                    }
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            gate.fail(t);
            return null;
        }
    }

    /**
     * Flat numeric Lua table alternative to WS_Trees_rect: fills {@code out} with 4 numbers per tree
     * (x, y, size, evergreen) and returns the number of entries written (4 * trees), or -1 on error.
     * Avoids StringBuilder + Lua string.gmatch regex allocation on every tree scan.
     */
    @LuaMethod(name = "WS_Trees_rectTbl", global = true)
    public static int rectTbl(IsoCell cell, int x0, int y0, int x1, int y1, se.krka.kahlua.vm.KahluaTable out) {
        try {
            if (cell == null || out == null) return 0;
            long now = clockMs.getAsLong();
            int cx0 = Math.floorDiv(x0, CHUNK), cx1 = Math.floorDiv(x1, CHUNK);
            int cy0 = Math.floorDiv(y0, CHUNK), cy1 = Math.floorDiv(y1, CHUNK);
            int n = 0;
            for (int cy = cy0; cy <= cy1; cy++) {
                for (int cx = cx0; cx <= cx1; cx++) {
                    IsoChunk chunk = cell.getChunk(cx, cy);
                    if (chunk == null) continue;
                    Entry e = entry(chunk, now);
                    int[] data = e.data;
                    int bx = e.wx * CHUNK, by = e.wy * CHUNK;
                    for (int i = 0; i < data.length; i += 4) {
                        int x = bx + data[i], y = by + data[i + 1];
                        if (x < x0 || x > x1 || y < y0 || y > y1) continue;
                        out.rawset(++n, Double.valueOf(x));
                        out.rawset(++n, Double.valueOf(y));
                        out.rawset(++n, Double.valueOf(data[i + 2]));
                        out.rawset(++n, Double.valueOf(data[i + 3]));
                    }
                }
            }
            return n;
        } catch (Throwable t) {
            gate.fail(t);
            return -1;
        }
    }

    private static final int[] WALK_SCRATCH = new int[4 * 64];

    private static void walkInto(Entry e, IsoChunk chunk, long now) {
        e.wx = chunk.wx;
        e.wy = chunk.wy;
        e.at = now;
        int[] buf = WALK_SCRATCH;
        int n = 0;
        IsoGridSquare[] level = chunk.getSquaresForLevel(0);
        if (level != null) {
            for (int i = 0, len = level.length; i < len; i++) {
                IsoGridSquare sq = level[i];
                if (sq == null || !sq.HasTree()) continue;
                IsoTree tree = sq.getTree();
                if (tree == null) continue;
                buf[n] = i & 7;
                buf[n + 1] = i >>> 3;
                buf[n + 2] = tree.getSize();
                buf[n + 3] = evergreen(tree) ? 1 : 0;
                n += 4;
            }
        }
        e.data = n == 0 ? EMPTY : Arrays.copyOf(buf, n);
    }

    private static final int[] EMPTY = new int[0];

    private static boolean evergreen(IsoTree tree) {
        try {
            zombie.iso.sprite.IsoSprite s = tree.getSprite();
            String name = s == null ? null : s.name;
            if (name == null) return false;
            for (String ev : EVERGREENS) {
                if (name.startsWith(ev)) return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }
}
