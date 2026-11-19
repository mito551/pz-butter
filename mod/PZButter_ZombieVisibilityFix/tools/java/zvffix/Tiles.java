package zvffix;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import zombie.iso.IsoCell;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.LosUtil;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoTree;
import zombie.core.properties.PropertyContainer;

/**
 * The tile cache and its invalidation: a statement port of ZombieVisibilityFix_init.lua lines
 * 728-793 (tileInfo), 544-570 (OnContainerUpdate), 663-701 (onObjectAddedOrRemoved) and
 * 630-655 (the chunk trim). Implements Rays.TileSource. Also owns the singleton chunk map
 * the stair scan reads (the Lua's singleton_ChunkMap upvalue).
 */
public final class Tiles implements Rays.TileSource {
    Tiles() {}

    // ponytail: boxed HashMap; a primitive long map (the game ships none) if the variants round shows it matters.
    private final Map<Long, Integer> cache = new HashMap<>();
    private int tileCacheCount = 0;
    private boolean tileCacheAdded = false;
    private final long[] doorTiles = new long[256];
    private int doorTilesCount = 0;   // -1 = Lua's nil = "invalidate everything"

    private static IsoChunkMap chunkMapSingleton;

    static IsoChunkMap chunkMap() {
        if (chunkMapSingleton == null) chunkMapSingleton = IsoCell.getInstance().getChunkMap(0);
        return chunkMapSingleton;
    }

    /** OnPlayerUpdate forgets the chunk map when the tracked player changes. */
    static void clearChunkMap() {
        chunkMapSingleton = null;
    }

    /** Cached flags, or compute and store. -1 = no square; else 0..4. */
    @Override
    public int flags(int x, int y, int z, long key) {
        IsoGridSquare sqr = chunkMap().getGridSquare(x, y, z);
        if (sqr == null) return -1;

        int flags = 0; // TILE_CLEAR

        IsoTree tree = sqr.getTree();
        if (tree != null) {
            PropertyContainer props = tree.getProperties();
            if (props != null && props.has(IsoFlagType.blocksight)) flags = Rays.SOLID;
        } else if (sqr.isSolid()) {
            flags = Rays.SOLID;
        }

        if (flags != Rays.SOLID) {
            if (sqr.testVisionAdjacent(0, -1, 0, false, false) == LosUtil.TestResults.Blocked) {
                flags += Rays.WALL_NORTH;
            }
            if (sqr.testVisionAdjacent(-1, 0, 0, false, false) == LosUtil.TestResults.Blocked) {
                flags += Rays.WALL_WEST;
            }
        }

        if (!cache.containsKey(key)) {
            if (tileCacheCount >= 16384) { // around 1 MB
                cache.clear();
                tileCacheCount = 0;
                doorTilesCount = 0;
            }

            tileCacheCount++;
            tileCacheAdded = true;

            if (doorTilesCount != -1 && (
                sqr.getDoorOrWindowOrWindowFrame(IsoDirections.N, false) != null
                    || sqr.getDoorOrWindowOrWindowFrame(IsoDirections.W, false) != null)) {
                if (doorTilesCount < 256) {
                    doorTiles[doorTilesCount] = key;
                    doorTilesCount++;
                } else {
                    doorTilesCount = -1; // invalidate the whole cache on the next container update
                }
            }
        }

        cache.put(key, flags);

        return flags;
    }

    /** Lines 550-569: door or curtain toggled (the event fires with a nil object for them). */
    void doorsChanged() {
        if (doorTilesCount == 0 || tileCacheCount == 0) return;

        if (doorTilesCount == -1) {
            cache.clear();
            tileCacheCount = 0;
            doorTilesCount = 0;
            tileCacheAdded = false;
            return;
        }

        for (int i = 0; i < doorTilesCount; i++) {
            if (cache.remove(doorTiles[i]) != null) tileCacheCount--;
        }

        doorTilesCount = 0;
    }

    /** Lines 670-701: the caller has already cleared the remembered stair square. */
    void objectChanged(IsoGridSquare sqr) {
        if (tileCacheCount == 0) return;
        if (sqr == null) return;

        long key = Num.key(sqr.getX(), sqr.getY(), sqr.getZ());

        if (cache.remove(key) != null) tileCacheCount--;

        long keyEast = key + 0x20000000L;
        if (cache.remove(keyEast) != null) tileCacheCount--;

        long keySouth = key + 0x40L;
        if (cache.remove(keySouth) != null) tileCacheCount--;
    }

    int count() {
        return tileCacheCount;
    }

    boolean hasAdds() {
        return tileCacheAdded;
    }

    /** The trim of line 628: new chunks arrived, entries inside them are stale. */
    void noteTrim() {
        tileCacheAdded = false;
    }

    /** Lines 630-655: drop every key outside the newly loaded chunk range. */
    void trim(IsoChunkMap cm) {
        long minX = ((long) cm.getWorldXMinTiles() + 0x800000L) * 0x20000000L;
        long minY = ((long) cm.getWorldYMinTiles() + 0x400000L) * 0x40L;
        long maxX = ((long) cm.getWorldXMaxTiles() + 0x800001L) * 0x20000000L;
        long maxY = ((long) cm.getWorldYMaxTiles() + 0x400001L) * 0x40L;

        Iterator<Map.Entry<Long, Integer>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            long key = it.next().getKey();
            if (key >= minX && key < maxX) {
                double r = Num.luaMod(key, 0x20000000L);   // the Lua's %, not Java's
                if (r >= minY && r < maxY) continue;
            }
            it.remove();
            tileCacheCount--;
        }
    }

    /** The cache half of the mod's _cleancache. */
    void clear() {
        tileCacheCount = 0;
        tileCacheAdded = false;
        doorTilesCount = 0;
        cache.clear();
    }
}
