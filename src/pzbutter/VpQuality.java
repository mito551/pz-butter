package pzbutter;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.function.IntConsumer;

/**
 * Wires {@link VpKnobs} to the game. Held: OFF unless -Dpzbutter.vp.qualityKnobs=true. The tier comes from PZ Butter's qualityGovernor
 * (pzbutter.Quality.viewpointKnobs), so without PZ Butter or with that key off nothing moves. The commit guard (VPMC 5) is Windows only:
 * elsewhere the same reading means free RAM plus swap, which is not what it guards. It leaves out the spec's System.gc() (a long pause
 * on a machine already short of memory) and trims the pools on the game thread (the spec flags its worker-thread writes).
 */
public final class VpQuality {
    private VpQuality() {}

    public static final AddonGate gate = AddonGate.held(Addons.VP, "qualityKnobs");

    private static VpKnobs knobs;
    private static boolean windows;
    private static long nextCommitNs;

    /** Every Viewpoint frame on the game thread. */
    public static void frame() throws Throwable {
        if (!gate.on) return;
        if (knobs == null) bindKnobs();
        followGovernor();
        if (windows && System.nanoTime() >= nextCommitNs) {
            nextCommitNs = System.nanoTime() + 2_000_000_000L;
            if (java.lang.management.ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
                knobs.commit(os.getFreeSwapSpaceSize() >> 20);
        }
    }

    /** The knob set, usable without PZ Butter (G14 ladders read it for the throttle). */
    public static synchronized VpKnobs knobs() throws Throwable {
        if (knobs == null) bindKnobs();
        return knobs;
    }

    /** Wires the tier from PZ Butter's qualityGovernor; absent without PZ Butter (the caller turns the item off). */
    public static synchronized void followGovernor() throws Throwable {
        if (followed || knobs == null) return;
        followed = true;
        Class<?> quality = AddonGate.cls("pzbutter.Quality");
        VarHandle hook = MethodHandles.publicLookup().findStaticVarHandle(quality, "viewpointKnobs", IntConsumer.class);
        VpKnobs k = knobs;
        IntConsumer follow = t -> {
            try {
                if (gate.on) {
                    if (t == 0) k.restore(); else k.tier(t);
                    System.out.println("[PZ Butter Viewpoint] quality tier " + t + (t == 0 ? " (player's values restored)" : "") + ": " + k.bound() + " knobs bound");   // R-121: the run reads the tier changes here and the values in viewpoint-live.properties
                }
            }
            catch (Throwable e) { gate.fail(e); }
        };
        hook.setVolatile(follow);
    }

    private static void bindKnobs() throws Throwable {
        VpKnobs k = new VpKnobs(journalFile());
        for (VpKnobs.Spec s : VpKnobs.SPECS) {
            try {
                Class<?> c = AddonGate.cls(s.cls());
                Object setting = AddonGate.staticField(c, s.field(), AddonGate.cls("viewpoint.platform.LiveSettings$Number")).get();
                k.bind(s, new Live(setting));
            } catch (ReflectiveOperationException e) {
                System.out.println("[PZ Butter Viewpoint] quality knob " + s.cls() + "." + s.field() + " not found: " + e);
            }
        }
        windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
        if (windows) k.pools(pools());
        knobs = k;
        Runtime.getRuntime().addShutdownHook(new Thread(k::restore, "PZ Butter Viewpoint knob restore"));
        System.out.println("[PZ Butter Viewpoint] quality knobs bound: " + k.bound() + " of " + VpKnobs.SPECS.length);
    }

    private static boolean followed;

    private static VpKnobs.Trim[] pools() throws Throwable {
        Class<?> pool = AddonGate.cls("viewpoint.platform.Pool"), number = AddonGate.cls("viewpoint.platform.LiveSettings$Number");
        VarHandle chosen = AddonGate.field(pool, "chosen", number);
        MethodHandle used = MethodHandles.publicLookup().findVirtual(pool, "used", MethodType.methodType(long.class));
        MethodHandle limit = MethodHandles.publicLookup().findVirtual(pool, "limit", MethodType.methodType(void.class, long.class));
        VarHandle limitNow = AddonGate.field(pool, "limit", long.class);
        String[] names = {"SHELL", "NEAR_MESHES", "CPU", "FAR", "RELIEF"};
        VpKnobs.Trim[] out = new VpKnobs.Trim[names.length];
        for (int i = 0; i < names.length; i++) {
            Object p = AddonGate.staticField(pool, names[i], pool).get();
            out[i] = new VpKnobs.Trim(new Live((Object) chosen.get(p)), () -> {
                try { return (long) used.invoke(p); } catch (Throwable t) { throw new IllegalStateException(t); }
            }, v -> {
                try { limit.invoke(p, v); } catch (Throwable t) { throw new IllegalStateException(t); }
            }, () -> (long) limitNow.get(p));
        }
        return out;
    }

    /** One viewpoint.platform.LiveSettings$Number. */
    static final class Live implements VpKnobs.Num {
        private final Object setting;
        private final MethodHandle get, set;
        private final VarHandle min, max;

        Live(Object setting) throws ReflectiveOperationException {
            this.setting = setting;
            Class<?> c = setting.getClass();
            MethodHandles.Lookup in = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
            get = in.findVirtual(c, "get", MethodType.methodType(float.class));
            set = in.findVirtual(c, "set", MethodType.methodType(void.class, float.class));
            min = in.findVarHandle(c, "min", float.class);
            max = in.findVarHandle(c, "max", float.class);
        }

        @Override public float get() {
            try { return (float) get.invoke(setting); } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        @Override public void set(float v) {
            try { set.invoke(setting, v); } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        @Override public float min() { return (float) min.get(setting); }
        @Override public float max() { return (float) max.get(setting); }
    }

    /** Around LiveSettings.save: it writes every setting's current value. */
    public static void beforeSave() { if (knobs != null) knobs.beforeSave(); }
    public static void afterSave() { if (knobs != null) knobs.afterSave(); }

    private static File journalFile() {
        String dir;
        try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); }
        catch (Throwable t) { dir = System.getProperty("user.home") + File.separator + "Zomboid"; }
        return new File(new File(dir, "pzbutter"), "vp-quality-baseline.properties");
    }
}
