package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

/** G7c/G7d: pool caps by hardware tier, wall texture growth, wall array layers. Held: -Dpzbutter.vp.poolCaps=true / -Dpzbutter.vp.wallGrowth=true. Thread: game. */
public final class VpPoolCaps {
    private VpPoolCaps() {}

    public static final AddonGate gate = Addons.vpGap("poolCaps");
    public static final AddonGate wallGate = Addons.vpGap("wallGrowth");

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

    /** ZF 13.2: while the host is short of memory (HostMemGovernor TIGHT or CRITICAL) the CPU pool's cap loses a quarter, down to 64 MiB, and comes back when it recovers. */
    static int trimmed(int mib, boolean trim) { return trim && mib > 64 ? Math.max(64, mib - mib / 4) : mib; }

    private static volatile boolean trim, retrim, listening;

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
    private static Class<?> poolClass;
    private static VarHandle limitVH, raisedVH, nameVH, allVH, wallsVH;
    private static MethodHandle cap, used, chosen;
    private static Object walls, cpuPool;
    private static Object[] allPools;
    private static long[] savedLimit, savedRaised;
    private static boolean applied;
    private static int tick;

    public static synchronized void bind() throws ReflectiveOperationException {
        if (bound) return;
        poolClass = AddonGate.cls("viewpoint.platform.Pool");
        var pub = MethodHandles.publicLookup();
        limitVH = AddonGate.field(poolClass, "limit", long.class);
        raisedVH = AddonGate.field(poolClass, "raised", long.class);
        nameVH = AddonGate.field(poolClass, "name", String.class);
        allVH = AddonGate.staticField(poolClass, "ALL", poolClass.arrayType());
        wallsVH = AddonGate.staticField(poolClass, "WALLS", poolClass);
        cap = pub.unreflect(poolClass.getMethod("cap")).asType(MethodType.methodType(long.class, Object.class));
        used = pub.unreflect(poolClass.getMethod("used")).asType(MethodType.methodType(long.class, Object.class));
        chosen = pub.unreflect(poolClass.getMethod("chosen")).asType(MethodType.methodType(long.class, Object.class));
        walls = wallsVH.get();
        allPools = (Object[]) allVH.get();
        if (allPools != null) {
            for (Object p : allPools) if ("CPU".equals(keyOf(p))) { cpuPool = p; break; }
        }
        bound = true;
        // the core GC watches for pool shrink (texMipsGpu's MemoryCare); off with the optimizer, silent without the core
        try {
            Class<?> mc = AddonGate.cls("pzbutter.MemoryCare");
            var vh = pub.findStaticVarHandle(mc, "viewpointPoolBytes", java.util.function.LongSupplier.class);
            vh.set((java.util.function.LongSupplier) VpPoolCaps::poolBytes);
        } catch (Throwable ignored) { }
    }

    static void ensureBound() throws ReflectiveOperationException { if (!bound) bind(); }

    static Object[] all() {
        Object[] p = allPools;
        if (p != null) return p;
        try { return (Object[]) allVH.get(); }
        catch (Throwable t) { return new Object[0]; }
    }

    static long limitOf(Object p) { try { return (long) limitVH.get(p); } catch (Throwable t) { return -1; } }
    static long raisedOf(Object p) { try { return (long) raisedVH.get(p); } catch (Throwable t) { return -1; } }
    static long capOf(Object p) { try { return (long) cap.invokeExact((Object) p); } catch (Throwable t) { return -1; } }
    static String keyOf(Object p) { try { return (String) nameVH.get(p); } catch (Throwable t) { return ""; } }

    public static synchronized void apply() {
        if (!gate.on) return;
        try {
            ensureBound();
            Object[] pools = all();
            if (!applied) {
                savedLimit = new long[pools.length];
                savedRaised = new long[pools.length];
                for (int i = 0; i < pools.length; i++) {
                    savedLimit[i] = (long) limitVH.get(pools[i]);
                    savedRaised[i] = (long) raisedVH.get(pools[i]);
                }
            }
            int ram = VpTiers.ram(), vram = VpTiers.vram();
            for (int i = 0; i < pools.length; i++) {
                String key = keyOf(pools[i]);
                int mib = capMib(key, ram, vram);
                if (mib == 0) continue;
                if ("CPU".equals(key)) mib = trimmed(mib, trim);
                set(pools[i], (long) mib << 20);
            }
            applied = true;
        }
        catch (ReflectiveOperationException e) { gate.off("cannot bind: " + e); }
        catch (Throwable t) { gate.fail(t); }
    }

    private static void set(Object p, long target) throws Throwable {
        limitVH.set(p, target);
        raisedVH.set(p, Math.max(0, target - (long) chosen.invokeExact((Object) p)));
    }

    private static synchronized void retrimCpu() throws Throwable {
        Object cpu = cpuPool;
        if (cpu == null) return;
        int mib = capMib("CPU", VpTiers.ram(), VpTiers.vram());
        if (mib != 0) set(cpu, (long) trimmed(mib, trim) << 20);
    }

    public static synchronized void reset() {
        try {
            if (savedLimit == null) return;
            Object[] pools = all();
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
            if (!listening) { listening = true; HostMemGovernor.addListener(l -> { boolean t = l != HostMemGovernor.Level.NORMAL; if (t != trim) { trim = t; retrim = true; } }); }
            if (!applied) apply();
            else if (retrim) { retrim = false; retrimCpu(); }
            if (!wallGate.on || (tick & 63) != 0) return;
            boolean pressure = VpTiers.Vram.pressure(System.currentTimeMillis());
            long capMib = capOf(walls) >> 20, usedMib = (long) used.invokeExact((Object) walls) >> 20;
            long next = wallStepMib(capMib, usedMib, VpTiers.vram(), pressure);
            if (next != capMib) set(walls, next << 20);
        }
        catch (ReflectiveOperationException e) { gate.off("cannot bind: " + e); }
        catch (Throwable t) { gate.fail(t); }
    }

    /** WallArray.most() @OnExit: never below what the wall cap can hold. */
    public static int onMost(int ret) {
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
        for (Object p : all()) {
            try { total += (long) used.invokeExact((Object) p); }
            catch (Throwable ignored) { }
        }
        return total;
    }
}
