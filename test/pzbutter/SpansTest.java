package pzbutter;

import java.util.List;
import java.util.concurrent.CountDownLatch;

/** Tests for {@link Spans}. */
final class SpansTest {
    private SpansTest() {}

    static void run() {
        spanStored();
        spanOverflowMerges();
        offThreadArrives();
        offRingFull();
    }

    static void spanStored() {
        Spans.resetForTest();
        Spans.guard.on = true;
        try {
            Spans.add(Spans.LUA, 100L, 400L);
            Spans.FrameView v = Spans.frameView();
            check(v.count() == 1, "one span stored");
            check(v.categories()[0] == Spans.LUA, "category kept");
            check(v.starts()[0] == 100L && v.ends()[0] == 400L, "values kept: " + v.starts()[0] + ".." + v.ends()[0]);
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
        }
    }

    static void spanOverflowMerges() {
        Spans.resetForTest();
        Spans.guard.on = true;
        try {
            for (int i = 0; i < 300; i++) Spans.add(Spans.CHUNK, i, i + 10L);
            Spans.FrameView v = Spans.frameView();
            check(v.count() == 256, "256 stored: " + v.count());
            check(v.overflow() == 44, "44 overflow: " + v.overflow());
            check(v.overflowNs()[Spans.CHUNK] == 440L, "440 ns overflow sum: " + v.overflowNs()[Spans.CHUNK]);
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
        }
    }

    static void offThreadArrives() {
        Spans.resetForTest();
        Spans.guard.on = true;
        try {
            CountDownLatch done = new CountDownLatch(1);
            Thread t = new Thread(() -> {
                Spans.addOff(Spans.LIGHTING, 100L, 900L);
                done.countDown();
            }, "spans-test");
            t.start();
            try {
                done.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            List<Spans.Span> first = Spans.drainOff();
            check(first.size() == 1, "one off span arrived: " + first.size());
            check(first.get(0).category() == Spans.LIGHTING
                    && first.get(0).startNs() == 100L && first.get(0).endNs() == 900L, "values kept");
            check(Spans.drainOff().isEmpty(), "drained exactly once");
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
        }
    }

    static void offRingFull() {
        Spans.resetForTest();
        Spans.guard.on = true;
        try {
            for (int i = 0; i < 2000; i++) Spans.addOff(Spans.LIGHTING, i, i + 1L);
            check(Spans.droppedForTest() == 976, "976 dropped: " + Spans.droppedForTest());
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
