package pzbutter;

/** Unit tests for ZeroAllocArena: Object[] arity slab reuse, zeroing on frameEnd, and bump slab offsets. */
final class ZeroAllocArenaTest {
    private ZeroAllocArenaTest() {}

    static void run() {
        ZeroAllocArena.guard.on = true;
        try {
            ZeroAllocArena.frameEnd();
            Object[] a1 = ZeroAllocArena.borrowArgs(3);
            a1[0] = "evt"; a1[1] = 1; a1[2] = 2;
            Object[] a2 = ZeroAllocArena.borrowArgs(3);
            assert a1 != a2 && a1.length == 3 && a2.length == 3;

            ZeroAllocArena.frameEnd();
            assert a1[0] == null && a1[1] == null && a1[2] == null : "frameEnd clears references to prevent leaks";
            Object[] a3 = ZeroAllocArena.borrowArgs(3);
            assert a3 == a1 : "reuses exact pooled array after frameEnd";

            var slab = ZeroAllocArena.current();
            int off1 = slab.allocFloatOffset(16);
            int off2 = slab.allocFloatOffset(16);
            assert off1 == 0 && off2 == 16;
            ZeroAllocArena.frameEnd();
            assert slab.allocFloatOffset(16) == 0 : "bump cursor resets on frameEnd";
        } finally {
            ZeroAllocArena.frameEnd();
            ZeroAllocArena.guard.on = false;
        }
    }
}
