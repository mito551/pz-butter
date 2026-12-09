package pzbutter;

/**
 * C-205b: vpp.Props.kind(IsoSprite or IsoObject) and vpp.Rides.kindOf(IsoSprite) answers, reused by sprite identity. The target already caches
 * by sprite name in a map, so this saves the name hash and compare on each call (about 1 % of the main thread's samples when the engine runs).
 * A direct-mapped table of immutable entries: a racing writer can only overwrite a slot, never publish a half-built one.
 */
public final class VppKindMemo {
    public static final AddonGate gate = new AddonGate(VppGateConfig.CFG, "kindMemo");
    public static final AddonCheck check = new AddonCheck(gate, 5000);
    /** Answer of a miss (a null kind is a real answer). */
    public static final Object MISS = new Object();
    public static final int RIDE_MISS = Integer.MIN_VALUE;

    private static final int SLOTS = 2048;   // power of two
    private static final class E {
        final Object sprite; final String name; final Object kind; final int ride;
        E(Object sprite, String name, Object kind, int ride) { this.sprite = sprite; this.name = name; this.kind = kind; this.ride = ride; }
    }
    private static final E[] kinds = new E[SLOTS], rides = new E[SLOTS];

    private static int slot(Object sprite) { return System.identityHashCode(sprite) & (SLOTS - 1); }

    /** The remembered kind for this sprite while its name is still the one the answer was made for; MISS otherwise. */
    public static Object kind(Object sprite, String name) {
        E e = kinds[slot(sprite)];
        return e != null && e.sprite == sprite && e.name == name ? e.kind : MISS;
    }

    public static void putKind(Object sprite, String name, Object kind) { kinds[slot(sprite)] = new E(sprite, name, kind, 0); }

    public static int ride(Object sprite, String name) {
        E e = rides[slot(sprite)];
        return e != null && e.sprite == sprite && e.name == name ? e.ride : RIDE_MISS;
    }

    public static void putRide(Object sprite, String name, int ride) { rides[slot(sprite)] = new E(sprite, name, null, ride); }

    static void clear() { java.util.Arrays.fill(kinds, null); java.util.Arrays.fill(rides, null); }

    private VppKindMemo() {}
}
