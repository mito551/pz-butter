package pzbutter;

import java.nio.ByteBuffer;

/** nativeShaderLeakFix: oracle (buffer kept across realloc, no realloc(null)) and probe (every native byte freed once). */
public final class NativeLeakTest {
    static final class Counting implements NativeLeakFixes.Ops {
        int allocs, reallocs, frees, live;
        public ByteBuffer alloc(int n) { allocs++; live++; return ByteBuffer.allocateDirect(n); }
        public ByteBuffer realloc(ByteBuffer old, int n) { reallocs++; return ByteBuffer.allocateDirect(n); }   // a moved block: a new object
        public void free(ByteBuffer b) { frees++; live--; }
    }

    static void run() {
        reallocAssignsMovedBufferAndZeroesLeaks();
        nonInstancedToInstancedAllocatesAndStores();
        cleanerFreesAbandonedPropertyBlock();
        shaderBufferReleaseFreesExactClassOnly();
        instancedBufferSubclassDoesNotMemFree();
        System.out.println("NativeLeakTest ok");
    }

    static void reallocAssignsMovedBufferAndZeroesLeaks() {
        Counting o = new Counting();
        var cell = new NativeLeakFixes.Cell();
        ByteBuffer b = NativeLeakFixes.next(o, cell, null, true, 16);           // null -> instanced
        ByteBuffer b2 = NativeLeakFixes.next(o, cell, b, true, 64);             // instanced -> bigger
        assert b2 != null && b2 != b && b2.capacity() == 64 && cell.buf == b2;
        assert NativeLeakFixes.next(o, cell, b2, false, 0) == null && o.frees == 1 && cell.buf == null;
        assert o.allocs == 1 && o.reallocs == 1;
    }

    static void nonInstancedToInstancedAllocatesAndStores() {
        Counting o = new Counting();
        var cell = new NativeLeakFixes.Cell();
        assert NativeLeakFixes.next(o, cell, null, false, 0) == null && o.frees == 0;   // non-instanced shader: no buffer
        ByteBuffer b = NativeLeakFixes.next(o, cell, null, true, 32);                   // then instanced: alloc, never realloc(null)
        assert b != null && o.allocs == 1 && o.reallocs == 0 && cell.buf == b;
    }

    static void cleanerFreesAbandonedPropertyBlock() {
        Counting o = new Counting();
        var cell = new NativeLeakFixes.Cell();
        NativeLeakFixes.ops = o;
        try {
            NativeLeakFixes.next(o, cell, null, true, 8);
            cell.free();
            assert o.frees == 1;
            cell.free();                                                         // the cleaner action twice: no double free
            assert o.frees == 1 && o.live == 0;
        } finally { NativeLeakFixes.resetForTest(); }
    }

    static void shaderBufferReleaseFreesExactClassOnly() {
        Counting o = new Counting();
        ByteBuffer d = ByteBuffer.allocateDirect(8); o.live++;
        d = NativeLeakFixes.releaseData(Base.class, Base.class, d, o);
        assert d == null && o.frees == 1;
        assert NativeLeakFixes.releaseData(Base.class, Base.class, d, o) == null && o.frees == 1;   // Release twice
    }

    static void instancedBufferSubclassDoesNotMemFree() {
        Counting o = new Counting();
        ByteBuffer d = ByteBuffer.allocateDirect(8);
        assert NativeLeakFixes.releaseData(Sub.class, Base.class, d, o) == d && o.frees == 0;
    }

    static class Base {}
    static final class Sub extends Base {}
}
