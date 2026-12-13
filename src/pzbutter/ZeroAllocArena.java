package pzbutter;

import java.util.Arrays;

/**
 * zeroAllocArena (0.1% tier): thread-local frame-resetting scratch arena for short-lived per-frame
 * temporary arrays (Object[] varargs, float[], int[]) so hot-path hooks and Lua event replay avoid
 * young-generation GC churn. Reset once per frame at FrameClock.end() in O(used).
 */
public final class ZeroAllocArena {
    private ZeroAllocArena() {}

    static final Guard guard = new Guard("zeroAllocArena");

    static final class FrameSlab {
        private static final int MAX_ARGS = 9;
        private static final int POOL_DEPTH = 32;

        // Small Object[] slabs per arity 1..8, bumped per frame and cleared on reset()
        private final Object[][][] objPools = new Object[MAX_ARGS][POOL_DEPTH][];
        private final int[] objCursor = new int[MAX_ARGS];

        // Flat float/int bump slabs
        private float[] floatSlab = new float[1024];
        private int floatPos;
        private int[] intSlab = new int[1024];
        private int intPos;

        long hits, overflows;

        Object[] borrowArgs(int arity) {
            if (arity <= 0 || arity >= MAX_ARGS) { overflows++; return new Object[Math.max(0, arity)]; }
            int idx = objCursor[arity];
            if (idx >= POOL_DEPTH) { overflows++; return new Object[arity]; }
            objCursor[arity] = idx + 1;
            Object[] arr = objPools[arity][idx];
            if (arr == null) {
                arr = new Object[arity];
                objPools[arity][idx] = arr;
            }
            hits++;
            return arr;
        }

        float[] borrowFloats(int n) {
            if (n <= 0 || floatPos + n > floatSlab.length) { overflows++; return new float[Math.max(0, n)]; }
            hits++;
            int start = floatPos;
            floatPos += n;
            // For callers needing an independent array slice, return dedicated slab view or dedicated pool
            return Arrays.copyOfRange(floatSlab, start, start + n);
        }

        int allocFloatOffset(int n) {
            if (n <= 0 || floatPos + n > floatSlab.length) { overflows++; return -1; }
            hits++;
            int off = floatPos;
            floatPos += n;
            return off;
        }

        float[] floatBuffer() { return floatSlab; }

        int allocIntOffset(int n) {
            if (n <= 0 || intPos + n > intSlab.length) { overflows++; return -1; }
            hits++;
            int off = intPos;
            intPos += n;
            return off;
        }

        int[] intBuffer() { return intSlab; }

        void reset() {
            for (int a = 1; a < MAX_ARGS; a++) {
                int used = objCursor[a];
                for (int i = 0; i < used; i++) {
                    Object[] arr = objPools[a][i];
                    if (arr != null) Arrays.fill(arr, null);
                }
                objCursor[a] = 0;
            }
            floatPos = 0;
            intPos = 0;
        }
    }

    private static final ThreadLocal<FrameSlab> TL = ThreadLocal.withInitial(FrameSlab::new);

    static void init() {
        guard.arm();
    }

    static FrameSlab current() { return TL.get(); }

    static Object[] borrowArgs(int arity) {
        return guard.on ? TL.get().borrowArgs(arity) : new Object[Math.max(0, arity)];
    }

    /** Called once per frame on the game thread at FrameClock.end(). */
    static void frameEnd() {
        if (!guard.on) return;
        TL.get().reset();
    }
}
