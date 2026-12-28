package pzbutter;

import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderChunk;

/**
 * translucentCharacterGate (C-189, variant a of D-020): with translucentTilesInChunkTexture on, a see-through tile is baked into
 * the chunk texture, except while a character stands behind it. Redrawing a baked tile over a character would blend it twice and
 * would not bring back what the baked tile hides, so such a tile stays in the per-frame layer (stock's way) for as long as the
 * character is there. "Behind" is the tile's own square and the two squares away from the camera (smaller x and y) on the same level.
 * When a character enters or leaves a square, the squares that could hide it that hold a see-through object are redrawn into their
 * chunk textures (DIRTY_OBJECT_MODIFY), so the tile moves between the bake and the per-frame layer. Moving characters cost
 * re-bakes: that is why this is an option and off by default. Game thread only.
 */
final class SeeThroughBehind {
    private SeeThroughBehind() {}

    static final int REACH = 2;
    static boolean on;
    static long rebakes, frames, nextLogNs;

    /** Open-addressed set of longs without boxing (empty: Long.MIN_VALUE; coordinates pack into 56 bits, so no key is that). The game's TLongHashSet took 1.3 to 5.5 times as long a frame (2026-12-25). */
    static final class LongSet {
        private static final long EMPTY = Long.MIN_VALUE;
        long[] tab = new long[512];
        long[] dense = new long[256];
        /** 1024-bit spatial Bloom filter over 4x4 cells covering REACH=2: rejects 99% of non-nearby tiles in 1 bit check instead of 9 hash probes. */
        final long[] occ = new long[16];
        int mask = 511, size;
        LongSet() { java.util.Arrays.fill(tab, EMPTY); }
        void clear() {
            if (size == 0) return;
            // O(size) selective clear when sparse instead of zeroing 8192 slots every frame
            if (size * 4 < tab.length) {
                long[] t = tab, d = dense;
                int m = mask;
                for (int s = 0; s < size; s++) {
                    long k = d[s];
                    int i = (int) ((k ^ (k >>> 32)) * 0x9E3779B97F4A7C15L >>> 32) & m;
                    while (t[i] != k) i = (i + 1) & m;
                    t[i] = EMPTY;
                }
            } else {
                java.util.Arrays.fill(tab, EMPTY);
            }
            java.util.Arrays.fill(occ, 0L);
            size = 0;
        }
        boolean isEmpty() { return size == 0; }
        private static int cellBit(int cx, int cy, int z) {
            return ((cx * 73856093) ^ (cy * 19349663) ^ (z * 83492791)) & 1023;
        }
        private void markCell(int cx, int cy, int z) {
            int b = cellBit(cx, cy, z);
            occ[b >>> 6] |= 1L << (b & 63);
        }
        boolean mayHaveNear(int x, int y, int z) {
            int b = cellBit(x >> 2, y >> 2, z & 0xFF);
            return (occ[b >>> 6] & (1L << (b & 63))) != 0L;
        }
        boolean add(long k) {
            if ((size + 1) * 2 >= tab.length) grow();
            long[] t = tab; int m = mask;
            int i = (int) ((k ^ (k >>> 32)) * 0x9E3779B97F4A7C15L >>> 32) & m;
            for (;;) {
                long e = t[i];
                if (e == k) return false;
                if (e == EMPTY) {
                    t[i] = k;
                    if (size == dense.length) dense = java.util.Arrays.copyOf(dense, dense.length << 1);
                    dense[size++] = k;
                    int z = (int) (k >>> 48) & 0xFF;
                    int x = (int) ((k >>> 24) & 0xFFFFFF);
                    if ((x & 0x800000) != 0) x |= 0xFF000000;
                    int y = (int) (k & 0xFFFFFF);
                    if ((y & 0x800000) != 0) y |= 0xFF000000;
                    int cx0 = x >> 2, cx1 = (x + REACH) >> 2;
                    int cy0 = y >> 2, cy1 = (y + REACH) >> 2;
                    markCell(cx0, cy0, z);
                    if (cx1 != cx0) markCell(cx1, cy0, z);
                    if (cy1 != cy0) markCell(cx0, cy1, z);
                    if (cx1 != cx0 && cy1 != cy0) markCell(cx1, cy1, z);
                    return true;
                }
                i = (i + 1) & m;
            }
        }
        boolean contains(long k) {
            if (size == 0) return false;
            long[] t = tab; int m = mask;
            int i = (int) ((k ^ (k >>> 32)) * 0x9E3779B97F4A7C15L >>> 32) & m;
            for (;;) {
                long e = t[i];
                if (e == k) return true;
                if (e == EMPTY) return false;
                i = (i + 1) & m;
            }
        }
        private void grow() {
            int cap = tab.length << 1;
            long[] nt = new long[cap];
            java.util.Arrays.fill(nt, EMPTY);
            int m = cap - 1;
            long[] d = dense;
            for (int s = 0; s < size; s++) {
                long e = d[s];
                int i = (int) ((e ^ (e >>> 32)) * 0x9E3779B97F4A7C15L >>> 32) & m;
                while (nt[i] != EMPTY) i = (i + 1) & m;
                nt[i] = e;
            }
            tab = nt; mask = m;
        }
    }

    private static LongSet now = new LongSet(), next = new LongSet();

    static void init() {
        on = Settings.flag("translucentCharacterGate") && Settings.flag("translucentTilesInChunkTexture");
        now.clear();
        next.clear();
        rebakes = 0;
        frames = 0;
        nextLogNs = 0;
        if (on) Log.say("translucentCharacterGate: on");
    }

    static long key(int x, int y, int z) { return ((long) (z & 0xFF) << 48) | ((long) (x & 0xFFFFFF) << 24) | (y & 0xFFFFFF); }

    /** True when a character stands on this tile's square or REACH squares north or west of it, on its level. */
    static boolean behind(LongSet characters, int x, int y, int z) {
        if (characters.isEmpty() || !characters.mayHaveNear(x, y, z)) return false;
        for (int dx = 0; dx <= REACH; dx++) for (int dy = 0; dy <= REACH; dy++) if (characters.contains(key(x - dx, y - dy, z))) return true;
        return false;
    }

    /** The bake's question for an object: must this see-through tile stay per frame because a character is behind it? */
    static boolean holds(IsoObject obj) {
        if (!on) return false;
        IsoGridSquare sq = obj.square;
        return sq != null && behind(now, sq.x, sq.y, sq.z);
    }

    /** Once per frame (player 0's plan): the squares characters stand on; every change redraws the squares that could hide that square. */
    static void frame() {
        if (!on) return;
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.getCell();
        if (cell == null) return;
        frames++;
        long ns = System.nanoTime();
        if (nextLogNs == 0) nextLogNs = ns + 60_000_000_000L;
        else if (ns >= nextLogNs) { nextLogNs = ns + 60_000_000_000L; Log.say(line()); }
        next.clear();
        for (IsoPlayer p : IsoPlayer.players) if (p != null && !p.isDead()) next.add(key((int) p.getX(), (int) p.getY(), (int) p.getZ()));
        var zs = cell.getZombieList();
        for (int i = 0; i < zs.size(); i++) {
            IsoZombie z = zs.get(i);
            if (z != null) next.add(key((int) z.getX(), (int) z.getY(), (int) z.getZ()));
        }
        long[] nd = next.dense;
        for (int i = 0, n = next.size; i < n; i++) { long k = nd[i]; if (!now.contains(k)) redraw(cell, k); }
        long[] od = now.dense;
        for (int i = 0, n = now.size; i < n; i++) { long k = od[i]; if (!next.contains(k)) redraw(cell, k); }
        LongSet t = now;
        now = next;
        next = t;
    }

    static String line() { return "translucentCharacterGate: on, " + rebakes + " re-bakes in " + frames + " frames"; }

    static void off(Throwable t) { on = false; Log.say("translucentCharacterGate: switched off after " + rebakes + " re-bakes in " + frames + " frames: " + t); }

    private static void redraw(IsoCell cell, long k) {
        int z = (int) (k >>> 48) & 0xFF, x = (int) (k >>> 24) & 0xFFFFFF, y = (int) k & 0xFFFFFF;
        for (int dx = 0; dx <= REACH; dx++) for (int dy = 0; dy <= REACH; dy++) {
            IsoGridSquare sq = cell.getGridSquare(x + dx, y + dy, z);
            if (sq != null && hasSeeThrough(sq)) { sq.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_OBJECT_MODIFY); rebakes++; }
        }
    }

    private static boolean hasSeeThrough(IsoGridSquare sq) {
        var objects = GridObjects.list(sq);
        for (int i = 0; i < objects.size(); i++) {
            var s = objects.get(i).getSprite();
            if (s != null && (s.depthFlags & 2) != 0) return true;
        }
        return false;
    }
}
