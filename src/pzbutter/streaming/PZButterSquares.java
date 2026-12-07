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
    /** set name -> its bit; a name keeps its bit when it is registered again (Lua reload) */
    private static final Map<String, Integer> setBit = new HashMap<>();
    private static final Map<String, Set<String>> setNames = new HashMap<>();
    /** sprite name -> the bits of every set that holds it */
    private static volatile Map<String, Integer> bySprite = Map.of();
    private static volatile Set<Long> coords = Set.of();

    /** Every bit a handler may wait for: the answer when nothing can be ruled out. */
    static int all() {
        int m = ALL | typeBits | coordBit;
        for (int b : setBit.values()) m |= b;
        return m;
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
        for (Map.Entry<String, Set<String>> e : setNames.entrySet())
            for (String n : e.getValue()) next.merge(n, setBit.get(e.getKey()), (a, b) -> a | b);
        bySprite = next;
        return bit;
    }

    static int spriteBits(String sprite) {
        Integer m = sprite == null ? null : bySprite.get(sprite);
        return m == null ? 0 : m;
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

    private static int objectBits(IsoGridSquare square) {
        Map<String, Integer> sets = bySprite;
        int types = typeBits;
        if (types == 0 && sets.isEmpty()) return 0;
        int m = 0;
        List<IsoObject> objects = square.getObjects();
        for (int i = 0, n = objects.size(); i < n; i++) {
            IsoObject o = objects.get(i);
            if ((types & MASK_BARRICADE) != 0 && o instanceof IsoBarricade) m |= MASK_BARRICADE;
            if ((types & MASK_FIREPLACE) != 0 && o instanceof IsoFireplace) m |= MASK_FIREPLACE;
            if (!sets.isEmpty())   // both names: Lua targets match on either
                m |= spriteBits(o.getSpriteName()) | (o.getSprite() == null ? 0 : spriteBits(o.getSprite().getName()));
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

    private static boolean hasContainer(IsoGridSquare square) {
        List<IsoObject> objects = square.getObjects();
        for (int i = 0, n = objects.size(); i < n; i++) if (objects.get(i).getContainerCount() > 0) return true;
        return false;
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

    // TODO: Variant rounds (V-009, V-021)
    /**
     * The door bit is set for any door (IsoDoor, or an IsoThumpable door) in either orientation: a superset of the
     * {@code square:HasDoor(true)} the Lua prefilter used, so a handler is never skipped that it would have run for.
     */
    @LuaMethod(name = "pzbSquareMask", global = true)
    public static int mask(IsoGridSquare square) {
        if (!on) return all();   // PZ Butter off: no filtering, every handler runs
        try {
            List<IsoObject> special = square.getSpecialObjects();
            int ns = special == null ? 0 : special.size();
            boolean door = false;
            for (int i = 0; i < ns && !door; i++) {
                IsoObject o = special.get(i);
                door = o instanceof IsoDoor || (o instanceof IsoThumpable && ((IsoThumpable) o).isDoor());
            }
            java.util.ArrayList<?> items = square.getWorldObjects();
            return bits(door, square.hasWindowOrWindowFrame(), square.getVehicleContainer() != null,
                    items == null ? 0 : items.size(), ns)
                | extraBits(helper, helper && !square.getStaticMovingObjects().isEmpty(), helper && hasContainer(square))
                | objectBits(square) | (coordBit == 0 ? 0 : coordBits(square.getX(), square.getY(), square.getZ()));
        } catch (Throwable t) {
            return all();
        }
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

    private static int fill(IsoChunk chunk, int wanted, KahluaTable out, boolean unfiltered) {
        out.wipe();
        int n = 0, every = unfiltered ? all() : 0;
        for (int z = chunk.getMinLevel(); z <= chunk.getMaxLevel(); z++) {
            IsoGridSquare[] level = chunk.getSquaresForLevel(z);
            if (level == null) continue;
            for (IsoGridSquare sq : level) {
                if (sq == null) continue;
                int m = unfiltered ? every : mask(sq);
                if (wanted != -1 && (m & wanted) == 0) continue;
                out.rawset(2 * n + 1, sq);
                out.rawset(2 * n + 2, (Object) Double.valueOf(m));
                n++;
            }
        }
        return n;
    }

    public static void run() {
        assert bits(false, false, false, 0, 0) == 0;
        assert bits(true, false, false, 0, 0) == MASK_DOOR;
        assert bits(false, true, false, 0, 0) == MASK_WINDOW;
        assert bits(false, false, true, 0, 0) == MASK_VEHICLE;
        assert bits(false, false, false, 1, 0) == MASK_WORLD_ITEMS;
        assert bits(false, false, false, 0, 3) == MASK_SPECIAL;
        assert bits(true, true, true, 2, 2) == (MASK_DOOR | MASK_WINDOW | MASK_VEHICLE | MASK_WORLD_ITEMS | MASK_SPECIAL);
        assert bits(true, false, false, 4, 0) == (MASK_DOOR | MASK_WORLD_ITEMS);
        assert extraBits(true, false, false) == 0;
        assert extraBits(true, true, false) == MASK_STATIC_MOVERS && MASK_STATIC_MOVERS == 32;
        assert extraBits(true, false, true) == MASK_CONTAINER && MASK_CONTAINER == 64;
        assert extraBits(true, true, true) == 96;
        assert extraBits(false, false, false) == 96 : "key off: both bits on every square";
        assert mask(null) == ALL && ALL == 127;
        assert spriteBits("a") == 0 && all() == ALL;
        int a = spriteSet("t.one", java.util.List.of("a", "b")), b = spriteSet("t.two", java.util.List.of("b", 7));
        assert a == 1024 && b == 2048 : a + " " + b;
        assert spriteBits("a") == a && spriteBits("b") == (a | b) && spriteBits("c") == 0;
        assert spriteSet("t.one", java.util.List.of("c")) == a : "a name keeps its bit";
        assert spriteBits("a") == 0 && spriteBits("c") == a && spriteBits("b") == b;
        assert coordBits(1, 2, 0) == 0;
        assert setCoords(java.util.Set.of(coordKey(12000, 900, -1))) == MASK_COORD;
        assert coordBits(12000, 900, -1) == MASK_COORD && coordBits(12000, 900, 0) == 0 && coordBits(900, 12000, -1) == 0;
        assert type("barricade") == MASK_BARRICADE && type("fireplace") == MASK_FIREPLACE && type("door") == 0;
        assert chunkSquares(null, -1, null) == 0 : "never throws";
        assert mask(null) == (ALL | MASK_BARRICADE | MASK_FIREPLACE | MASK_COORD | a | b) : "a failure sets every asked bit";
        setBit.clear(); setNames.clear(); bySprite = Map.of(); coords = Set.of(); typeBits = 0; coordBit = 0;
    }
}
