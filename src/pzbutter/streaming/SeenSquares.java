package pzbutter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;

/**
 * For a mod's Lua search that walks every object on the squares around the player over and over: which of those squares are new to it or
 * have changed since it last looked at them. What the search looks for is not known here and need not be: the same objects with the
 * same sprites give it the same answer. A square is forgotten once the window leaves it, whichever floor the search is on at that time
 * (the mod may have dropped what it found there), and after {@link #KEEP_MS} it counts as new again.
 * Game thread only (called from Lua). Keeps numbers, never a square or an object.
 */
public final class SeenSquares {
    private SeenSquares() {}

    static final int MAX_SIDE = 81;
    static final long KEEP_MS = 10_000;

    interface Floor { IsoGridSquare at(int x, int y); }
    interface Objects { List<IsoObject> of(IsoGridSquare square); }

    /** One search on one floor; the slot of (x, y) is its place in a window of side n that wraps around, so moving costs nothing. */
    static final class Memory {
        final int n;
        final long[] place, seen, next, at;
        /** The squares that every window since the last look at this floor covered. */
        int fromX = Integer.MIN_VALUE, fromY = Integer.MIN_VALUE, toX = Integer.MAX_VALUE, toY = Integer.MAX_VALUE;

        Memory(int n) {
            this.n = n;
            place = new long[n * n];
            seen = new long[n * n];
            next = new long[n * n];
            at = new long[n * n];
        }

        int slot(int x, int y) { return Math.floorMod(x, n) * n + Math.floorMod(y, n); }

        /** The search runs with this window, on this floor or another. */
        void pass(int x0, int y0, int side) {
            fromX = Math.max(fromX, x0);
            fromY = Math.max(fromY, y0);
            toX = Math.min(toX, x0 + side - 1);
            toY = Math.min(toY, y0 + side - 1);
        }

        /** Fills {@code out} with the squares to look at, at [(x - x0) * n + (y - y0) + 1]; returns how many. */
        int fresh(int x0, int y0, long now, Floor floor, Objects objects, KahluaTable out) {
            int count = 0;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    int x = x0 + i, y = y0 + j, slot = slot(x, y);
                    long p = place(x, y);
                    if (place[slot] != p || x < fromX || x > toX || y < fromY || y > toY) { place[slot] = p; seen[slot] = 0; }
                    IsoGridSquare square = floor.at(x, y);
                    long mark = square == null ? 0 : mark(objects.of(square));
                    if (mark == 0) { seen[slot] = 0; continue; }
                    if (seen[slot] == mark && now - at[slot] < KEEP_MS) continue;
                    next[slot] = mark;
                    out.rawset(i * n + j + 1, square);
                    count++;
                }
            }
            fromX = x0;
            fromY = y0;
            toX = x0 + n - 1;
            toY = y0 + n - 1;
            return count;
        }

        void look(int x, int y, long now) {
            int slot = slot(x, y);
            if (place[slot] != place(x, y)) return;
            seen[slot] = next[slot];
            at[slot] = now;
        }

        private static long place(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }
    }

    /** What lies on a square, as one number: which objects, their sprites, and whether each has a container. 0: nothing. */
    static long mark(List<IsoObject> objects) {
        int size = objects == null ? 0 : objects.size();
        if (size == 0) return 0;
        long h = size;
        for (int i = 0; i < size; i++) {
            IsoObject o = objects.get(i);
            if (o == null) continue;
            h = h * 31 + System.identityHashCode(o);
            h = h * 31 + System.identityHashCode(o.getSprite());
            h = h * 31 + (o.getContainer() == null ? 1 : 2);
        }
        return h == 0 ? 1 : h;
    }

    /** search name -> its memory per floor (-32 to 31) */
    private static final Map<String, Memory[]> memories = new HashMap<>();

    private static long now() { return System.nanoTime() / 1_000_000; }

    /**
     * Fills {@code out} with the squares of the window (x0, y0) to (x0 + n - 1, y0 + n - 1) on floor z that the search should look at;
     * returns how many, or -1 when that cannot be said (the search then looks at every square, as without this).
     */
    @LuaMethod(name = "pzbNearFresh", global = true)
    public static int fresh(String search, int x0, int y0, int n, int z, KahluaTable out) {
        try {
            if (n < 1 || n > MAX_SIDE || z < -32 || z > 31) return -1;
            IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.getCell();
            if (cell == null) return -1;
            if (!out.isEmpty()) out.wipe();
            Memory[] floors = memories.computeIfAbsent(search, k -> new Memory[64]);
            Memory m = floors[z + 32];
            if (m == null || m.n != n) floors[z + 32] = m = new Memory(n);
            for (Memory f : floors) if (f != null) f.pass(x0, y0, n);
            return m.fresh(x0, y0, now(), (x, y) -> cell.getGridSquare(x, y, z), GridObjects::list, out);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** The search was given this square. */
    @LuaMethod(name = "pzbNearSeen", global = true)
    public static void seen(String search, int x, int y, int z) {
        try {
            Memory[] floors = memories.get(search);
            if (floors != null && z >= -32 && z <= 31 && floors[z + 32] != null) floors[z + 32].look(x, y, now());
        } catch (Throwable t) { /* it is shown again next time */ }
    }
}
