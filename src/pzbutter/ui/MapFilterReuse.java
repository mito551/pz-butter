package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.concurrent.atomic.LongAdder;

import gnu.trove.list.array.TIntArrayList;
import zombie.worldMap.WorldMap;
import zombie.worldMap.WorldMapData;
import zombie.worldMap.WorldMapRenderer;
import zombie.worldMap.styles.WorldMapStyle;
import zombie.worldMap.styles.WorldMapStyleLayer;

/**
 * worldMapFilterReuse (C-425): the map sorts every visible cell's features into style layers on every frame. A drawer keeps the result of its
 * last sort, so while its visible cells, zoom, style layers and map data are unchanged the sort is skipped. Uses static final VarHandles,
 * a small flat identity slot table (render thread only; WorldMapRenderer holds 2-3 Drawers), indexed loops (zero Iterator allocs), and
 * passes the key from enter->exit so misses never compute key() twice.
 */
public final class MapFilterReuse {
    private MapFilterReuse() {}

    public static final Guard guard = Guard.auto("worldMapFilterReuse");
    private static final LongAdder WORK = Work.counter("worldMapFilterReuse");
    static final long MAX_AGE_NS = 100_000_000L;

    private static final class H {
        static final VarHandle CELLS = Game.field(WorldMapRenderer.Drawer.class, "rasterizeXy", TIntArrayList.class);
    }

    // Render thread only: tiny flat ring (WorldMapRenderer has 2-3 drawers). Cleared on WorldExit.
    private static final int SLOTS = 8;
    private static final Object[] DRAWERS = new Object[SLOTS];
    private static final long[] KEYS = new long[SLOTS];
    private static final long[] AT = new long[SLOTS];
    private static int count, cursor;

    static { WorldExit.join("worldMapFilterReuse", MapFilterReuse::reset); }

    static void reset() {
        java.util.Arrays.fill(DRAWERS, null);
        count = 0;
        cursor = 0;
    }

    /** Computes the drawer's key safely (0L when off or on error, tripping guard). */
    public static long keySafe(Object drawer) {
        if (!guard.on) return 0L;
        try { return key(drawer); } catch (Throwable t) { guard.fail(t); return 0L; }
    }

    /** Entry check using a precomputed key (zero allocation, no double key() work on miss). */
    public static boolean reuseWithKey(Object drawer, long k) {
        if (!guard.on) return false;
        try {
            long now = System.nanoTime();
            for (int i = 0, n = count; i < n; i++) {
                if (DRAWERS[i] == drawer) {
                    if (fresh(KEYS[i], AT[i], k, now)) { WORK.increment(); return true; }
                    return false;
                }
            }
            return false;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** Legacy 1-arg entry kept for callers/tests. */
    public static boolean reuse(Object drawer) {
        if (!guard.on) return false;
        try { return reuseWithKey(drawer, key(drawer)); }
        catch (Throwable t) { guard.fail(t); return false; }
    }

    public static boolean fresh(long lastKey, long lastAt, long key, long now) { return key == lastKey && now - lastAt < MAX_AGE_NS; }

    /** After a real sort, reusing the key computed at enter (no double key() work on miss). */
    public static void sorted(Object drawer, long k) {
        if (!guard.on) return;
        try {
            long now = System.nanoTime();
            for (int i = 0, n = count; i < n; i++) {
                if (DRAWERS[i] == drawer) { KEYS[i] = k; AT[i] = now; return; }
            }
            int idx = count < SLOTS ? count++ : (cursor++ & (SLOTS - 1));
            DRAWERS[idx] = drawer;
            KEYS[idx] = k;
            AT[idx] = now;
        } catch (Throwable t) { guard.fail(t); }
    }

    /** Legacy 1-arg exit kept for callers/tests. */
    public static void sorted(Object drawer) {
        if (!guard.on) return;
        try { sorted(drawer, key(drawer)); } catch (Throwable t) { guard.fail(t); }
    }

    static long key(Object drawer) {
        WorldMapRenderer.Drawer d = (WorldMapRenderer.Drawer) drawer;
        long k = Float.floatToIntBits(d.zoomF);
        TIntArrayList xy = (TIntArrayList) H.CELLS.get(d);
        for (int i = 0, n = xy.size(); i < n; i++) k = mix(k, xy.getQuick(i));
        WorldMapStyle s = d.style;
        for (int i = 0, n = s.getLayerCount(); i < n; i++) {
            WorldMapStyleLayer layer = s.getLayerByIndex(i);
            k = mix(mix(k, System.identityHashCode(layer)), Float.floatToIntBits(layer.minZoom));
        }
        ArrayList<WorldMapData> dataList = d.worldMap.data;
        for (int i = 0, n = dataList.size(); i < n; i++) {
            WorldMapData data = dataList.get(i);
            k = mix(k, System.identityHashCode(data) * 2 + (data.isReady() ? 1 : 0));
        }
        return mix(k, System.identityHashCode(d.renderer.getVisited()));
    }

    static long mix(long k, int v) { return k * 0x100000001b3L + v; }
}
