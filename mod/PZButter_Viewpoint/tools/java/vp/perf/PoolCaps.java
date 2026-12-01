package vp.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

import viewpoint.platform.Pool;

/** G7c/G7d: pool caps by hardware tier, wall texture growth, wall array layers. Held: -Dpzbutter.vp.poolCaps=true / -Dpzbutter.vp.wallGrowth=true. Thread: game. */
public final class PoolCaps {
    private PoolCaps() {}

    public static final Gate gate = Gate.gap("poolCaps");
    static final Gate wallGate = Gate.gap("wallGrowth");

    private static final int[] PACKS = {192, 320, 512, 768, 1024};
    private static final int[] WALLS = {64, 112, 160, 224, 256};
    private static final int[] WALLS_MAX = {192, 224, 224, 256, 256};
    private static final int[] SHELL = {96, 128, 256, 0, 0};
    private static final int[] FLOORS = {64, 96, 160, 0, 0};
    private static final int[] SMALL = {96, 128, 192, 0, 0};
    private static final int[] CPU = {96, 152, 208, 264, 320};
    private static final int[] FAR = {64, 96, 128, 160, 192};
    private static final int[] TEXPACK = {96, 136, 176, 216, 256};

    static int capMib(String pool, int ramTier, int vramTier) {
        switch (pool) {
            case "PACKS": return PACKS[tier(vramTier)];
            case "WALLS": {
                int base = WALLS[tier(vramTier)];
                return ramTier >= 3 && vramTier >= 2 ? (vramTier == 2 ? 224 : 256) : base;
            }
            case "SHELL": return SHELL[tier(ramTier)];
            case "FLOORS": return FLOORS[tier(ramTier)];
            case "CORPSES": case "MODEL_MESHES": return SMALL[tier(ramTier)];
            case "CPU": return CPU[tier(ramTier)];
            case "FAR": case "RELIEF": return FAR[tier(ramTier)];
            case "TEXTURE_PACKS": return TEXPACK[tier(ramTier)];
            default: return 0;
        }
    }

    static int tier(int t) { return Math.max(0, Math.min(4, t)); }

    static long wallStepMib(long cap, long used, int vramTier, boolean pressure) {
        long max = WALLS_MAX[tier(vramTier)];
        if (pressure || cap >= max) return cap;
        return used * 100 >= cap * 85 ? Math.min(cap + 32, max) : cap;
    }

    static int mostLayers(int viewpointMost, Integer setting, long wallCapBytes) {
        int wanted = setting == null ? 2048 : setting;
        return Math.max(viewpointMost, Math.min(wanted, Math.max(256, (int) Math.min(Integer.MAX_VALUE, wallCapBytes / 76384))));
    }

    private static boolean bound;
    private static VarHandle limitVH, raisedVH, nameVH, allVH, wallsVH;
    private static MethodHandle cap, used, chosen;
    private static Pool walls;
    private static long[] savedLimit, savedRaised;
    private static boolean applied;
    private static int tick;

    public static synchronized void bind() throws ReflectiveOperationException {
        if (bound) return;
        var lk = MethodHandles.lookup();
        var pub = MethodHandles.publicLookup();
        limitVH = Gate.field(Pool.class, "limit", long.class);
        raisedVH = Gate.field(Pool.class, "raised", long.class);
        nameVH = Gate.field(Pool.class, "name", String.class);
        allVH = Gate.staticField(Pool.class, "ALL", Pool[].class);
        wallsVH = Gate.staticField(Pool.class, "WALLS", Pool.class);
        cap = pub.unreflect(Pool.class.getMethod("cap")).asType(MethodType.methodType(long.class, Object.class));
        used = pub.unreflect(Pool.class.getMethod("used")).asType(MethodType.methodType(long.class, Object.class));
        chosen = pub.unreflect(Pool.class.getMethod("chosen")).asType(MethodType.methodType(long.class, Object.class));
        walls = (Pool) wallsVH.get(null);
        bound = true;
    }

    static void ensureBound() throws ReflectiveOperationException { if (!bound) bind(); }

    static Pool[] all() {
        try { return (Pool[]) allVH.get(null); }
        catch (Throwable t) { return new Pool[0]; }
    }

    static long limitOf(Pool p) { try { return (long) limitVH.get(p); } catch (Throwable t) { return -1; } }
    static long raisedOf(Pool p) { try { return (long) raisedVH.get(p); } catch (Throwable t) { return -1; } }
    static long capOf(Pool p) { try { return (long) cap.invokeExact((Object) p); } catch (Throwable t) { return -1; } }
    static String keyOf(Pool p) { try { return (String) nameVH.get(p); } catch (Throwable t) { return ""; } }

    public static synchronized void apply() {
        if (!gate.on) return;
        try {
            ensureBound();
            Pool[] pools = all();
            if (!applied) {
                savedLimit = new long[pools.length];
                savedRaised = new long[pools.length];
                for (int i = 0; i < pools.length; i++) {
                    savedLimit[i] = (long) limitVH.get(pools[i]);
                    savedRaised[i] = (long) raisedVH.get(pools[i]);
                }
            }
            int ram = Tiers.ram(), vram = Tiers.vram();
            for (int i = 0; i < pools.length; i++) {
                int mib = capMib(keyOf(pools[i]), ram, vram);
                if (mib == 0) continue;
                set(pools[i], mib << 20);
            }
            applied = true;
        }
        catch (ReflectiveOperationException e) { gate.off("cannot bind: " + e); }
        catch (Throwable t) { gate.fail(t); }
    }

    private static void set(Pool p, long target) throws Throwable {
        limitVH.set(p, target);
        raisedVH.set(p, Math.max(0, target - (long) chosen.invokeExact((Object) p)));
    }

    public static synchronized void reset() {
        try {
            if (savedLimit == null) return;
            Pool[] pools = all();
            for (int i = 0; i < pools.length && i < savedLimit.length; i++) {
                limitVH.set(pools[i], savedLimit[i]);
                raisedVH.set(pools[i], savedRaised[i]);
            }
        }
        catch (Throwable ignored) { }
        savedLimit = null;
        savedRaised = null;
        applied = false;
    }

    /** G7d: wall growth, every 64th call of LuaTimes.frame (game thread), plus the pool-caps apply latch. */
    public static void onTick() {
        if (!gate.on) { if (applied) reset(); return; }
        try {
            ensureBound();
            tick++;
            if (!applied) apply();
            if (!wallGate.on || tick % 64 != 0) return;
            boolean pressure = Vram.pressure(System.currentTimeMillis());
            long capMib = capOf(walls) >> 20, usedMib = (long) used.invokeExact((Object) walls) >> 20;
            long next = wallStepMib(capMib, usedMib, Tiers.vram(), pressure);
            if (next != capMib) set(walls, next << 20);
        }
        catch (ReflectiveOperationException e) { gate.off("cannot bind: " + e); }
        catch (Throwable t) { gate.fail(t); }
    }

    /** WallArray.most() @OnExit: never below what the wall cap can hold. */
    static int onMost(int ret) {
        if (!wallGate.on) return ret;
        try {
            ensureBound();
            return mostLayers(ret, null, capOf(walls));
        }
        catch (ReflectiveOperationException e) { wallGate.off("cannot bind: " + e); return ret; }
        catch (Throwable t) { wallGate.fail(t); return ret; }
    }

    /** Σ used() over every pool; Task 26's MemoryCare reads it. */
    public static long poolBytes() {
        long total = 0;
        for (Pool p : all()) {
            try { total += (long) used.invokeExact((Object) p); }
            catch (Throwable ignored) { }
        }
        return total;
    }
}
