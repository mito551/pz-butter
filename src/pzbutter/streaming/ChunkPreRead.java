package pzbutter;

import java.io.File;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;

/**
 * chunkPreRead: velocity-extrapolated forward-cone chunk pre-reader for driving (>20 km/h).
 * Predicts upcoming (wx, wy) chunks 2-4 s ahead of a moving vehicle, reads raw chunk .bin bytes asynchronously
 * on a 2-thread daemon pool into a bounded 32 MiB cache, and serves IsoChunk.SafeRead from RAM in <50 us.
 * IsoChunk.SafeWrite invalidates modified coordinates immediately so stale bytes are never served.
 */
public final class ChunkPreRead {
    private ChunkPreRead() {}

    static final String ISO_CHUNK = "zombie/iso/IsoChunk";
    static final String SERVER_LOADER = "zombie/network/ServerChunkLoader";
    static final Guard guard = new Guard("chunkPreRead");
    static final Guard serverGuard = Guard.auto("serverParallelChunkLoad");

    static final long MAX_CACHE_BYTES = 32L << 20;
    static final long PREDICT_INTERVAL_NS = 100_000_000L;   // 100 ms
    static final float MIN_SPEED_TILES_PER_SEC = 5.5f;      // ~20 km/h
    static final int MAX_INFLIGHT = 24;
    static final int MAX_SERVER_INFLIGHT = 64;

    private static final ConcurrentHashMap<Long, byte[]> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> INFLIGHT = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Integer> ACTIVE_WRITES = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedDeque<Long> ORDER = new ConcurrentLinkedDeque<>();
    private static final AtomicLong CACHED_BYTES = new AtomicLong();
    private static final AtomicLong WRITE_GEN = new AtomicLong();

    private static volatile ExecutorService pool;
    private static long lastPredictNs;
    private static float lastX, lastY;
    private static long lastPosNs;

    static long hits, misses, prefetched;

    static {
        WorldExit.join("chunkPreRead", ChunkPreRead::clear).holds(ChunkPreRead::cacheCount);
    }

    static int cacheCount() { return CACHE.size(); }

    static void init() {
        guard.arm();
        clear();
        lastPredictNs = 0L;
        lastPosNs = 0L;
    }

    static long key(int wx, int wy) { return ((long) wx << 32) | (wy & 0xFFFFFFFFL); }

    /**
     * Pure forward-cone predictor: returns distinct (wx, wy) chunk coordinates packed via {@link #key}
     * covering 1.5s..4.0s ahead along velocity (vx, vy) in tiles/sec with a +-1 chunk lateral width.
     */
    static List<Long> predictCone(float px, float py, float vx, float vy) {
        float speed = (float) Math.hypot(vx, vy);
        if (speed < MIN_SPEED_TILES_PER_SEC) return List.of();
        float nx = vx / speed, ny = vy / speed;
        float perpX = -ny, perpY = nx;
        List<Long> out = new ArrayList<>(18);
        // Step every 8 tiles (1 chunk) from 1.5s to 4.0s ahead, clamped to 4..12 chunks reach.
        float maxDist = Math.min(96f, Math.max(32f, speed * 4.0f));
        float minDist = Math.min(maxDist, Math.max(16f, speed * 1.5f));
        for (float d = minDist; d <= maxDist; d += 8f) {
            float cx = px + nx * d;
            float cy = py + ny * d;
            for (int lat = -1; lat <= 1; lat++) {
                int wx = (int) Math.floor((cx + perpX * (lat * 8f)) / 8.0);
                int wy = (int) Math.floor((cy + perpY * (lat * 8f)) / 8.0);
                long k = key(wx, wy);
                if (!out.contains(k)) out.add(k);
            }
        }
        return out;
    }

    static void put(int wx, int wy, byte[] data) {
        if (data == null || data.length == 0 || data.length > MAX_CACHE_BYTES / 4) return;
        long k = key(wx, wy);
        byte[] prev = CACHE.put(k, data);
        if (prev != null) CACHED_BYTES.addAndGet(data.length - prev.length);
        else {
            CACHED_BYTES.addAndGet(data.length);
            ORDER.addLast(k);
        }
        evictToLimit();
    }

    private static void evictToLimit() {
        while (CACHED_BYTES.get() > MAX_CACHE_BYTES) {
            Long old = ORDER.pollFirst();
            if (old == null) break;
            byte[] removed = CACHE.remove(old);
            if (removed != null) CACHED_BYTES.addAndGet(-removed.length);
        }
    }

    /** Called at IsoChunk.SafeWrite entry so updated chunks are never served stale. */
    public static void invalidate(int wx, int wy) {
        long k = key(wx, wy);
        byte[] removed = CACHE.remove(k);
        if (removed != null) CACHED_BYTES.addAndGet(-removed.length);
    }

    /** Called in {@code IsoChunk.SafeWrite} right after acquiring the write lock: blocks concurrent pre-reads and invalidates cache. */
    public static void writeBegin(int wx, int wy) {
        long k = key(wx, wy);
        WRITE_GEN.incrementAndGet();
        ACTIVE_WRITES.merge(k, 1, Integer::sum);
        invalidate(wx, wy);
    }

    /** Called in {@code IsoChunk.SafeWrite} right after releasing the write lock: invalidates any racing read and clears active flag. */
    public static void writeEnd(int wx, int wy) {
        long k = key(wx, wy);
        invalidate(wx, wy);
        WRITE_GEN.incrementAndGet();
        ACTIVE_WRITES.computeIfPresent(k, (_, v) -> v <= 1 ? null : v - 1);
    }

    static long writeGen() { return WRITE_GEN.get(); }

    /** Validates B42 chunk file header (length + CRC32) so a truncated/half-written file can never enter the pre-read cache. */
    static boolean validChunkBytes(byte[] data) {
        if (data == null || data.length < 17) return false;
        ByteBuffer bb = ByteBuffer.wrap(data);
        if (bb.getInt(5) != data.length) return false;
        long expectedCrc = bb.getLong(9);
        CRC32 crc = new CRC32();
        crc.update(data, 17, data.length - 17);
        return crc.getValue() == expectedCrc;
    }

    /** Stores pre-read bytes only if no SafeWrite overlapped the read (linearizable against concurrent writeBegin/writeEnd). */
    static boolean putIfFresh(int wx, int wy, long startGen, byte[] data) {
        long k = key(wx, wy);
        if (ACTIVE_WRITES.containsKey(k) || WRITE_GEN.get() != startGen) return false;
        put(wx, wy, data);
        if (ACTIVE_WRITES.containsKey(k) || WRITE_GEN.get() != startGen) {
            invalidate(wx, wy);
            return false;
        }
        return true;
    }

    /**
     * Called at IsoChunk.SafeRead(int, int, ByteBuffer) entry (shared by client {@code chunkPreRead} and server
     * {@code serverParallelChunkLoad}). On cache hit, copies bytes into bb (allocating a larger heap ByteBuffer if
     * needed), sets limit, and returns it.
     */
    public static ByteBuffer tryRead(int wx, int wy, ByteBuffer bb) {
        if (!guard.on && !serverGuard.on) return null;
        try {
            long k = key(wx, wy);
            byte[] data = CACHE.remove(k);
            if (data == null) { misses++; return null; }
            CACHED_BYTES.addAndGet(-data.length);
            hits++;
            ByteBuffer out = (bb != null && bb.hasArray() && bb.capacity() >= data.length)
                ? bb
                : ByteBuffer.allocate(Math.max(data.length, 65536));
            out.clear();
            out.put(data, 0, data.length);
            out.position(0);
            out.limit(data.length);
            return out;
        } catch (Throwable t) {
            if (guard.on) guard.fail(t);
            if (serverGuard.on) serverGuard.fail(t);
            return null;
        }
    }

    /** Pure server-cell prefetch planner: submits up to {@code maxInflight} valid uncached chunks of an 8x8 cell. */
    static int enqueueCellCoords(int cellWx, int cellWy, int maxInflight,
            java.util.function.BiPredicate<Integer, Integer> valid,
            java.util.function.BiConsumer<Integer, Integer> submit) {
        int submitted = 0;
        int baseX = cellWx * 8, baseY = cellWy * 8;
        for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
                if (INFLIGHT.size() >= maxInflight) return submitted;
                int wx = baseX + x, wy = baseY + y;
                if (!valid.test(wx, wy)) continue;
                long k = key(wx, wy);
                if (CACHE.containsKey(k)) continue;
                if (INFLIGHT.putIfAbsent(k, Boolean.TRUE) != null) continue;
                submit.accept(wx, wy);
                submitted++;
            }
        }
        return submitted;
    }

    /**
     * Called at entry of {@code ServerChunkLoader.addJob(ServerCell)} ({@code serverParallelChunkLoad}).
     * Pre-reads raw .bin chunk files for the 8x8 cell in parallel on {@link #ioPool()} so {@code LoaderThread} hits
     * RAM in {@code IsoChunk.SafeRead} while keeping {@code IsoGridSquare.loadGridSquareCache} and
     * {@code IsoChunk.sliceBufferLoad} strictly single-threaded.
     */
    public static void prefetchCell(zombie.network.ServerMap.ServerCell cell) {
        if (!serverGuard.on || cell == null || cell.cancelLoading) return;
        try {
            var world = zombie.iso.IsoWorld.instance;
            var meta = world != null ? world.metaGrid : null;
            enqueueCellCoords(cell.wx, cell.wy, MAX_SERVER_INFLIGHT,
                (wx, wy) -> meta == null || meta.isValidChunk(wx, wy),
                (wx, wy) -> {
                    long k = key(wx, wy);
                    ioPool().execute(() -> readAsync(wx, wy, k));
                });
        } catch (Throwable t) {
            serverGuard.fail(t);
        }
    }

    private static ExecutorService ioPool() {
        ExecutorService p = pool;
        if (p != null) return p;
        synchronized (ChunkPreRead.class) {
            p = pool;
            if (p == null) {
                int threads = Math.min(4, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
                p = Executors.newFixedThreadPool(threads, r -> {
                    Thread t = new Thread(r, "PZButter-ChunkPreRead");
                    t.setDaemon(true);
                    t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
                    return t;
                });
                pool = p;
            }
            return p;
        }
    }

    /** Called from FrameClock on game thread; throttled to 100 ms and active only while driving >20 km/h. */
    static void tick(long nowNs) {
        if (!guard.on || Side.server() || Side.mpClient()) return;
        if (lastPredictNs != 0L && nowNs - lastPredictNs < PREDICT_INTERVAL_NS) return;
        lastPredictNs = nowNs;
        try {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null || p.getVehicle() == null) { lastPosNs = 0L; return; }
            float x = p.getX(), y = p.getY();
            if (lastPosNs == 0L || nowNs - lastPosNs > 1_000_000_000L) {
                lastX = x; lastY = y; lastPosNs = nowNs;
                return;
            }
            float dt = (nowNs - lastPosNs) / 1e9f;
            if (dt < 0.05f) return;
            float vx = (x - lastX) / dt, vy = (y - lastY) / dt;
            lastX = x; lastY = y; lastPosNs = nowNs;
            List<Long> coords = predictCone(x, y, vx, vy);
            if (coords.isEmpty()) return;
            var cell = zombie.iso.IsoWorld.instance != null ? zombie.iso.IsoWorld.instance.currentCell : null;
            var cm = cell != null ? cell.getChunkMap(0) : null;
            for (long k : coords) {
                if (INFLIGHT.size() >= MAX_INFLIGHT) break;
                if (CACHE.containsKey(k)) continue;
                int wx = (int) (k >> 32), wy = (int) k;
                if (cm != null && cm.getChunk(wx - cm.getWorldXMin(), wy - cm.getWorldYMin()) != null) continue;
                if (INFLIGHT.putIfAbsent(k, Boolean.TRUE) != null) continue;
                ioPool().execute(() -> readAsync(wx, wy, k));
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    private static void readAsync(int wx, int wy, long k) {
        try {
            if (ACTIVE_WRITES.containsKey(k)) return;
            long startGen = WRITE_GEN.get();
            File f = zombie.ChunkMapFilenames.instance.getFilename(wx, wy);
            if (f == null) {
                f = zombie.ZomboidFileSystem.instance.getFileInCurrentSave(wx + File.separator + wy + ".bin");
            }
            if (f != null && f.isFile() && f.length() >= 17 && f.length() <= MAX_CACHE_BYTES / 4) {
                byte[] bytes = Files.readAllBytes(f.toPath());
                if (validChunkBytes(bytes) && putIfFresh(wx, wy, startGen, bytes)) {
                    prefetched++;
                }
            }
        } catch (Throwable ignored) {
            // Pre-read is best-effort; missing or locked files simply fall through to stock SafeRead.
        } finally {
            INFLIGHT.remove(k);
        }
    }

    static long cachedBytes() { return CACHED_BYTES.get(); }

    static void clear() {
        WRITE_GEN.incrementAndGet();
        CACHE.clear();
        INFLIGHT.clear();
        ACTIVE_WRITES.clear();
        ORDER.clear();
        CACHED_BYTES.set(0L);
    }

    // ---- bytecode rewrite (body-only, addsFields = false) ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISO_CHUNK)) return pzbutter.Miss.because("ChunkPreRead.rewrite: !m.thisClass().asInternalName().equals(ISO_CHUNK)");
        var sw = Rewrites.method(m, "SafeWrite", "(IILjava/nio/ByteBuffer;)V");
        if (Rewrites.method(m, "SafeRead", "(IILjava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;") == null
                || sw == null || sw.code().isEmpty()) return pzbutter.Miss.because("ChunkPreRead.rewrite: missing SafeRead/SafeWrite");
        int lockCalls = 0, unlockCalls = 0;
        for (CodeElement e : sw.code().get()) {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("zombie/iso/IsoChunk$ChunkLock")) {
                if (i.name().equalsString("lockForWriting")) lockCalls++;
                else if (i.name().equalsString("unlockForWriting")) unlockCalls++;
            }
        }
        if (lockCalls != 1 || unlockCalls != 2)
            return pzbutter.Miss.because("ChunkPreRead.rewrite: SafeWrite lock/unlock shape " + lockCalls + "/" + unlockCalls);
        ClassDesc cpr = ClassDesc.of("pzbutter.ChunkPreRead");
        ClassDesc bb = ClassDesc.of("java.nio.ByteBuffer");
        MethodTypeDesc iiV = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int);
        CodeTransform readT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label miss = cb.newLabel();
                cb.iload(0).iload(1).aload(2)
                    .invokestatic(cpr, "tryRead", MethodTypeDesc.of(bb, ConstantDescs.CD_int, ConstantDescs.CD_int, bb))
                    .dup().ifnull(miss).areturn().labelBinding(miss).pop();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        CodeTransform writeT = (cb, e) -> {
            cb.with(e);
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("zombie/iso/IsoChunk$ChunkLock")) {
                if (i.name().equalsString("lockForWriting")) cb.iload(0).iload(1).invokestatic(cpr, "writeBegin", iiV);
                else if (i.name().equalsString("unlockForWriting")) cb.iload(0).iload(1).invokestatic(cpr, "writeEnd", iiV);
            }
        };
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("SafeRead") && mm.methodType().equalsString("(IILjava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;"), readT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("SafeWrite") && mm.methodType().equalsString("(IILjava/nio/ByteBuffer;)V"), writeT));
        return out;
    }

    /** Rewrites {@code ServerChunkLoader.addJob(ServerCell)} to trigger parallel .bin pre-reads via {@link #prefetchCell}. */
    static byte[] rewriteServerLoader(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.ChunkPreRead");
        ClassDesc cell = ClassDesc.of("zombie.network.ServerMap$ServerCell");
        return Edit.in(classFile, loader, SERVER_LOADER, "addJob(Lzombie/network/ServerMap$ServerCell;)V",
            Edit.start(cb -> cb.aload(1).invokestatic(me, "prefetchCell", MethodTypeDesc.of(ConstantDescs.CD_void, cell))));
    }
}
