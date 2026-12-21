package pzbutter;

import java.nio.ByteBuffer;

/** nativeShaderLeakFix: oracle (buffer kept across realloc, no realloc(null)) and probe (every native byte freed once). */
public final class NativeLeakTest {
    static final class Counting implements NativeLeakFixes.Ops {
        volatile int allocs, reallocs, frees, live;   // the cleaner thread frees
        public ByteBuffer alloc(int n) { allocs++; live++; return ByteBuffer.allocateDirect(n); }
        public ByteBuffer realloc(ByteBuffer old, int n) { reallocs++; return ByteBuffer.allocateDirect(n); }   // a moved block: a new object
        public void free(ByteBuffer b) { frees++; live--; }
    }

    static void run() {
        reallocAssignsMovedBufferAndZeroesLeaks();
        nonInstancedToInstancedAllocatesAndStores();
        cleanerFreesAbandonedPropertyBlock();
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

    /** A block dropped without SetShader(null): the Cleaner registered by cellOf frees its buffer once; a later free does nothing. */
    static void cleanerFreesAbandonedPropertyBlock() {
        Counting o = new Counting();
        NativeLeakFixes.ops = o;
        Object block = new Object();
        var cell = NativeLeakFixes.cellOf(block);
        try {
            assert NativeLeakFixes.cellOf(block) == cell : "one cell per block";
            NativeLeakFixes.next(o, cell, null, true, 8);
            block = null;
            for (int i = 0; i < 100 && o.frees == 0; i++) { System.gc(); try { Thread.sleep(20); } catch (InterruptedException e) { break; } }
            assert o.frees == 1 && o.live == 0 : "the cleaner freed the collected block's buffer: " + o.frees;
            cell.free();                                                         // SetShader(null) after the cleaner: no double free
            assert o.frees == 1;
        } finally { cell.free(); NativeLeakFixes.resetForTest(); }   // a late cleaner then finds the cell empty, never LWJGL's free on this test buffer
    }

}
