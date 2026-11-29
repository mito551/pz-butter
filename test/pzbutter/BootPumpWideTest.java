package pzbutter;

import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** bootPump: a wider pool and in-flight cap while the pump runs, and a finished file task wakes the pump at once. */
final class BootPumpWideTest {
    static void run() throws Exception {
        check(BootFast.bootThreads(-1, 24) == 18 && BootFast.bootThreads(-1, 8) == 2 && BootFast.bootThreads(-1, 4) == 2 && BootFast.bootThreads(0, 24) == 0 && BootFast.bootThreads(5, 24) == 5, "pool widths");
        finishedTaskWakesThePump();
        rewrite();
    }

    private static void finishedTaskWakesThePump() throws Exception {
        var pool = Executors.newFixedThreadPool(1);
        long was = BootFast.pumpSleepMs;
        var calls = new java.util.concurrent.Semaphore(0);
        try {
            BootFast.pumpSleepMs = 10_000;   // only a finished task can bring the next call in time
            BootFast.pumpStart(calls::release, () -> false);
            check(calls.tryAcquire(5, TimeUnit.SECONDS), "a first call");
            var task = new FutureTask<Object>(() -> 1);
            BootFast.submit(pool, task).get(5, TimeUnit.SECONDS);
            check(calls.tryAcquire(5, TimeUnit.SECONDS), "woken by the finished task");
            check(task.isDone() && task.get().equals(1), "the task itself ran");
        } finally {
            BootFast.pumpStop();
            BootFast.pumpSleepMs = was;
            pool.shutdownNow();
        }
        var after = Executors.newFixedThreadPool(1);
        try { BootFast.submit(after, () -> {}).get(5, TimeUnit.SECONDS); } finally { after.shutdownNow(); }   // no pump: the plain submit
        check(FileKnobs.inflight() == 16 && !FileKnobs.pumping, "stock cap once the pump stops");
    }

    private static void rewrite() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = BootRewrites.pumpSubmit(FastTest.bytes("zombie/fileSystem/FileSystemImpl.class"), l);
        check(out != null && FastTransform.verifyError(out, l) == null, "verifies");
        check(BootRewrites.pumpSubmit(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("BootPumpWideTest: " + what); }
}
