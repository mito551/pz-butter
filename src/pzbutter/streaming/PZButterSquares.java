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
    private static volatile Set<Long> coords = Set.of();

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

    // Pre-boxed Double cache for masks 0..255 (eliminates per-square Double heap allocation in chunkSquares).
    private static final Double[] MASK_DOUBLES = new Double[256];
    static { for (int i = 0; i < MASK_DOUBLES.length; i++) MASK_DOUBLES[i] = Double.valueOf(i); }
    private static Double boxedMask(int m) { return (m >= 0 && m < MASK_DOUBLES.length) ? MASK_DOUBLES[m] : Double.valueOf(m); }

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

    private static int cachedSpriteBits(zombie.iso.sprite.IsoSprite sp, Map<String, Integer> sets) {
        if (sp == null) return 0;
        zombie.iso.sprite.IsoSprite[] ks = scKey;
        int[] vs = scVal;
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

    static int setCoords(Set<Long> next) {
        coords = next;
        coordBit = MASK_COORD;
        return coordBit;
    }

    static int coordBits(int x, int y, int z) {
        return coordBit != 0 && coords.contains(coordKey(x, y, z)) ? coordBit : 0;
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

    private static int objectBits(IsoGridSquare square, int want, boolean checkContainer) {
        Map<String, Integer> sets = bySprite;
        int wantTypes = typeBits & want;
        boolean wantSprites = (allSpriteBits & want) != 0 && !sets.isEmpty();
        if (!checkContainer && wantTypes == 0 && !wantSprites) return 0;
        int m = 0;
        int full = (checkContainer ? MASK_CONTAINER : 0) | wantTypes | (wantSprites ? (allSpriteBits & want) : 0);
        List<IsoObject> objects = GridObjects.list(square);
        for (int i = 0, n = objects.size(); i < n; i++) {
            IsoObject o = objects.get(i);
            if (checkContainer && (m & MASK_CONTAINER) == 0 && o.getContainerCount() > 0) m |= MASK_CONTAINER;
            if ((wantTypes & MASK_BARRICADE) != 0 && (m & MASK_BARRICADE) == 0 && o instanceof IsoBarricade) m |= MASK_BARRICADE;
            if ((wantTypes & MASK_FIREPLACE) != 0 && (m & MASK_FIREPLACE) == 0 && o instanceof IsoFireplace) m |= MASK_FIREPLACE;
            if (wantSprites) {
                zombie.iso.sprite.IsoSprite sp = o.getSprite();
                if (sp != null) m |= cachedSpriteBits(sp, sets);
                String sn = o.getSpriteName();
                if (sn != null && (sp == null || sn != sp.getName())) m |= spriteBits(sn);
            }
            if ((m & full) == full) break;
        }
        return m;
    }

    public static boolean on = true;
    private static boolean helper;

    static void init() {
        try { on = Settings.enabled; helper = Settings.flag("squareFlagsHelper"); } catch (Throwable t) { on = false; }
    }

    /** squareFlagsHelper's two bits. Off: both are set on every square, so their handlers run everywhere, as stock. */
    static int extraBits(boolean helper, boolean staticMovers, boolean container) {
        if (!helper) return MASK_STATIC_MOVERS | MASK_CONTAINER;
        return (staticMovers ? MASK_STATIC_MOVERS : 0) | (container ? MASK_CONTAINER : 0);
    }

    /** The mask from five facts about a square. */
    static int bits(boolean door, boolean window, boolean vehicle, int worldItems, int specialObjects) {
        int m = 0;
        if (door) m |= MASK_DOOR;
        if (window) m |= MASK_WINDOW;
        if (vehicle) m |= MASK_VEHICLE;
        if (worldItems > 0) m |= MASK_WORLD_ITEMS;
        if (specialObjects > 0) m |= MASK_SPECIAL;
        return m;
    }

    /**
     * Evaluates only the mask bits present in {@code want} (-1 = all bits). Broken/uninitialised squares fail safe to {@link #all()}.
     */
    static int maskWanted(IsoGridSquare square, int want) {
        if (!on) return all();
        if (square == null) return all();
        try {
            // Fast broken-square check (bare allocated squares in tests have null object/static lists).
            if (GridObjects.list(square) == null || square.getStaticMovingObjects() == null) return all();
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
            boolean h = helper;
            if (!h) {
                m |= (MASK_STATIC_MOVERS | MASK_CONTAINER);
            } else if ((want & MASK_STATIC_MOVERS) != 0 && !square.getStaticMovingObjects().isEmpty()) {
                m |= MASK_STATIC_MOVERS;
            }
            m |= objectBits(square, want, h && (want & MASK_CONTAINER) != 0);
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
        out.wipe();
        if (!unfiltered && wanted == 0) return 0;
        int effWanted = wanted;
        if (!unfiltered && (effWanted & MASK_VEHICLE) != 0 && !chunkHasNearbyVehicles(chunk)) {
            effWanted &= ~MASK_VEHICLE;
            if (effWanted == 0) return 0;
        }
        int n = 0, every = unfiltered ? all() : 0;
        Double everyBoxed = unfiltered ? boxedMask(every) : null;
        for (int z = chunk.getMinLevel(); z <= chunk.getMaxLevel(); z++) {
            IsoGridSquare[] level = chunk.getSquaresForLevel(z);
            if (level == null) continue;
            for (int i = 0, len = level.length; i < len; i++) {
                IsoGridSquare sq = level[i];
                if (sq == null) continue;
                int m = unfiltered ? every : maskWanted(sq, effWanted);
                if (wanted != -1 && (m & wanted) == 0) continue;
                int idx = n << 1;
                out.rawset(idx + 1, sq);
                out.rawset(idx + 2, unfiltered ? everyBoxed : boxedMask(m));
                n++;
            }
        }
        return n;
    }

    static void resetForTest() {
        setBit.clear(); setNames.clear(); bySprite = Map.of(); coords = Set.of();
        typeBits = 0; coordBit = 0; allSpriteBits = 0; wantedMask = -1;
        scKey = new zombie.iso.sprite.IsoSprite[SC_SIZE];
        scVal = new int[SC_SIZE];
    }
}
