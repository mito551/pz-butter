package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import zombie.inventory.ItemContainer;

/**
 * carryWeightShare: the heavy load moodle and the body temperature each add up everything a player carries, bags included, on every update.
 * Those two now share one sum, made again after a fifth of a second and at once when an item comes or goes. Whether something still fits
 * into a container is always worked out fresh by the game.
 */
@On(Threads.Kind.ANY)
public final class CarryWeight {
    private CarryWeight() {}

    public static final Guard guard = Guard.auto("carryWeightShare");
    static final String MOODLE = "zombie/characters/Moodles/Moodle", WARMTH = "zombie/characters/BodyDamage/Thermoregulator";
    static final long KEEP_NS = 200_000_000L;

    record Sum(java.lang.ref.WeakReference<ItemContainer> of, int items, long at, float weight) {}

    /** Parallel arrays avoid allocating a Sum record and a new WeakReference on every 200 ms refresh. */
    @SuppressWarnings("unchecked")
    private static final java.lang.ref.WeakReference<ItemContainer>[] REFS = new java.lang.ref.WeakReference[64];
    private static final int[] ITEMS = new int[64];
    private static final long[] AT = new long[64];
    private static final float[] WEIGHT = new float[64];

    static boolean fresh(Sum s, Object container, int items, long now) { return s != null && s.items == items && now - s.at < KEEP_NS && s.of.refersTo((ItemContainer) container); }

    /** In place of getCapacityWeight(). Public: the rewritten classes call it. */
    public static float of(ItemContainer c) {
        if (!guard.on) return c.getCapacityWeight();
        int slot = System.identityHashCode(c) & (REFS.length - 1), items = c.getItems().size();
        long now = FrameClock.frameStartNs;
        if (now == 0L) now = System.nanoTime();
        java.lang.ref.WeakReference<ItemContainer> ref = REFS[slot];
        if (ref != null && ref.refersTo(c)) {
            if (ITEMS[slot] == items && now - AT[slot] < KEEP_NS) return WEIGHT[slot];
            float w = c.getCapacityWeight();
            ITEMS[slot] = items;
            AT[slot] = now;
            WEIGHT[slot] = w;
            return w;
        }
        float w = c.getCapacityWeight();
        REFS[slot] = new java.lang.ref.WeakReference<>(c);
        ITEMS[slot] = items;
        AT[slot] = now;
        WEIGHT[slot] = w;
        return w;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader, String cls) {
        return Edit.in(classFile, loader, cls, null, Edit.at(1, Edit.call("zombie/inventory/ItemContainer", "getCapacityWeight", null),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.CarryWeight"), "of", MethodTypeDesc.ofDescriptor("(Lzombie/inventory/ItemContainer;)F"))));
    }
}
