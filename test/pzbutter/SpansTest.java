package pzbutter;

import java.util.List;
import java.util.concurrent.CountDownLatch;

/** Tests for {@link Spans}. */
final class SpansTest {
    private SpansTest() {}

    static void run() throws Exception {
        spanStored();
        spanOverflowMerges();
        offThreadArrives();
        offRingFull();
        offRingCatchesUpAfterADrop();
        isSpikeRule();
        overlapSplit();
        unexplainedUsesUnion();
        topThreeOrder();
        spikeRateLimit();
        spikeLineFormat();
        gcBecomesSpan();
        luaLabel();
        entityPhases();
        uploadThreshold();
        overflowReachesFrame();
        spikeUsesInterval();
        spansNeverThrow();
        overflowIsExplained();
        droppedCountsOnceAndMissingSourcesAreNamed();
        nestedPathUpdateKeepsTheOuterSpan();
        autoSettleReadsTheRealQueue();
        panRejectsNotANumber();
        contextLabelOnSpike();
        shouldDumpRule();
        slotRotation();
        stallDumpWrites();
        stallDumpFailure();
    }

    static void gcBecomesSpan() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        AllocGc.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            AllocGc.onGc(new AllocGc.GcEvent("G1", "end of minor GC", "Allocation Failure", 1_050, 30));
            SpikeAttribution.frame(0, 100_000_000L, 1_100, 1);
            double gc = SpikeAttribution.lastForTest().byCategory()[Spans.GC];
            check(gc > 29.5 && gc < 30.5, "gc 30 ms: " + gc);
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
            AllocGc.resetForTest();
        }
    }

    static void luaLabel() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        Thread main = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        try {
            long t0 = System.nanoTime();
            LuaTiming.callEnter(closure("a.lua", 10), false);
            sleep(5);
            LuaTiming.callExit();
            LuaTiming.callEnter(closure("b.lua", 7), false);
            sleep(20);
            LuaTiming.callExit();
            long t1 = System.nanoTime();
            SpikeAttribution.frame(t0 - 1_000_000L, t1 + 1_000_000L, 1_100, 1);
            SpikeAttribution.Result r = SpikeAttribution.lastForTest();
            double lua = r.byCategory()[Spans.LUA];
            check(lua >= 24 && lua < 45, "lua total: " + lua);
            check("b.lua:7".equals(r.topLabels()[0]), "longest handler label: " + r.topLabels()[0]);
        } finally {
            FrameClock.mainThread = main;
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    static void entityPhases() {
        Spans.resetForTest();
        EntityTiming.resetForTest();
        Spans.guard.on = true;
        try {
            EntityTiming.begin(EntityTiming.UPDATE, 1_000L);
            EntityTiming.end(EntityTiming.UPDATE, 13_000_000L);
            Spans.FrameView v = Spans.frameView();
            check(v.count() == 1 && v.categories()[0] == Spans.ENTITY, "one entity span");
            check(v.ends()[0] - v.starts()[0] == 12_999_000L, "12 ms span");
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            EntityTiming.resetForTest();
        }
    }

    static void uploadThreshold() {
        Spans.resetForTest();
        Spans.guard.on = true;
        try {
            Spans.upload(3L * 1024 * 1024, 0, 10);
            check(Spans.drainOff().isEmpty(), "3 MiB is under the threshold");
            Spans.upload(5L * 1024 * 1024, 0, 10);
            List<Spans.Span> spans = Spans.drainOff();
            check(spans.size() == 1 && spans.get(0).category() == Spans.GL_UPLOAD
                    && spans.get(0).startNs() == 0 && spans.get(0).endNs() == 10, "5 MiB span");
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
        }
    }

    static void overflowReachesFrame() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            long ms = 1_000_000L;
            for (int i = 0; i < 300; i++) Spans.add(Spans.CHUNK, i * ms, i * ms + ms);
            SpikeAttribution.frame(0, 400 * ms, 1_000, 1);
            double chunk = SpikeAttribution.lastForTest().byCategory()[Spans.CHUNK];
            check(chunk > 299.0 && chunk < 301.0, "overflow still attributed: " + chunk);
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    private static void review(Runnable body) {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        boolean on = Spans.guard.on;
        Spans.guard.on = true;
        try {
            body.run();
        } finally {
            Spans.guard.on = on;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    /** A slow interval is the previous frame's work plus the wait after it: the line must see both. */
    static void spikeUsesInterval() {
        review(() -> {
            SpikeAttribution.thresholdsForTest(0, 50, 3);
            boolean was = FrameClock.on;
            FrameClock.on = true;
            try {
                FrameClock.enter();
                long work = System.nanoTime();
                sleep(40);
                Spans.add(Spans.CHUNK, work, System.nanoTime());
                FrameClock.exit();
                long wait = System.nanoTime();
                sleep(40);
                Spans.add(Spans.SAVE, wait, System.nanoTime());
                FrameClock.enter();
                SpikeAttribution.Result r = SpikeAttribution.lastForTest();
                check(r != null && r.spike() && r.frameMs() >= 78, "the 80 ms interval is the spike: " + r);
                check(r.byCategory()[Spans.CHUNK] >= 35 && r.byCategory()[Spans.SAVE] >= 35, "work and wait are both named");
                check(r.unexplainedMs() < 20, "unexplained is measured against the interval: " + r.unexplainedMs());
                FrameClock.exit();
            } finally {
                FrameClock.on = was;
            }
        });
    }

    static void spansNeverThrow() {
        review(() -> {
            for (int i = 0; i < 256; i++) Spans.add(Spans.CHUNK, 0, 0);
            Spans.add(99, 0, 1);
            Spans.add(-1, 0, 1);
            Spans.addOff(99, 0, 1);
            SpikeAttribution.frame(0, 100_000_000L, 1_000, 1);
        });
    }

    static void overflowIsExplained() {
        review(() -> {
            SpikeAttribution.thresholdsForTest(0, 1, 0);
            for (int i = 0; i < 256; i++) Spans.add(Spans.CHUNK, 0, 0);
            Spans.add(Spans.CHUNK, 0, 90_000_000L);
            SpikeAttribution.frame(0, 100_000_000L, 1_000, 1);
            check(Math.abs(SpikeAttribution.lastForTest().unexplainedMs() - 10) < 0.01, "unexplained " + SpikeAttribution.lastForTest().unexplainedMs());
        });
    }

    static void droppedCountsOnceAndMissingSourcesAreNamed() {
        review(() -> {
            SpikeAttribution.thresholdsForTest(0, 1, 0);
            for (int i = 0; i < 1100; i++) Spans.addOff(Spans.SAVE, 0, 1);
            SpikeAttribution.frame(0, 100_000_000L, 1_000, 1);
            check(SpikeAttribution.minuteLines().get(0).contains("76 dropped"), SpikeAttribution.minuteLines().get(0));
            SpikeAttribution.frame(0, 100_000_000L, 61_000, 2);
            String head = SpikeAttribution.minuteLines().get(0);
            check(!head.contains("dropped"), "the next minute does not count them again: " + head);
            check(head.contains("not measured: gl-upload (glCounters off)") && head.contains("context (spikeContext off)"), head);
        });
    }

    static void nestedPathUpdateKeepsTheOuterSpan() {
        review(() -> {
            PathPatches.BehaviorUpdate.enter();
            sleep(20);
            PathPatches.BehaviorUpdate.enter();
            PathPatches.BehaviorUpdate.exit();
            PathPatches.BehaviorUpdate.exit();
            var v = Spans.frameView();
            check(v.count() == 1 && v.ends()[0] - v.starts()[0] >= 18_000_000L, "one span, the outer one: " + v.count());
        });
    }

    static void autoSettleReadsTheRealQueue() {
        var was = ChunkPacer.queueIsEmpty;
        boolean on = ChunkPacer.guard.on;
        try {
            ChunkPacer.guard.on = false;
            ChunkPacer.queueIsEmpty = () -> false;
            check(!ChunkPacer.queueEmpty(), "waiting chunks are seen with pacing off");
        } finally {
            ChunkPacer.queueIsEmpty = was;
            ChunkPacer.guard.on = on;
        }
    }

    static void panRejectsNotANumber() {
        for (String bad : new String[] {"NaN 0 1 0", "0 Infinity 1 0", "0 0 NaN 0", "0 0 1 Infinity"})
            try {
                ScenePan.parse(bad);
                throw new AssertionError("accepted " + bad);
            } catch (IllegalArgumentException expected) { }
    }

    static void contextLabelOnSpike() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            long ms = 1_000_000L;
            Spans.add(Spans.UI, 10 * ms, 60 * ms);
            Spans.label(Spans.CONTEXT, "chunk");
            SpikeAttribution.frame(0, 100 * ms, 1_000, 1);
            List<String> lines = SpikeAttribution.linesForTest();
            check(!lines.isEmpty() && lines.get(lines.size() - 1).contains("; context chunk"),
                    "spike line names the context: " + lines);
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    private static Object closure(String file, int line) {
        se.krka.kahlua.vm.Prototype p = new se.krka.kahlua.vm.Prototype();
        p.origin = new se.krka.kahlua.vm.ChunkOrigin(file, file, null);
        p.lines = new int[] {line};
        return new se.krka.kahlua.vm.LuaClosure(p,
                new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.HashMap<>()));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void isSpikeRule() {
        check(SpikeAttribution.isSpike(30, 8, 25, 3), "30 over max(25, 24)");
        check(!SpikeAttribution.isSpike(26, 10, 25, 3), "26 under max(25, 30)");
        check(!SpikeAttribution.isSpike(24, 5, 25, 3), "24 under the floor");
    }

    static void overlapSplit() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            long ms = 1_000_000L;
            Spans.addOff(Spans.LIGHTING, 50 * ms, 150 * ms);
            SpikeAttribution.frame(0, 100 * ms, 1_000, 1);
            double first = SpikeAttribution.lastForTest().byCategory()[Spans.LIGHTING];
            SpikeAttribution.frame(100 * ms, 200 * ms, 1_100, 2);
            double second = SpikeAttribution.lastForTest().byCategory()[Spans.LIGHTING];
            check(Math.abs(first - 50.0) < 0.01, "first frame gets 50 ms: " + first);
            check(Math.abs(second - 50.0) < 0.01, "second frame gets 50 ms: " + second);
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    static void unexplainedUsesUnion() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            long ms = 1_000_000L;
            Spans.add(Spans.UI, 10 * ms, 60 * ms);
            Spans.add(Spans.LUA, 20 * ms, 40 * ms);
            SpikeAttribution.frame(0, 100 * ms, 1_000, 1);
            SpikeAttribution.Result r = SpikeAttribution.lastForTest();
            check(Math.abs(r.unexplainedMs() - 50.0) < 0.01, "unexplained 50: " + r.unexplainedMs());
            check(Math.abs(r.byCategory()[Spans.UI] - 50.0) < 0.01, "ui 50");
            check(Math.abs(r.byCategory()[Spans.LUA] - 20.0) < 0.01, "lua 20, not double counted");
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    static void topThreeOrder() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            long ms = 1_000_000L;
            Spans.add(Spans.GC, 0, 40 * ms);
            Spans.add(Spans.CHUNK, 40 * ms, 70 * ms);
            Spans.add(Spans.LIGHTING, 70 * ms, 90 * ms);
            Spans.add(Spans.SHADER, 90 * ms, 100 * ms);
            SpikeAttribution.frame(0, 100 * ms, 1_000, 1);
            int[] top = SpikeAttribution.lastForTest().top();
            check(top.length == 3 && top[0] == Spans.GC && top[1] == Spans.CHUNK
                    && top[2] == Spans.LIGHTING, "top three by time");
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    static void spikeRateLimit() {
        Spans.resetForTest();
        SpikeAttribution.resetForTest();
        Spans.guard.on = true;
        SpikeAttribution.thresholdsForTest(0, 1, 0);
        try {
            long ms = 1_000_000L;
            for (int i = 0; i < 100; i++) {
                Spans.resetFrame();
                Spans.add(Spans.UI, 0, 10 * ms);
                SpikeAttribution.frame(0, 10 * ms, 1_000L + i * 100, i + 1);
            }
            check(SpikeAttribution.linesForTest().size() == 30,
                    "30 spike lines: " + SpikeAttribution.linesForTest().size());
            List<String> minute = SpikeAttribution.minuteLines();
            check(!minute.isEmpty() && minute.get(0).startsWith("spikes: 100"),
                    "minute counts all 100: " + minute.get(0));
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
            SpikeAttribution.resetForTest();
        }
    }

    static void spikeLineFormat() {
        String line = SpikeAttribution.spikeLine(42, 120.0,
                new int[] {Spans.LUA, Spans.UI}, new double[] {30.0, 20.0},
                new String[] {"events/OnTick.lua:10", null}, 70.0);
        check(line.equals("spike 42 120.0 ms: lua 30.0 (events/OnTick.lua:10), ui 20.0; "
                + "unexplained 70.0 (58.3 %)"), "spike line: " + line);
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

    /**
     * A full ring then a drain then more spans: the drain cursor is back at slot 0, so the next span must land
     * there. A dropped span that still advanced the claim would move the producer past the cursor and the drainer
     * would stop at the hole, losing every later span for a whole lap.
     */
    static void offRingCatchesUpAfterADrop() {
        Spans.resetForTest();
        Spans.guard.on = true;
        try {
            for (int i = 0; i < 1024; i++) Spans.addOff(Spans.LIGHTING, i, i + 1L);
            for (int i = 0; i < 100; i++) Spans.addOff(Spans.LIGHTING, i, i + 1L);   // full: dropped
            check(Spans.droppedForTest() == 100, "100 dropped: " + Spans.droppedForTest());
            check(Spans.drainOff().size() == 1024, "the first lap drains");
            for (int i = 0; i < 8; i++) Spans.addOff(Spans.LIGHTING, i, i + 1L);
            check(Spans.drainOff().size() == 8, "the drainer follows the producer after a drop");
        } finally {
            Spans.guard.on = false;
            Spans.resetForTest();
        }
    }


    static void shouldDumpRule() {
        assert StallCapture.shouldDump(1200, 100_000, 0);
        assert !StallCapture.shouldDump(900, 100_000, 0);
        assert !StallCapture.shouldDump(1200, 100_000, 70_000);
    }

    static void slotRotation() {
        int s = -1;
        int[] want = {0, 1, 2, 3, 0};
        for (int w : want) {
            s = StallCapture.nextSlot(s);
            check(s == w, "slot " + s);
        }
    }

    static void stallDumpWrites() throws Exception {
        java.nio.file.Path home = java.nio.file.Path.of(System.getProperty("user.home"));
        java.nio.file.Path settings = home.resolve("PZButter.properties");
        // outside build.sh user.home is the real one: put the developer's config back
        byte[] before = java.nio.file.Files.exists(settings) ? java.nio.file.Files.readAllBytes(settings) : null;
        try {
            java.nio.file.Files.writeString(settings, "stallCapture=true\n");
            Settings.load(settings.toFile());
            java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("stall");
            check(StallCapture.start(), "recording starts");
            sleep(300);
            String line = StallCapture.dump(dir, System.currentTimeMillis(), 1200);
            check(line.startsWith("stall profile end_ms="), line);
            java.nio.file.Path f = dir.resolve("stall-0.jfr");
            check(java.nio.file.Files.size(f) > 0, "dump is not empty");
            try (var files = java.nio.file.Files.list(dir)) {
                check(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "no temp file left");
            }
        } finally {
            StallCapture.stop();
            if (before == null) java.nio.file.Files.deleteIfExists(settings);
            else java.nio.file.Files.write(settings, before);
        }
    }

    static void stallDumpFailure() throws Exception {
        java.nio.file.Path file = java.nio.file.Files.createTempFile("stall-not-a-dir", ".bin");
        String line = StallCapture.dump(file, System.currentTimeMillis(), 1200);
        check(line.startsWith("stall profile unavailable:"), line);
        check(java.nio.file.Files.exists(file), "the file is left alone");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
