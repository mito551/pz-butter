package pzbutter.ui;

import java.lang.reflect.Field;
import java.util.WeakHashMap;

import gnu.trove.list.array.TIntArrayList;
import zombie.worldMap.WorldMap;
import zombie.worldMap.WorldMapData;
import zombie.worldMap.WorldMapRenderer;
import zombie.worldMap.styles.WorldMapStyle;
import zombie.worldMap.styles.WorldMapStyleLayer;

import pzbutter.Settings;

/**
 * worldMapFilterReuse (C-425): the map sorts every visible cell's features into style layers on every frame. A drawer keeps the result of its
 * last sort, so while its visible cells, zoom, style layers and map data are unchanged the sort is skipped. It runs again at least every
 * {@link #MAX_AGE_NS}, which bounds how long anything outside that key (explored cells, a layer's filter edited in place) can show late.
 */
public final class MapFilterReuse {
    private MapFilterReuse() {}

    static final long MAX_AGE_NS = 100_000_000L;

    private static final class Last { long key, at; }
    private static final WeakHashMap<Object, Last> LAST = new WeakHashMap<>();   // render thread only
    private static final boolean ON = Settings.flag("worldMapFilterReuse");
    private static Field cells, style, map;

    /** Entry of Drawer.filterFeatures(): true when the drawer's previous result still stands. */
    public static boolean reuse(Object drawer) {
        if (!ON || !MapPatches.guard.on) return false;
        try {
            Last last = LAST.get(drawer);
            return last != null && fresh(last.key, last.at, key(drawer), System.nanoTime());
        } catch (Throwable t) { MapPatches.guard.fail(t); return false; }
    }

    public static boolean fresh(long lastKey, long lastAt, long key, long now) { return key == lastKey && now - lastAt < MAX_AGE_NS; }

    /** After a real sort. */
    public static void sorted(Object drawer) {
        if (!ON || !MapPatches.guard.on) return;
        try {
            Last last = LAST.computeIfAbsent(drawer, d -> new Last());
            last.key = key(drawer);
            last.at = System.nanoTime();
        } catch (Throwable t) { MapPatches.guard.fail(t); }
    }

    private static long key(Object drawer) throws ReflectiveOperationException {
        if (cells == null) {
            style = field("style");
            map = field("worldMap");
            cells = field("rasterizeXy");
        }
        WorldMapRenderer.Drawer d = (WorldMapRenderer.Drawer) drawer;
        long k = Float.floatToIntBits(d.zoomF);
        TIntArrayList xy = (TIntArrayList) cells.get(drawer);
        for (int i = 0, n = xy.size(); i < n; i++) k = mix(k, xy.getQuick(i));
        WorldMapStyle s = (WorldMapStyle) style.get(drawer);
        for (int i = 0, n = s.getLayerCount(); i < n; i++) {
            WorldMapStyleLayer layer = s.getLayerByIndex(i);
            k = mix(mix(k, System.identityHashCode(layer)), Float.floatToIntBits(layer.minZoom));
        }
        for (WorldMapData data : ((WorldMap) map.get(drawer)).data)
            k = mix(k, System.identityHashCode(data) * 2 + (data.isReady() ? 1 : 0));
        return mix(k, System.identityHashCode(d.renderer.visited));
    }

    static long mix(long k, int v) { return k * 0x100000001b3L + v; }

    private static Field field(String name) throws ReflectiveOperationException {
        Field f = WorldMapRenderer.Drawer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
