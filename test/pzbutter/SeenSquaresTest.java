package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;

/** SeenSquares: a search is shown a square again only when it is new to the window, its objects changed, or ten seconds passed. */
final class SeenSquaresTest {
    private SeenSquaresTest() {}

    private static final Map<Long, IsoGridSquare> WORLD = new HashMap<>();
    private static final Map<IsoGridSquare, List<IsoObject>> OBJECTS = new java.util.IdentityHashMap<>();

    static void run() throws Exception {
        var u = ModScanTest.unsafe();
        for (int x = -10; x <= 10; x++) for (int y = -10; y <= 10; y++) {
            var sq = (IsoGridSquare) u.allocateInstance(IsoGridSquare.class);
            WORLD.put(key(x, y), sq);
            OBJECTS.put(sq, new ArrayList<>(List.of((IsoObject) u.allocateInstance(IsoObject.class))));
        }
        WORLD.remove(key(1, 1));                         // not loaded
        OBJECTS.get(WORLD.get(key(2, 2))).clear();       // nothing on it
        var m = new SeenSquares.Memory(5);
        check(look(m, -2, -2, 0, true) == 23, "first look: all but the empty and the unloaded square");
        check(look(m, -2, -2, 1, true) == 0, "nothing new");
        check(look(m, -1, -2, 2, true) == 5, "one step: the new column");
        check(look(m, -2, -2, 3, true) == 5, "a step back: that column was forgotten");
        check(look(m, -2, -2, 4, false) == 0, "still nothing new");

        var changed = OBJECTS.get(WORLD.get(key(0, 0)));
        var extra = (IsoObject) u.allocateInstance(IsoObject.class);
        changed.add(extra);
        check(look(m, -2, -2, 5, false) == 1 && look(m, -2, -2, 6, false) == 1, "an added object, shown until it was looked at");
        check(look(m, -2, -2, 7, true) == 1 && look(m, -2, -2, 8, true) == 0, "looked at");
        extra.sprite = (zombie.iso.sprite.IsoSprite) u.allocateInstance(zombie.iso.sprite.IsoSprite.class);
        check(look(m, -2, -2, 9, true) == 1 && look(m, -2, -2, 10, true) == 0, "another sprite");
        extra.container = (zombie.inventory.ItemContainer) u.allocateInstance(zombie.inventory.ItemContainer.class);
        check(look(m, -2, -2, 11, true) == 1 && look(m, -2, -2, 12, true) == 0, "a container");
        changed.remove(extra);
        check(look(m, -2, -2, 13, true) == 1 && look(m, -2, -2, 14, true) == 0, "an object taken away");
        check(look(m, -2, -2, 12 + SeenSquares.KEEP_MS, true) == 23 - 1, "after ten seconds all are shown again, but the one looked at later");

        // while the search was on another floor the window moved two columns away and came back: those columns are new again
        check(look(m, -2, -2, 20 + SeenSquares.KEEP_MS, true) <= 1 && look(m, -2, -2, 21 + SeenSquares.KEEP_MS, true) == 0, "all looked at");
        m.pass(0, -2, 5);
        m.pass(-2, -2, 5);
        check(look(m, -2, -2, 22 + SeenSquares.KEEP_MS, true) == 10, "two columns left the window");

        // places far from zero, on both sides, share the slots without a mix-up
        check(new SeenSquares.Memory(3).slot(-1, -1) == 8 && new SeenSquares.Memory(3).slot(12_000, 9_002) == 2, "slots");
        check(SeenSquares.mark(null) == 0 && SeenSquares.mark(List.of()) == 0, "nothing on it");
        check(SeenSquares.fresh("t", 0, 0, SeenSquares.MAX_SIDE + 1, 0, null) == -1 && SeenSquares.fresh("t", 0, 0, 3, 32, null) == -1, "cannot be said");
        SeenSquares.seen("never asked", 0, 0, 0);
    }

    private static long key(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

    /** One pass of a search over its window; returns how many squares it was shown. */
    private static int look(SeenSquares.Memory m, int x0, int y0, long now, boolean ask) {
        var out = zombie.Lua.LuaManager.platform.newTable();
        int count = m.fresh(x0, y0, now, (x, y) -> WORLD.get(key(x, y)), OBJECTS::get, out);
        int found = 0;
        for (int i = 0; i < m.n; i++) for (int j = 0; j < m.n; j++) {
            Object sq = out.rawget(i * m.n + j + 1);
            if (sq == null) continue;
            check(sq == WORLD.get(key(x0 + i, y0 + j)), "the square of its place");
            found++;
            if (ask) m.look(x0 + i, y0 + j, now);
        }
        check(found == count, "count");
        return count;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("SeenSquaresTest: " + what); }
}
