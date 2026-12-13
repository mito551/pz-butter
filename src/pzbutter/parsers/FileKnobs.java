package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.function.LongSupplier;

public final class FileKnobs {
    private FileKnobs() {}

    public static final Guard guard = new Guard("filePipeline");

    public static int textureBufferMb;
    public static int fileThreads;
    public static int fileInflight;

    /** Package-private seam: default DirectBufferAllocator.getBytesAllocated, linked on first use. */
    static LongSupplier bytes = () -> zombie.core.utils.DirectBufferAllocator.getBytesAllocated();

    /** Package-private seam: default Thread::sleep. */
    @FunctionalInterface
    interface Sleeper { void sleep(long ms) throws InterruptedException; }
    static Sleeper sleeper = Thread::sleep;

    /** Package-private seam: default System::nanoTime (liveBytes cache window). */
    static LongSupplier nanos = System::nanoTime;

    /** True from GameLoadingState.enter to its exit: the raised limits act only during the world load (in play they stay stock). */
    static volatile boolean inLoad;
    private static boolean poolPrinted;

    /** Dynamic cap override from HostMemGovernor when host MemAvailable is tight (0 = no override). */
    static volatile int dynamicCapMb;

    static void setDynamicCapMb(int mb) { dynamicCapMb = Math.max(0, mb); }

    private static long totalPhysicalRamBytes() {
        try {
            var os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) return sun.getTotalMemorySize();
        } catch (Throwable ignored) {}
        return 32L << 30;
    }

    /** Parses the keys (-1 = auto). Nothing changes until the world load starts. */
    static void init() {
        guard.on = false;
        textureBufferMb = 0;
        dynamicCapMb = 0;
        fileThreads = 0;
        fileInflight = 0;
        try {
            if (Settings.enabled) {
                int cores = Runtime.getRuntime().availableProcessors();
                // a key forced off by modCompat answers stock (Settings.num would give the call-site default)
                int tb = Settings.forced("textureBufferMb") ? 0 : Settings.num("textureBufferMb");
                fileThreads = resolveThreads(Settings.num("fileThreads"), cores);
                textureBufferMb = resolveBuffer(tb, Runtime.getRuntime().maxMemory(), totalPhysicalRamBytes());
                fileInflight = resolveInflight(Settings.num("fileInflight"), cores);
            }
            guard.on = textureBufferMb > 0 || fileThreads > 0 || fileInflight > 0;
            if (guard.on) Log.say("filePipeline (world load only): buffer " + (textureBufferMb > 0 ? textureBufferMb + " MB" : "stock")
                + ", in flight " + (fileInflight > 0 ? fileInflight + (FastTransform.active("fileInflight") ? "" : " (rewrite off: " + FastTransform.reason("fileInflight") + ")") : "stock")
                + ", pool " + (fileThreads > 0 ? fileThreads : "stock"));
        } catch (Throwable t) { guard.fail(t); textureBufferMb = 0; fileThreads = 0; fileInflight = 0; guard.on = false; }
    }

    /**
     * -1 (auto): threads = Lugli's pool rule (##pool), in flight = 64 where the pool widens, buffer = Lugli's budget rule
     * (##budget, independent of the pool). 0: stock. Other values: as set.
     */
    static int resolveThreads(int raw, int cores) { return raw < 0 ? autoThreads(cores) : raw; }
    static int resolveInflight(int raw, int cores) { int v = raw < 0 ? (autoThreads(cores) > 0 ? 256 : 0) : raw; return v <= 0 ? 0 : Math.max(4, v); }

    /**
     * -1 (auto): Lugli's measured rule (heap/4 under a 4 GB heap, else heap/2; 64 MB..2048 MB), capped to 512 MB on hosts
     * with <= 16 GiB physical RAM (C-286: 2048 MB of off-heap decoded textures + 5.5 GiB heap + Proton causes swap thrashing).
     */
    static int resolveBuffer(int raw, long maxHeapBytes) {
        return resolveBuffer(raw, maxHeapBytes, 32L << 30);
    }

    static int resolveBuffer(int raw, long maxHeapBytes, long totalRamBytes) {
        if (raw == 0) return 0;   // 0 = stock: not floored to the 64 MB minimum (forced off answers stock)
        long autoCap = totalRamBytes > 0 && totalRamBytes <= (17L << 30) ? (512L << 20) : (2048L << 20);
        long b = raw < 0 ? Math.min(maxHeapBytes < 4L << 30 ? maxHeapBytes / 4 : maxHeapBytes / 2, autoCap) : (long) raw << 20;
        if (b < 64L << 20) b = 64L << 20;
        return (int) Math.min(Integer.MAX_VALUE >> 1, b >> 20);
    }

    /** GameLoadingState.enter (game thread): the world load starts. */
    @Guarded(value = "guard", check = true)
    public static void onLoadEnter() {
        inLoad = true;
        if (fileThreads > 0) {
            String line = resize(zombie.GameWindow.fileSystem, fileThreads);
            if (line != null && !poolPrinted) { poolPrinted = true; Log.say("" + line); }
        }
    }

    /** GameLoadingState.exit: the world starts. The pool stays widened (Lugli: raise-only, never reverted). */
    public static void onLoadExit() {
        inLoad = false;
    }

    static final int BOOT_INFLIGHT = 128;
    /** True while the boot pump runs (bootPump): the pool and the cap are widest then. */
    static volatile boolean pumping;
    private static int widenedFrom;

    /** Widens the file pool to threads for the boot pump (never below what it has); 0 puts back what it had before. */
    static void bootPool(int threads) {
        Object fs = zombie.GameWindow.fileSystem;
        if (threads > 0) {
            int now = poolSize(fs);
            if (now > 0 && threads > now) {
                widenedFrom = now;
                String line = resize(fs, threads);
                if (line != null) Log.say("boot pump: " + line);
            }
        } else if (widenedFrom > 0) {
            resize(fs, widenedFrom);
            widenedFrom = 0;
        }
    }

    /** The in-flight cap read by the rewritten FileSystemImpl.updateAsyncTransactions (7, 288): stock 16 outside the boot pump and the world load. */
    public static int inflight() {
        if (pumping) return Math.max(BOOT_INFLIGHT, fileInflight);
        return inLoad && fileInflight > 0 ? fileInflight : 16;
    }

    /** fileThreads=-1 (auto): Lugli's measured rule — cores < 6 leaves the stock pool alone, else cores - 2 in [5, 12]. */
    static int autoThreads(int cores) {
        if (cores < 6) return 0;
        return Math.min(12, Math.max(5, cores - 2));
    }

    /** The cached live direct-buffer reading, for callers pacing background work (vehicleWarm). */
    public static long liveBytes() { return live(); }

    public static long bufferCapBytes() {
        int mb = textureBufferMb;
        int dyn = dynamicCapMb;
        if (dyn > 0 && (mb <= 0 || dyn < mb)) mb = dyn;
        return mb <= 0 ? 52428800L : (long) mb * 1024L * 1024L;
    }

    /** Live bytes read at most every 20 ms: getBytesAllocated takes the allocator's global monitor, which contends with render uploads. */
    static final long LIVE_MS = 20;
    private static long liveBytes;
    private static long liveAt;

    private static long live() {
        long now = nanos.getAsLong();
        if (now - liveAt > LIVE_MS * 1_000_000L) { liveBytes = bytes.getAsLong(); liveAt = now; }
        return liveBytes;
    }

    /** OnEnter (skipOn) of TextureIDAssetManager.waitFileTask: stock's loop (0-23) with the configured cap. */
    public static boolean onWaitFileTask() {
        if (!guard.on || textureBufferMb <= 0 || !inLoad) return false;
        try {
            if (DemandPrio.demandPending()) return true;   // a demand task is waiting for a slot: stand down
            long cap = bufferCapBytes();
            while (live() > cap) {
                try { sleeper.sleep(20); }
                catch (InterruptedException e) { }   // stock catches it and loops (19-20)
            }
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    private static VarHandle executorH;
    private static boolean bound;

    /** The file pool's thread count, or 0 when it cannot be read. */
    private static int poolSize(Object fs) {
        if (fs == null) return 0;
        try {
            var h = Game.field(zombie.fileSystem.FileSystemImpl.class, "executor", java.util.concurrent.ExecutorService.class);
            return h != null && h.get(fs) instanceof java.util.concurrent.ThreadPoolExecutor pool ? pool.getCorePoolSize() : 0;
        } catch (Throwable t) { guard.fail(t); return 0; }
    }

    /** Resizes fs's ThreadPoolExecutor to target threads; returns the log line, or null when nothing was done. */
    static String resize(Object fs, int target) {
        if (fs == null || target <= 0) return null;
        try {
            if (!bound) { executorH = Game.field(zombie.fileSystem.FileSystemImpl.class, "executor", java.util.concurrent.ExecutorService.class); bound = true; }
            if (executorH == null || !(fs instanceof zombie.fileSystem.FileSystemImpl)) return null;
            if (!(executorH.get(fs) instanceof java.util.concurrent.ThreadPoolExecutor pool)) return null;
            int stock = pool.getCorePoolSize();
            if (resizeOrder(stock, target)[0] == 0) { pool.setMaximumPoolSize(target); pool.setCorePoolSize(target); }
            else { pool.setCorePoolSize(target); pool.setMaximumPoolSize(target); }
            return "fileThreads: pool " + target + " (stock " + stock + ")";
        } catch (Throwable t) { guard.fail(t); return null; }
    }

    /** {0}: grow (set the maximum first), {1}: shrink or same (set the core first); never core > max in between. */
    public static int[] resizeOrder(int current, int target) {
        return new int[] { target > current ? 0 : 1 };
    }

    static void resetForTest() {
        guard.on = false;
        textureBufferMb = 0;
        dynamicCapMb = 0;
        fileThreads = 0;
        fileInflight = 0;
        inLoad = false;
        pumping = false;
        widenedFrom = 0;
        poolPrinted = false;
        bound = false;
        executorH = null;
        bytes = () -> zombie.core.utils.DirectBufferAllocator.getBytesAllocated();
        sleeper = Thread::sleep;
        nanos = System::nanoTime;
        liveBytes = 0;
        liveAt = 0;
    }
}