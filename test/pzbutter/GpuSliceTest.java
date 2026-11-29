package pzbutter;

/** gpuWaitAfterSwap: the same fence as the wait before the next swap, taken right after this one, in slices that serve input. */
final class GpuSliceTest {
    static void run() {
        // after swap k the render thread waits for the fence the old code would wait for before swap k + 1
        for (int n = 1; n <= 4; n++)
            for (long k = 0; k < 12; k++) check(GpuQueue.waitAfter(k, n) == GpuQueue.waitIndex(k + 1, n), "fence " + k + " " + n);
        long[] now = {0};
        int[] served = {0}, waits = {0};
        GpuQueue.Fence third = ns -> { now[0] += ns; return ++waits[0] == 3; };
        check(GpuQueue.sliceWait(third, GpuQueue.SLICE_NS, GpuQueue.WAIT_NS, () -> now[0], () -> served[0]++), "signalled");
        check(waits[0] == 3 && served[0] == 2, "input served between slices, not after the last: " + waits[0] + " " + served[0]);
        waits[0] = served[0] = 0;
        now[0] = 0;
        GpuQueue.Fence never = ns -> { now[0] += ns; waits[0]++; return false; };
        check(!GpuQueue.sliceWait(never, GpuQueue.SLICE_NS, 1_000_000L, () -> now[0], () -> served[0]++), "a stuck fence gives up");
        check(now[0] >= 1_000_000L && now[0] <= 1_000_000L + GpuQueue.SLICE_NS && waits[0] == 5, "at the bound: " + waits[0]);
        check(GpuQueue.sliceWait(ns -> true, GpuQueue.SLICE_NS, GpuQueue.WAIT_NS, () -> 0L, () -> { throw new AssertionError("no slice needed"); }), "already done");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("GpuSliceTest: " + what); }
}
