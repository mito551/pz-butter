package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoBarricade;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoFireplace;
import zombie.iso.objects.IsoThumpable;

/**
 * Shared LoadGridsquare prefilter (modopt G3, PZ Butter core). {@code pzbSquareMask(square)} answers in one Lua-to-Java call
 * which kinds of thing lie on a square, so the Lua side (PZButterSquares.lua) enters a handler only when the handler's mask
 * shares a bit with the answer. Any failure answers "all bits": every handler runs, the unfiltered behaviour.
 */
public final class PZButterSquares {
    private PZButterSquares() {}

    public static final int MASK_DOOR = 1;
    public static final int MASK_WINDOW = 2;
    public static final int MASK_VEHICLE = 4;
    public static final int MASK_WORLD_ITEMS = 8;
    public static final int MASK_SPECIAL = 16;
    public static final int MASK_STATIC_MOVERS = 32;   // the name and value PZButter_CompanionDogs waits for
    public static final int MASK_CONTAINER = 64;
    public static final int ALL = 127;
    // modopt-24 3.1: bits a caller asks for. They are only looked for (one walk of the square's objects) once asked.
    public static final int MASK_BARRICADE = 128;
    public static final int MASK_FIREPLACE = 256;
    public static final int MASK_COORD = 512;
    private static final int FIRST_SET_BIT = 1024, LAST_SET_BIT = 1 << 29;

    private static int typeBits, coordBit;
    private static volatile int wantedMask = -1;
    private static volatile int allSpriteBits;
    /** set name -> its bit; a name keeps its bit when it is registered again (Lua reload) */
    private static final Map<String, Integer> setBit = new HashMap<>();
    private static final Map<String, Set<String>> setNames = new HashMap<>();
    /** sprite name -> the bits of every set that holds it */
    private static volatile Map<String, Integer> bySprite = Map.of();
    private static volatile long[] coordKeys = new long[0];
    private static volatile long[] coordChunks = new long[0];

    // Direct-mapped identity cache: IsoSprite -> spriteBits(sprite.getName()). Cleared when bySprite changes or on world exit.
    private static final int SC_SIZE = 1024;
    private static final int SC_MASK = SC_SIZE - 1;
    private static volatile zombie.iso.sprite.IsoSprite[] scKey = new zombie.iso.sprite.IsoSprite[SC_SIZE];
    private static volatile int[] scVal = new int[SC_SIZE];
    static { WorldExit.join("squareFlagsHelper", PZButterSquares::clearSpriteCache).holds(PZButterSquares::spriteCacheCount); }

    private static void clearSpriteCache() {
        scKey = new zombie.iso.sprite.IsoSprite[SC_SIZE];
        scVal = new int[SC_SIZE];
    }

    private static int spriteCacheCount() {
        int n = 0;
        for (zombie.iso.sprite.IsoSprite s : scKey) if (s != null) n++;
        return n;
    }

    // Pre-boxed Double cache for masks 0..255 + 64-slot direct-mapped cache for higher masks (sprite set bits >= 1024).
    private static final Double[] MASK_DOUBLES = new Double[256];
    private static final Double[] INT_KEYS = new Double[2049];
    private static final int[] HI_MASK_KEY = new int[64];
    private static final Double[] HI_MASK_VAL = new Double[64];
    static {
        for (int i = 0; i < MASK_DOUBLES.length; i++) MASK_DOUBLES[i] = Double.valueOf(i);
        for (int i = 0; i < INT_KEYS.length; i++) INT_KEYS[i] = Double.valueOf(i);
    }
    private static Double intKey(int idx) { return idx < INT_KEYS.length ? INT_KEYS[idx] : Double.valueOf(idx); }
    private static Double boxedMask(int m) {
        if (m >= 0 && m < MASK_DOUBLES.length) return MASK_DOUBLES[m];
        int slot = (m * 0x9E3779B9) >>> 26;
        if (HI_MASK_KEY[slot] == m) {
            Double v = HI_MASK_VAL[slot];
            if (v != null) return v;
        }
        Double v = Double.valueOf(m);
        HI_MASK_KEY[slot] = m;
        HI_MASK_VAL[slot] = v;
        return v;
    }

    /** Every bit a handler may wait for: the answer when nothing can be ruled out. */
    static int all() {
        return ALL | typeBits | coordBit | allSpriteBits;
    }

    /** Called by PZButterSquares.lua when handlers change so pzbSquareMask skips checks nobody asked for. */
    @LuaMethod(name = "pzbSquareSetWanted", global = true)
    public static void setWanted(int w) {
        wantedMask = w;
    }

    static int spriteSet(String name, Iterable<?> sprites) {
        Integer bit = setBit.get(name);
        if (bit == null) {
            int b = FIRST_SET_BIT << setBit.size();
            if (b > LAST_SET_BIT || b <= 0) return 0;
            bit = b;
            setBit.put(name, bit);
        }
        Set<String> names = new HashSet<>();
        for (Object s : sprites) if (s instanceof String n) names.add(n);
        setNames.put(name, names);
        Map<String, Integer> next = new HashMap<>();
        int union = 0;
        for (Map.Entry<String, Set<String>> e : setNames.entrySet()) {
            int sb = setBit.get(e.getKey());
            union |= sb;
            for (String n : e.getValue()) next.merge(n, sb, (a, b) -> a | b);
        }
        bySprite = next;
        allSpriteBits = union;
        scKey = new zombie.iso.sprite.IsoSprite[SC_SIZE];
        scVal = new int[SC_SIZE];
        return bit;
    }

    static int spriteBits(String sprite) {
        Integer m = sprite == null ? null : bySprite.get(sprite);
        return m == null ? 0 : m;
    }

    private static int cachedSpriteBits(zombie.iso.sprite.IsoSprite sp, Map<String, Integer> sets,
                                        zombie.iso.sprite.IsoSprite[] ks, int[] vs) {
        int slot = System.identityHashCode(sp) & SC_MASK;
        if (ks[slot] == sp) return vs[slot];
        String name = sp.getName();
        Integer m = name == null ? null : sets.get(name);
        int bits = m == null ? 0 : m;
        ks[slot] = sp;
        vs[slot] = bits;
        return bits;
    }

    static long coordKey(int x, int y, int z) {
        return ((long) (z + 64) << 48) | ((long) (y & 0xffffff) << 24) | (x & 0xffffff);
    }

    private static long chunkCoordKey(int wx, int wy) {
        return ((long) wx << 32) | (wy & 0xffffffffL);
    }

    private static long[] toSortedUnique(long[] a, int n) {
        if (n == 0) return new long[0];
        java.util.Arrays.sort(a, 0, n);
        int w = 1;
        for (int i = 1; i < n; i++) if (a[i] != a[w - 1]) a[w++] = a[i];
        return w == a.length ? a : java.util.Arrays.copyOf(a, w);
    }

    static int setCoords(Set<Long> next) {
        int n = next.size();
        long[] ks = new long[n], cs = new long[n];
        int i = 0;
        for (long k : next) {
            ks[i] = k;
            int x = (int) (k & 0xffffffL);
            if ((x & 0x800000) != 0) x |= 0xff000000;
            int y = (int) ((k >>> 24) & 0xffffffL);
            if ((y & 0x800000) != 0) y |= 0xff000000;
            cs[i++] = chunkCoordKey(Math.floorDiv(x, 8), Math.floorDiv(y, 8));
        }
        coordKeys = toSortedUnique(ks, n);
        coordChunks = toSortedUnique(cs, n);
        coordBit = MASK_COORD;
        return coordBit;
    }

    static int coordBits(int x, int y, int z) {
        if (coordBit == 0) return 0;
        long[] ks = coordKeys;
        return ks.length > 0 && java.util.Arrays.binarySearch(ks, coordKey(x, y, z)) >= 0 ? coordBit : 0;
    }

    private static boolean chunkHasCoords(int wx, int wy) {
        long[] cs = coordChunks;
        return cs.length > 0 && java.util.Arrays.binarySearch(cs, chunkCoordKey(wx, wy)) >= 0;
    }

    /** The bit set for squares holding an object whose sprite name is a key of {@code names}; 0: could not register. */
    @LuaMethod(name = "pzbSquareSprites", global = true)
    public static int sprites(String setName, KahluaTable names) {
        try {
            if (setName == null || names == null) return 0;
            List<Object> keys = new ArrayList<>();
            for (KahluaTableIterator it = names.iterator(); it.advance(); ) keys.add(it.getKey());
            return keys.isEmpty() ? 0 : spriteSet(setName, keys);
        } catch (Throwable t) { return 0; }
    }

    /** "barricade" or "fireplace": the bit set for squares holding such an object; 0: unknown name. */
    @LuaMethod(name = "pzbSquareType", global = true)
    public static int type(String kind) {
        int bit = "barricade".equals(kind) ? MASK_BARRICADE : "fireplace".equals(kind) ? MASK_FIREPLACE : 0;
        typeBits |= bit;
        return bit;
    }

    /** The bit set for the squares named in {@code list} (1-based, entries with x, y, z); replaces the last list. 0: unreadable. */
    @LuaMethod(name = "pzbSquareCoords", global = true)
    public static int coords(KahluaTable list) {
        try {
            Set<Long> next = new HashSet<>();
            for (int i = 1, n = list.len(); i <= n; i++) {
                KahluaTable e = (KahluaTable) list.rawget(i);
                next.add(coordKey(((Number) e.rawget("x")).intValue(), ((Number) e.rawget("y")).intValue(), ((Number) e.rawget("z")).intValue()));
            }
            return setCoords(next);
        } catch (Throwable t) { return 0; }
    }

    private static int objectBits(List<IsoObject> objects, boolean checkContainer,
                                  int wantTypes, boolean wantSprites, Map<String, Integer> sets,
                                  zombie.iso.sprite.IsoSprite[] ks, int[] vs, int full,
                                  zombie.iso.sprite.IsoSprite[] lastSp, int[] lastSpBits) {
        int m = 0;
        boolean checkBar = (wantTypes & MASK_BARRICADE) != 0;
        boolean checkFire = (wantTypes & MASK_FIREPLACE) != 0;
        zombie.iso.sprite.IsoSprite lsp = lastSp != null ? lastSp[0] : null;
        int lspb = lastSp != null ? lastSpBits[0] : 0;
        int n = objects.size();
        if (GridObjects.hasElements()) {
            Object[] elems = GridObjects.elements(objects);
            for (int i = 0; i < n; i++) {
                IsoObject o = (IsoObject) elems[i];
                if (checkContainer && (m & MASK_CONTAINER) == 0 && o.getContainerCount() > 0) m |= MASK_CONTAINER;
                if (checkBar && (m & MASK_BARRICADE) == 0 && o instanceof IsoBarricade) m |= MASK_BARRICADE;
                if (checkFire && (m & MASK_FIREPLACE) == 0 && o instanceof IsoFireplace) m |= MASK_FIREPLACE;
                if (wantSprites) {
                    zombie.iso.sprite.IsoSprite sp = o.sprite;
                    if (sp != null) {
                        if (sp == lsp) {
                            m |= lspb;
                        } else {
                            int sb = cachedSpriteBits(sp, sets, ks, vs);
                            lsp = sp; lspb = sb;
                            m |= sb;
                        }
                    }
                    String sn = o.spriteName;
                    if (sn != null && (sp == null || sn != sp.name)) m |= spriteBits(sn);
                }
                if ((m & full) == full) break;
            }
            if (lastSp != null) { lastSp[0] = lsp; lastSpBits[0] = lspb; }
            return m;
        }
        if (objects instanceof ArrayList<IsoObject> al) {
            for (int i = 0; i < n; i++) {
                IsoObject o = al.get(i);
                if (checkContainer && (m & MASK_CONTAINER) == 0 && o.getContainerCount() > 0) m |= MASK_CONTAINER;
                if (checkBar && (m & MASK_BARRICADE) == 0 && o instanceof IsoBarricade) m |= MASK_BARRICADE;
                if (checkFire && (m & MASK_FIREPLACE) == 0 && o instanceof IsoFireplace) m |= MASK_FIREPLACE;
                if (wantSprites) {
                    zombie.iso.sprite.IsoSprite sp = o.sprite;
                    if (sp != null) {
                        if (sp == lsp) {
                            m |= lspb;
                        } else {
                            int sb = cachedSpriteBits(sp, sets, ks, vs);
                            lsp = sp; lspb = sb;
                            m |= sb;
                        }
                    }
                    String sn = o.spriteName;
                    if (sn != null && (sp == null || sn != sp.name)) m |= spriteBits(sn);
                }
                if ((m & full) == full) break;
            }
            if (lastSp != null) { lastSp[0] = lsp; lastSpBits[0] = lspb; }
            return m;
        }
        for (int i = 0; i < n; i++) {
            IsoObject o = objects.get(i);
            if (checkContainer && (m & MASK_CONTAINER) == 0 && o.getContainerCount() > 0) m |= MASK_CONTAINER;
            if (checkBar && (m & MASK_BARRICADE) == 0 && o instanceof IsoBarricade) m |= MASK_BARRICADE;
            if (checkFire && (m & MASK_FIREPLACE) == 0 && o instanceof IsoFireplace) m |= MASK_FIREPLACE;
            if (wantSprites) {
                zombie.iso.sprite.IsoSprite sp = o.sprite;
                if (sp != null) {
                    if (sp == lsp) {
                        m |= lspb;
                    } else {
                        int sb = cachedSpriteBits(sp, sets, ks, vs);
                        lsp = sp; lspb = sb;
                        m |= sb;
                    }
                }
                String sn = o.spriteName;
                if (sn != null && (sp == null || sn != sp.name)) m |= spriteBits(sn);
            }
            if ((m & full) == full) break;
        }
        if (lastSp != null) { lastSp[0] = lsp; lastSpBits[0] = lspb; }
        return m;
    }

    public static boolean on = true;
    private static boolean helper;

    static void init() {
        try { on = Settings.enabled; helper = Settings.flag("squareFlagsHelper"); } catch (Throwable t) { on = false; }
    }

    /**
     * Evaluates only the mask bits present in {@code want} (-1 = all bits). Broken/uninitialised squares fail safe to {@link #all()}.
     */
    static int maskWanted(IsoGridSquare square, int want) {
        if (!on) return all();
        if (square == null) return all();
        boolean h = helper;
        Map<String, Integer> sets = bySprite;
        int wt = typeBits & want;
        boolean ws = (allSpriteBits & want) != 0 && !sets.isEmpty();
        boolean wc = h && (want & MASK_CONTAINER) != 0;
        int full = (wc ? MASK_CONTAINER : 0) | wt | (ws ? (allSpriteBits & want) : 0);
        return maskFast(square, want, h, wc, wt, ws, sets, scKey, scVal, full, null, null);
    }

    private static int maskFast(IsoGridSquare square, int want, boolean h, boolean checkContainer,
                                int wantTypes, boolean wantSprites, Map<String, Integer> sets,
                                zombie.iso.sprite.IsoSprite[] ks, int[] vs, int full,
                                zombie.iso.sprite.IsoSprite[] lastSp, int[] lastSpBits) {
        try {
            // Fast broken-square check (bare allocated squares in tests have null object list).
            List<IsoObject> objects = GridObjects.list(square);
            if (objects == null) return all();
            if (want == 0) return 0;
            int m = 0;
            if ((want & (MASK_DOOR | MASK_SPECIAL)) != 0) {
                List<IsoObject> special = square.getSpecialObjects();
                int ns = special == null ? 0 : special.size();
                if (ns > 0) {
                    m |= MASK_SPECIAL;
                    if ((want & MASK_DOOR) != 0) {
                        for (int i = 0; i < ns; i++) {
                            IsoObject o = special.get(i);
                            if (o instanceof IsoDoor || (o instanceof IsoThumpable && ((IsoThumpable) o).isDoor())) {
                                m |= MASK_DOOR;
                                break;
                            }
                        }
                    }
                }
            }
            if ((want & MASK_WINDOW) != 0 && square.hasWindowOrWindowFrame()) m |= MASK_WINDOW;
            if ((want & MASK_VEHICLE) != 0 && hasVehicle(square)) m |= MASK_VEHICLE;
            if ((want & MASK_WORLD_ITEMS) != 0) {
                java.util.ArrayList<?> items = square.getWorldObjects();
                if (items != null && !items.isEmpty()) m |= MASK_WORLD_ITEMS;
            }
            if (!h) {
                m |= (MASK_STATIC_MOVERS | MASK_CONTAINER);
            } else if ((want & MASK_STATIC_MOVERS) != 0) {
                var sm = square.getStaticMovingObjects();
                if (sm == null) return all();
                if (!sm.isEmpty()) m |= MASK_STATIC_MOVERS;
            }
            if (full != 0 && !objects.isEmpty()) {
                m |= objectBits(objects, checkContainer, wantTypes, wantSprites, sets, ks, vs, full, lastSp, lastSpBits);
            }
            if (coordBit != 0 && (want & MASK_COORD) != 0) m |= coordBits(square.getX(), square.getY(), square.getZ());
            return m;
        } catch (Throwable t) {
            return all();
        }
    }

    // TODO: Variant rounds (V-009, V-021)
    /**
     * The door bit is set for any door (IsoDoor, or an IsoThumpable door) in either orientation: a superset of the
     * {@code square:HasDoor(true)} the Lua prefilter used, so a handler is never skipped that it would have run for.
     */
    @LuaMethod(name = "pzbSquareMask", global = true)
    public static int mask(IsoGridSquare square) {
        return maskWanted(square, wantedMask);
    }

    /** Key chunkDispatch: the Lua side listens to LoadChunk and gets only the squares a handler wants. */
    @LuaMethod(name = "pzbChunkDispatch", global = true)
    public static boolean chunkDispatch() {
        try { return on && Settings.flag("chunkDispatch"); } catch (Throwable t) { return false; }
    }

    // TODO: Variant rounds (V-011, V-027)
    /**
     * Fills {@code out} with pairs {@code out[2i-1] = square, out[2i] = its mask} for the squares of {@code chunk} (every
     * level) whose mask shares a bit with {@code wanted} (-1: every square), and returns the pair count. Any failure
     * refills {@code out} with every square, mask all bits, so every handler runs for each: the unfiltered behaviour.
     */
    @LuaMethod(name = "pzbChunkSquares", global = true)
    public static int chunkSquares(IsoChunk chunk, int wanted, KahluaTable out) {
        try { return fill(chunk, wanted, out); }
        catch (Throwable t) {
            try { return fill(chunk, -1, out, true); } catch (Throwable t2) { return 0; }
        }
    }

    private static int fill(IsoChunk chunk, int wanted, KahluaTable out) { return fill(chunk, wanted, out, false); }

    private static boolean hasVehicle(IsoGridSquare square) {
        if (zombie.network.GameServer.server) {
            return zombie.network.ServerMap.instance != null && square.getVehicleContainer() != null;
        }
        return zombie.iso.IsoWorld.instance != null && zombie.iso.IsoWorld.instance.currentCell != null
            && square.getVehicleContainer() != null;
    }

    /** True if any chunk in the 3x3 neighborhood of {@code chunk} has at least one vehicle (hoists 64..512 getVehicleContainer calls/chunk). */
    private static boolean chunkHasNearbyVehicles(IsoChunk chunk) {
        int wx = chunk.wx, wy = chunk.wy;
        if (zombie.network.GameServer.server) {
            var sm = zombie.network.ServerMap.instance;
            if (sm == null) return false;
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++) {
                    IsoChunk c = sm.getChunk(wx + dx, wy + dy);
                    if (c != null && c.vehicles != null && !c.vehicles.isEmpty()) return true;
                }
            return false;
        }
        var w = zombie.iso.IsoWorld.instance;
        var cell = w == null ? null : w.currentCell;
        if (cell == null) return false;
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++) {
                IsoChunk c = cell.getChunk(wx + dx, wy + dy);
                if (c != null && c.vehicles != null && !c.vehicles.isEmpty()) return true;
            }
        return false;
    }

    private static int fill(IsoChunk chunk, int wanted, KahluaTable out, boolean unfiltered) {
        if (!unfiltered && wanted == 0) {
            if (!out.isEmpty()) out.wipe();
            return 0;
        }
        int effWanted = wanted;
        if (!unfiltered) {
            if ((effWanted & MASK_VEHICLE) != 0 && !chunkHasNearbyVehicles(chunk)) effWanted &= ~MASK_VEHICLE;
            if (coordBit != 0 && (effWanted & MASK_COORD) != 0 && !chunkHasCoords(chunk.wx, chunk.wy)) effWanted &= ~MASK_COORD;
            if (effWanted == 0) {
                if (!out.isEmpty()) out.wipe();
                return 0;
            }
        }
        // Hoist per-chunk invariants once instead of re-reading volatile fields & recomputing masks for every square.
        boolean enabled = on;
        boolean h = helper;
        Map<String, Integer> sets = bySprite;
        int wt = typeBits & effWanted;
        boolean ws = (allSpriteBits & effWanted) != 0 && !sets.isEmpty();
        boolean wc = h && (effWanted & MASK_CONTAINER) != 0;
        int full = (wc ? MASK_CONTAINER : 0) | wt | (ws ? (allSpriteBits & effWanted) : 0);
        zombie.iso.sprite.IsoSprite[] ks = scKey;
        int[] vs = scVal;

        int n = 0, every = (unfiltered || !enabled) ? all() : 0;
        Double everyBoxed = (unfiltered || !enabled) ? boxedMask(every) : null;
        boolean forceAll = unfiltered || !enabled;
        Map<Object, Object> del = (out instanceof se.krka.kahlua.j2se.KahluaTableImpl kt) ? kt.delegate : null;
        Double[] ik = INT_KEYS;
        zombie.iso.sprite.IsoSprite[] lastSp = ws ? new zombie.iso.sprite.IsoSprite[1] : null;
        int[] lastSpBits = ws ? new int[1] : null;
        for (int z = chunk.getMinLevel(); z <= chunk.getMaxLevel(); z++) {
            IsoGridSquare[] level = chunk.getSquaresForLevel(z);
            if (level == null) continue;
            for (int i = 0, len = level.length; i < len; i++) {
                IsoGridSquare sq = level[i];
                if (sq == null) continue;
                int m = forceAll ? every : maskFast(sq, effWanted, h, wc, wt, ws, sets, ks, vs, full, lastSp, lastSpBits);
                if (wanted != -1 && (m & wanted) == 0) continue;
                int idx = n << 1;
                Double mv = forceAll ? everyBoxed : boxedMask(m);
                if (del != null) {
                    del.put(idx + 1 < ik.length ? ik[idx + 1] : Double.valueOf(idx + 1), sq);
                    del.put(idx + 2 < ik.length ? ik[idx + 2] : Double.valueOf(idx + 2), mv);
                } else {
                    out.rawset(idx + 1, sq);
                    out.rawset(idx + 2, mv);
                }
                n++;
            }
        }
        // Clear only stale trailing pairs from an earlier larger call instead of wiping the whole table up front.
        if (del != null) {
            int expected = n << 1;
            if (del.size() > expected) {
                for (int idx = expected + 1; del.remove(intKey(idx)) != null; idx += 2) {
                    del.remove(intKey(idx + 1));
                }
            }
        } else {
            for (int idx = (n << 1) + 1; out.rawget(idx) != null; idx += 2) {
                out.rawset(idx, null);
                out.rawset(idx + 1, null);
            }
        }
        return n;
    }

    static void resetForTest() {
        setBit.clear(); setNames.clear(); bySprite = Map.of(); coordKeys = new long[0]; coordChunks = new long[0];
        typeBits = 0; coordBit = 0; allSpriteBits = 0; wantedMask = -1;
        scKey = new zombie.iso.sprite.IsoSprite[SC_SIZE];
        scVal = new int[SC_SIZE];
    }
}
