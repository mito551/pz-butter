package pzbutter;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;

/**
 * Viewpoint culls animals itself and flips setSceneCulled at a frustum edge every frame, which tears down and rebuilds the animal's GPU model each time
  * (ViewpointGpuFix 3.4.3). ModelCull.cullAnimals calls setSceneCulled for every animal every frame (checked 0.1.7), so a dropped cull is asked again next frame. Held (-Dpzbutter.vp.animalCullHold=true): a cull request that comes within HOLD_MS of the animal's last un-cull is dropped, so
 * the animal stays visible a moment longer; an un-cull always passes at once. Exact class IsoAnimal only.
 */
public final class VpAnimalHold {
    private VpAnimalHold() {}

    public static final AddonGate gate = AddonGate.held(VpGateConfig.CFG, "animalCullHold");
    static final long HOLD_MS = 2000;
    public static volatile LongSupplier clock = System::nanoTime;

    private static final Map<Object, Long> UNCULLED = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** True when the cull request must be dropped (the original is skipped). */
    public static boolean skip(Object animal, boolean culled) {
        if (!gate.on || animal == null) return false;
        long now = clock.getAsLong();
        if (!culled) {
            UNCULLED.put(animal, now);
            return false;
        }
        Long at = UNCULLED.get(animal);
        return at != null && (now - at) / 1_000_000 < HOLD_MS;
    }

    public static boolean enabled() { return gate.on; }
    public static void forceOn() { gate.on = true; }
}
