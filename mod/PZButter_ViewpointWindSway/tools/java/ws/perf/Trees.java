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
        /** Pre-boxed (worldX, worldY, size, evergreen) Doubles for zero-alloc rectTbl output. */
        Double[] boxed;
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

    private static final Double[] SMALL_DOUBLES = new Double[16];
    private static final Double[] INT_KEYS = new Double[4097];
    static {
        for (int i = 0; i < SMALL_DOUBLES.length; i++) SMALL_DOUBLES[i] = Double.valueOf(i);
        for (int i = 0; i < INT_KEYS.length; i++) INT_KEYS[i] = Double.valueOf(i);
    }

    private static Double smallDouble(int v) {
        return (v >= 0 && v < SMALL_DOUBLES.length) ? SMALL_DOUBLES[v] : Double.valueOf(v);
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
            int cx0 = x0 >> 3, cx1 = x1 >> 3;
            int cy0 = y0 >> 3, cy1 = y1 >> 3;
            int n = 0;
            java.util.Map<Object, Object> del = (out instanceof se.krka.kahlua.j2se.KahluaTableImpl kt) ? kt.delegate : null;
            Double[] ik = INT_KEYS;
            for (int cy = cy0; cy <= cy1; cy++) {
                for (int cx = cx0; cx <= cx1; cx++) {
                    IsoChunk chunk = cell.getChunk(cx, cy);
                    if (chunk == null) continue;
                    Entry e = entry(chunk, now);
                    int[] data = e.data;
                    int len = data.length;
                    if (len == 0) continue;
                    Double[] b = e.boxed;
                    int bx = e.wx << 3, by = e.wy << 3;
                    if (bx >= x0 && bx + 7 <= x1 && by >= y0 && by + 7 <= y1) {
                        if (del != null && n + len < ik.length) {
                            for (int i = 0; i < len; i += 4) {
                                del.put(ik[++n], b[i]);
                                del.put(ik[++n], b[i + 1]);
                                del.put(ik[++n], b[i + 2]);
                                del.put(ik[++n], b[i + 3]);
                            }
                        } else {
                            for (int i = 0; i < len; i += 4) {
                                out.rawset(++n, b[i]);
                                out.rawset(++n, b[i + 1]);
                                out.rawset(++n, b[i + 2]);
                                out.rawset(++n, b[i + 3]);
                            }
                        }
                    } else {
                        for (int i = 0; i < len; i += 4) {
                            int x = bx + data[i], y = by + data[i + 1];
                            if (x < x0 || x > x1 || y < y0 || y > y1) continue;
                            if (del != null && n + 4 < ik.length) {
                                del.put(ik[++n], b[i]);
                                del.put(ik[++n], b[i + 1]);
                                del.put(ik[++n], b[i + 2]);
                                del.put(ik[++n], b[i + 3]);
                            } else {
                                out.rawset(++n, b[i]);
                                out.rawset(++n, b[i + 1]);
                                out.rawset(++n, b[i + 2]);
                                out.rawset(++n, b[i + 3]);
                            }
                        }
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
    private static final Double[] EMPTY_BOXED = new Double[0];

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
        if (n == 0) {
            e.data = EMPTY;
            e.boxed = EMPTY_BOXED;
        } else {
            int[] d = Arrays.copyOf(buf, n);
            Double[] b = new Double[n];
            int bx = e.wx << 3, by = e.wy << 3;
            for (int i = 0; i < n; i += 4) {
                b[i] = Double.valueOf(bx + d[i]);
                b[i + 1] = Double.valueOf(by + d[i + 1]);
                b[i + 2] = smallDouble(d[i + 2]);
                b[i + 3] = SMALL_DOUBLES[d[i + 3]];
            }
            e.data = d;
            e.boxed = b;
        }
    }

    private static final int[] EMPTY = new int[0];

    private static boolean evergreen(IsoTree tree) {
        try {
            zombie.iso.sprite.IsoSprite s = tree.getSprite();
            String name = s == null ? null : s.name;
            if (name == null || name.length() < 14 || name.charAt(0) != 'e' || name.charAt(1) != '_') return false;
            return name.startsWith("e_americanholly") || name.startsWith("e_canadianhemlock") || name.startsWith("e_virginiapine");
        } catch (Throwable t) {
            return false;
        }
    }
}
