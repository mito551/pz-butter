package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * directBufFast: lock-free power-of-two slab pool + O(1) accounting for DirectBufferAllocator / WrappedBuffer.
 * Eliminates the global LOCK, O(N) ArrayList.ALL scan/remove in destroyDisposed(), and memSet(0) inside LOCK.
 * Only exact power-of-two buffers in [4 KiB, 16 MiB] are pooled so WrappedBuffer.capacity() always matches stock.
 */
public final class DirectBufFast {
    private DirectBufFast() {}

    static final String ALLOCATOR = "zombie/core/utils/DirectBufferAllocator";
    static final String WRAPPED = "zombie/core/utils/WrappedBuffer";

    static final Guard guard = new Guard("directBufFast");

    // Power-of-two slabs: 2^12 (4 KiB) .. 2^24 (16 MiB) -> 13 buckets.
    static final int MIN_SHIFT = 12;
    static final int MAX_SHIFT = 24;
    static final int MIN_SIZE = 1 << MIN_SHIFT;
    static final int MAX_SIZE = 1 << MAX_SHIFT;
    static final int BUCKETS = MAX_SHIFT - MIN_SHIFT + 1;

    /** Default slab pool ceiling: 48 MiB of idle recycled native buffers, trimmable by HostMemGovernor. */
    static volatile long maxPoolBytes = 48L << 20;

    @SuppressWarnings("unchecked")
    private static final ConcurrentLinkedQueue<ByteBuffer>[] SLABS = new ConcurrentLinkedQueue[BUCKETS];
    static {
        for (int i = 0; i < BUCKETS; i++) SLABS[i] = new ConcurrentLinkedQueue<>();
    }

    static final LongAdder liveBytes = new LongAdder();
    static final AtomicLong pooledBytes = new AtomicLong();
    static final LongAdder hits = new LongAdder();
    static final LongAdder misses = new LongAdder();

    /** Set true by acquire() when a fresh calloc buffer is already zero-filled, consumed by zeroIfNeeded(). */
    private static final ThreadLocal<Boolean> TL_ZEROED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /** Seam for unit tests (avoids LWJGL native library load in pure unit tests). */
    interface Ops {
        ByteBuffer alloc(int size);
        ByteBuffer calloc(int size);
        void zero(ByteBuffer buf, int val);
        void free(ByteBuffer buf);
    }

    static final Ops REAL = new Ops() {
        @Override public ByteBuffer alloc(int size) { return org.lwjgl.system.MemoryUtil.memAlloc(size); }
        @Override public ByteBuffer calloc(int size) { return org.lwjgl.system.MemoryUtil.memCalloc(1, size); }
        @Override public void zero(ByteBuffer buf, int val) { org.lwjgl.system.MemoryUtil.memSet(buf, val); }
        @Override public void free(ByteBuffer buf) { org.lwjgl.system.MemoryUtil.memFree(buf); }
    };

    static volatile Ops ops = REAL;

    static void init() {
        guard.arm();
        maxPoolBytes = 48L << 20;
    }

    /** Bucket index for an exact power-of-two size in [MIN_SIZE, MAX_SIZE], or -1 if not poolable. */
    static int bucket(int size) {
        if (size < MIN_SIZE || size > MAX_SIZE || (size & (size - 1)) != 0) return -1;
        return Integer.numberOfTrailingZeros(size) - MIN_SHIFT;
    }

    // ---- hooks called from rewritten DirectBufferAllocator & WrappedBuffer ----

    @Guarded(value = "guard", orElse = "null", check = true)
    public static zombie.core.utils.WrappedBuffer tryAllocate(int size) {
        return new zombie.core.utils.WrappedBuffer(size);
    }

    public static boolean skipDestroy() {
        return guard.on;
    }

    public static long liveBytesOrNeg() {
        if (!guard.on) return -1L;
        long v = liveBytes.sum();
        return v < 0L ? 0L : v;
    }

    public static ByteBuffer acquire(int size) {
        Ops o = ops;
        if (!guard.on) {
            TL_ZEROED.set(Boolean.FALSE);
            return o.alloc(size);
        }
        int b = bucket(size);
        ByteBuffer buf = b >= 0 ? SLABS[b].poll() : null;
        if (buf != null) {
            pooledBytes.addAndGet(-size);
            buf.clear();
            TL_ZEROED.set(Boolean.FALSE);
            hits.increment();
            liveBytes.add(size);
            return buf;
        }
        misses.increment();
        // OS calloc supplies zeroed pages lazily without touching them inside any lock.
        ByteBuffer fresh = o.calloc(size);
        TL_ZEROED.set(Boolean.TRUE);
        liveBytes.add(size);
        return fresh;
    }

    public static void zeroIfNeeded(ByteBuffer buf, int value) {
        if (value == 0 && Boolean.TRUE.equals(TL_ZEROED.get())) {
            TL_ZEROED.set(Boolean.FALSE);
            return;
        }
        TL_ZEROED.set(Boolean.FALSE);
        ops.zero(buf, value);
    }

    public static void release(ByteBuffer buf) {
        if (buf == null) return;
        int cap = buf.capacity();
        if (guard.on) {
            liveBytes.add(-cap);
            int b = bucket(cap);
            if (b >= 0) {
                long capLimit = maxPoolBytes;
                // Lock-free CAS reservation against maxPoolBytes so idle slabs stay bounded.
                while (true) {
                    long cur = pooledBytes.get();
                    if (cur + cap > capLimit) break;
                    if (pooledBytes.compareAndSet(cur, cur + cap)) {
                        buf.clear();
                        SLABS[b].offer(buf);
                        return;
                    }
                }
            }
        }
        ops.free(buf);
    }

    /** Frees pooled idle native buffers from largest buckets down until pooledBytes <= targetBytes. */
    static long trim(long targetBytes) {
        long target = Math.max(0L, targetBytes);
        long freed = 0L;
        Ops o = ops;
        for (int b = BUCKETS - 1; b >= 0 && pooledBytes.get() > target; b--) {
            ByteBuffer buf;
            while (pooledBytes.get() > target && (buf = SLABS[b].poll()) != null) {
                int cap = buf.capacity();
                pooledBytes.addAndGet(-cap);
                o.free(buf);
                freed += cap;
            }
        }
        return freed;
    }

    static void resetForTest() {
        trim(0L);
        liveBytes.reset();
        pooledBytes.set(0L);
        hits.reset();
        misses.reset();
        TL_ZEROED.set(Boolean.FALSE);
        maxPoolBytes = 48L << 20;
        ops = REAL;
    }

    static String status() {
        return String.format(java.util.Locale.ROOT, "directBufFast: %s, live %.1f MiB, pooled %.1f MiB, hits %d, misses %d",
            guard.on ? "on" : "off", Math.max(0L, liveBytes.sum()) / (1024.0 * 1024.0),
            pooledBytes.get() / (1024.0 * 1024.0), hits.sum(), misses.sum());
    }

    // ---- bytecode rewrites (body-only, addsFields = false) ----

    static byte[] rewriteAllocator(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ALLOCATOR)) return pzbutter.Miss.because("DirectBufFast.rewriteAllocator: !m.thisClass().asInternalName().equals(ALLOCATOR)");
        if (Rewrites.method(m, "allocate", "(I)Lzombie/core/utils/WrappedBuffer;") == null
                || Rewrites.method(m, "destroyDisposed", "()V") == null
                || Rewrites.method(m, "getBytesAllocated", "()J") == null) return pzbutter.Miss.because("DirectBufFast.rewriteAllocator: || Rewrites.method(m, \"getBytesAllocated\", \"()J\") == null)");
        ClassDesc dbf = ClassDesc.of("pzbutter.DirectBufFast");
        ClassDesc wb = ClassDesc.of("zombie.core.utils.WrappedBuffer");
        CodeTransform allocT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.iload(0)
                    .invokestatic(dbf, "tryAllocate", MethodTypeDesc.of(wb, ConstantDescs.CD_int))
                    .dup().ifnull(stock).areturn().labelBinding(stock).pop();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        CodeTransform destroyT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.invokestatic(dbf, "skipDestroy", MethodTypeDesc.of(ConstantDescs.CD_boolean))
                    .ifeq(stock).return_().labelBinding(stock);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        CodeTransform bytesT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.invokestatic(dbf, "liveBytesOrNeg", MethodTypeDesc.of(ConstantDescs.CD_long))
                    .dup2().lconst_0().lcmp().iflt(stock).lreturn().labelBinding(stock).pop2();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("allocate") && mm.methodType().equalsString("(I)Lzombie/core/utils/WrappedBuffer;"), allocT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("destroyDisposed") && mm.methodType().equalsString("()V"), destroyT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("getBytesAllocated") && mm.methodType().equalsString("()J"), bytesT));
        return out;
    }

    static byte[] rewriteWrapped(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WRAPPED)) return pzbutter.Miss.because("DirectBufFast.rewriteWrapped: !m.thisClass().asInternalName().equals(WRAPPED)");
        if (Rewrites.method(m, "<init>", "(I)V") == null || Rewrites.method(m, "dispose", "()V") == null) return pzbutter.Miss.because("DirectBufFast.rewriteWrapped: Rewrites.method(m, \"<init>\", \"(I)V\") == null || Rewrites.method(m, \"dispose\", \"()V\") == nu");
        ClassDesc dbf = ClassDesc.of("pzbutter.DirectBufFast");
        ClassDesc bb = ClassDesc.of("java.nio.ByteBuffer");
        int[] hitsArr = new int[3];
        CodeTransform initT = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKESTATIC
                    && i.owner().asInternalName().equals("org/lwjgl/system/MemoryUtil")) {
                if (i.name().equalsString("memAlloc") && i.type().equalsString("(I)Ljava/nio/ByteBuffer;")) {
                    hitsArr[0]++;
                    cb.invokestatic(dbf, "acquire", MethodTypeDesc.of(bb, ConstantDescs.CD_int));
                    return;
                }
                if (i.name().equalsString("memSet") && i.type().equalsString("(Ljava/nio/ByteBuffer;I)V")) {
                    hitsArr[1]++;
                    cb.invokestatic(dbf, "zeroIfNeeded", MethodTypeDesc.of(ConstantDescs.CD_void, bb, ConstantDescs.CD_int));
                    return;
                }
            }
            cb.with(e);
        };
        CodeTransform dispT = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKESTATIC
                    && i.owner().asInternalName().equals("org/lwjgl/system/MemoryUtil")
                    && i.name().equalsString("memFree") && i.type().equalsString("(Ljava/nio/ByteBuffer;)V")) {
                hitsArr[2]++;
                cb.invokestatic(dbf, "release", MethodTypeDesc.of(ConstantDescs.CD_void, bb));
                return;
            }
            cb.with(e);
        };
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("<init>") && mm.methodType().equalsString("(I)V"), initT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("dispose") && mm.methodType().equalsString("()V"), dispT));
        return hitsArr[0] == 1 && hitsArr[1] == 1 && hitsArr[2] == 1 ? out : null;
    }
}
