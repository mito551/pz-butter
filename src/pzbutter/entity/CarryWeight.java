package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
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

    public static final Guard guard = new Guard("carryWeightShare");
    static final String MOODLE = "zombie/characters/Moodles/Moodle", WARMTH = "zombie/characters/BodyDamage/Thermoregulator";
    static final long KEEP_NS = 200_000_000L;

    @Guarded("guard")
    static void init() { guard.arm(); }

    record Sum(java.lang.ref.WeakReference<ItemContainer> of, int items, long at, float weight) {}
    private static final Sum[] sums = new Sum[64];

    static boolean fresh(Sum s, Object container, int items, long now) { return s != null && s.items == items && now - s.at < KEEP_NS && s.of.refersTo((ItemContainer) container); }

    /** In place of getCapacityWeight(). Public: the rewritten classes call it. */
    public static float of(ItemContainer c) {
        if (!guard.on) return c.getCapacityWeight();
        int slot = System.identityHashCode(c) & sums.length - 1, items = c.getItems().size();
        long now = System.nanoTime();
        Sum s = sums[slot];
        if (fresh(s, c, items, now)) return s.weight;
        float w = c.getCapacityWeight();
        sums[slot] = new Sum(new java.lang.ref.WeakReference<>(c), items, now, w);
        return w;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(classFile, cls);
        if (m == null) return Miss.because("CarryWeight.rewrite: not " + cls);
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("getCapacityWeight") && i.owner().asInternalName().equals("zombie/inventory/ItemContainer")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.CarryWeight"), "of", MethodTypeDesc.ofDescriptor("(Lzombie/inventory/ItemContainer;)F"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, null, ct);
        return hits[0] == 1 ? out : Miss.because("CarryWeight.rewrite: expected 1 weight in " + cls + ", found " + hits[0]);
    }
}
