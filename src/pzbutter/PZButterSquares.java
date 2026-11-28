package pzbutter;

import java.util.List;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoDoor;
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

    /**
     * The door bit is set for any door (IsoDoor, or an IsoThumpable door) in either orientation: a superset of the
     * {@code square:HasDoor(true)} the Lua prefilter used, so a handler is never skipped that it would have run for.
     */
    @LuaMethod(name = "pzbSquareMask", global = true)
    public static int mask(IsoGridSquare square) {
        if (!on) return ALL;   // PZ Butter off: no filtering, every handler runs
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
                | extraBits(helper, helper && !square.getStaticMovingObjects().isEmpty(), helper && hasContainer(square));
        } catch (Throwable t) {
            return ALL;
        }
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
    }
}
