package pzbutter;

import gnu.trove.set.hash.TLongHashSet;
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

    private static TLongHashSet now = new TLongHashSet(), next = new TLongHashSet();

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
    static boolean behind(TLongHashSet characters, int x, int y, int z) {
        if (characters.isEmpty()) return false;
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
        for (var it = next.iterator(); it.hasNext(); ) { long k = it.next(); if (!now.contains(k)) redraw(cell, k); }
        for (var it = now.iterator(); it.hasNext(); ) { long k = it.next(); if (!next.contains(k)) redraw(cell, k); }
        TLongHashSet t = now;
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
