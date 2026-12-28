package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.Arrays;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoMetaChunk;
import zombie.iso.zones.Zone;

/**
 * metaZoneShare: the world map keeps a list of zones (forest, town, road ...) for every 8x8 tiles, over a million lists on the game's own map,
 * and most are the same as their neighbour's. Here chunks with the same zones in the same order share one list. A shared list is never
 * changed: adding or removing a zone gives the chunk another list, and a small table remembers which one, so a zone laid over ten
 * thousand chunks makes a handful of lists instead of ten thousand.
 */
@On(Threads.Kind.ANY)
public final class ZoneLists {
    private ZoneLists() {}

    public static final Guard guard = new Guard("metaZoneShare");
    private static final VarHandle ZONES = Game.field(IsoMetaChunk.class, "zones", Zone[].class), SIZE = Game.field(IsoMetaChunk.class, "zonesSize", int.class);

    @Guarded("guard")
    static void init() {
        if (ZONES == null || SIZE == null) return;
        WorldExit.join("metaZoneShare", () -> { Arrays.fill(steps, null); Arrays.fill(singletons, null); });
        guard.arm();
    }

    /** List {@code from} with {@code zone} added is list {@code to}. Final fields: a thread that sees the record sees all of it. */
    private record Step(Zone[] from, Zone zone, Zone[] to) {}
    private record Step1(Zone zone, Zone[] to) {}
    private static final Step[] steps = new Step[1024];
    private static final Step1[] singletons = new Step1[256];

    /** The list after adding a zone. The size counts, not the length: a list from before the switch can have spare room. */
    static Zone[] plus(Zone[] from, int size, Zone zone) {
        if (from == null) {
            int at = System.identityHashCode(zone) & 255;
            Step1 s = singletons[at];
            if (s != null && s.zone == zone) return s.to;
            Zone[] to = new Zone[] { zone };
            singletons[at] = new Step1(zone, to);
            return to;
        }
        if (from.length == size) {
            int at = (System.identityHashCode(from) ^ (System.identityHashCode(zone) * 31)) & 1023;
            Step s = steps[at];
            if (s != null && s.from == from && s.zone == zone) return s.to;
            Zone[] to = Arrays.copyOf(from, size + 1);
            to[size] = zone;
            steps[at] = new Step(from, zone, to);
            return to;
        }
        Zone[] to = Arrays.copyOf(from, size + 1);
        to[size] = zone;
        return to;
    }

    /** The list without the zone's first entry, null when nothing is left, the same list when it is not in it. */
    static Zone[] minus(Zone[] from, int size, Zone zone) {
        int i = 0;
        while (i < size && from[i] != zone) i++;
        if (i == size) return from;
        if (size == 1) return null;
        Zone[] to = new Zone[size - 1];
        System.arraycopy(from, 0, to, 0, i);
        System.arraycopy(from, i + 1, to, i, size - 1 - i);
        return to;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean add(Object chunk, Zone zone) {
        IsoMetaChunk c = (IsoMetaChunk) chunk;
        int size = (int) SIZE.get(c);
        ZONES.setRelease(c, plus(size == 0 ? null : (Zone[]) ZONES.get(c), size, zone));
        SIZE.setRelease(c, size + 1);
        return true;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean remove(Object chunk, Zone zone) {
        IsoMetaChunk c = (IsoMetaChunk) chunk;
        Zone[] from = (Zone[]) ZONES.get(c);
        if (from == null) return true;
        int size = (int) SIZE.get(c);
        Zone[] to = minus(from, size, zone);
        if (to == from) return true;
        SIZE.setRelease(c, size - 1);
        ZONES.setRelease(c, to);
        return true;
    }

    /** The game empties the list itself first; a shared one must keep its zones. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean clear(Object chunk) {
        IsoMetaChunk c = (IsoMetaChunk) chunk;
        SIZE.setRelease(c, 0);
        ZONES.setRelease(c, null);
        return true;
    }

    @Patch(className = "zombie.iso.IsoMetaChunk", methodName = "addZone", strictMatch = true)
    @Uses({"metaZoneShare"})
    public static class Add {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Zone zone) { return add(self, zone); }
    }

    @Patch(className = "zombie.iso.IsoMetaChunk", methodName = "removeZone", strictMatch = true)
    @Uses({"metaZoneShare"})
    public static class Remove {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Zone zone) { return remove(self, zone); }
    }

    @Patch(className = "zombie.iso.IsoMetaChunk", methodName = "clearZones", strictMatch = true)
    @Uses({"metaZoneShare"})
    public static class Clear {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return clear(self); }
    }
}
