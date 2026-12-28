package pzbutter;

import java.util.concurrent.atomic.LongAdder;
import zombie.characters.IsoPlayer;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.vehicles.BaseVehicle;

/**
 * serverCellsAhead (server): an area of 64x64 tiles is read when it comes within a player's range, and in a fast car the player is there before it
 * is finished. For a car above 50 km/h the areas its range reaches in the next four seconds are wanted too, so they are read while nobody needs them.
 * One new area at a time, and none while another is being read. They are only asked for: when the car turns away the game drops them by its own rule.
 */
@On(Threads.Kind.ANY)
public final class CellsAhead {
    private CellsAhead() {}

    public static final Guard guard = Guard.auto("serverCellsAhead");
    private static final float FAST = 50 / 3.6f, FAST_SQ = FAST * FAST, SECONDS = 4f, INV_CELL = 1f / 64f;
    private static final int STEPS = 8;   // 250 km/h: a point every 35 tiles, so no area on the way is missed
    private static final float STEP_CELL = (SECONDS / STEPS) * INV_CELL;   // 1/128f, exact power of two
    private static final LongAdder ASKED = Work.counter("serverCellsAhead");
    private static final long[] path = new long[STEPS + 1];

    static long cell(int cx, int cy) { return ((long) cx << 32) | (cy & 0xffffffffL); }

    private static int floor(float v) { int i = (int) v; return v < i ? i - 1 : i; }

    /** The areas the edge of the range ({@code reach} tiles ahead) crosses in the next four seconds, nearest first; tiles and tiles per second. Returns how many. */
    static int path(float x, float y, float vx, float vy, float reach, long[] out) {
        float v2 = vx * vx + vy * vy;
        if (!(v2 > FAST_SQ)) return 0;
        float t0 = reach / (float) Math.sqrt(v2);
        float fx = (x + vx * t0) * INV_CELL, fy = (y + vy * t0) * INV_CELL;
        float dx = vx * STEP_CELL, dy = vy * STEP_CELL;
        int prevX = floor(fx), prevY = floor(fy);
        out[0] = cell(prevX, prevY);
        int n = 1;
        for (int i = 1; i <= STEPS; i++) {
            int cx = floor(fx + i * dx), cy = floor(fy + i * dy);
            if (cx != prevX || cy != prevY) {
                prevX = cx; prevY = cy;
                out[n++] = cell(cx, cy);
            }
        }
        return n;
    }

    /** After the server cleared its list of wanted areas for this tick. */
    @Guarded(value = "guard", check = true)
    public static void wanted(Object map) {
        Threads.assertMain("serverCellsAhead");
        ServerMap m = (ServerMap) map;
        boolean busy = false;
        int minX = m.getMinX(), minY = m.getMinY();
        for (IsoPlayer p : GameServer.Players) {
            BaseVehicle car = p.getVehicle();
            if (car == null || car.getDriver() != p) continue;
            int n = path(p.getX(), p.getY(), car.jniLinearVelocity.x, car.jniLinearVelocity.z, p.onlineChunkGridWidth / 2 * 8, path);   // z is the map's y
            for (int i = 0; i < n; i++) {
                int cx = (int) (path[i] >> 32) - minX, cy = (int) path[i] - minY;
                if (m.isInvalidCell(cx, cy)) break;
                if (m.getCell(cx, cy) == null) {
                    if (busy || (busy = reading(m))) break;
                    ASKED.increment();
                }
                m.loadOrKeepRelevent(cx, cy);
            }
        }
    }

    private static boolean reading(ServerMap m) {
        for (var c : m.loadedCells) if (!c.isLoaded) return true;
        return false;
    }
}
