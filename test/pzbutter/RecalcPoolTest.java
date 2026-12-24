package pzbutter;

import java.util.ArrayList;
import java.util.List;

final class RecalcPoolTest {
    private RecalcPoolTest() {}

    static void run() throws Exception {
        widthsAuto();
        widthsLoad();
        publisherKeepsSubmitOrder();
        publisherFailureRetriesInOrder();
        publisherRetryNullWaits();
        widthOneInline();
        offloadInertCases();
        getterPerWorker();
        drainBeforeClear();
        chunkRewrite();
        streamerRewrite();
        if (!SelfTest.lean) chunkDumpInert();
    }

    static void widthsAuto() {
        assert RecalcPool.width(0, 16) == 7 && RecalcPool.width(0, 4) == 1 && RecalcPool.width(0, 2) == 1 && RecalcPool.width(0, 1) == 1;
        assert RecalcPool.width(3, 16) == 3 && RecalcPool.width(40, 64) == 15 && RecalcPool.width(8, 4) == 3 : "never above cores - 1";
    }

    static void widthsLoad() {
        assert RecalcPool.loadWidth(0, 3, 16) == 8 : "half the cores";
        assert RecalcPool.loadWidth(0, 7, 8) == 7 : "never under the play width";
        assert RecalcPool.loadWidth(5, 3, 16) == 5 && RecalcPool.loadWidth(15, 3, 64) == 15;
        RecalcPool.workers = 0; RecalcPool.loadWorkers = 0; RecalcPool.cores = 16;
        boolean[] load = {false};
        var saved = RecalcPool.loading;
        RecalcPool.loading = () -> load[0];
        try {
            assert RecalcPool.widthNow() == 7;
            load[0] = true;
            assert RecalcPool.widthNow() == 8 : "wider while the loader thread exists";
            load[0] = false;
            assert RecalcPool.widthNow() == 7 : "back to the play width";
        } finally { RecalcPool.loading = saved; RecalcPool.cores = Runtime.getRuntime().availableProcessors(); }
    }

    static void publisherKeepsSubmitOrder() {
        var r = new java.util.Random(5);
        for (int round = 0; round < 200; round++) {
            var p = new RecalcPool.OrderedPublisher<Integer>();
            int n = 1 + r.nextInt(30);
            for (int i = 0; i < n; i++) p.submitted(i);
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < n; i++) order.add(i);
            java.util.Collections.shuffle(order, r);
            List<Integer> out = new ArrayList<>();
            for (int i : order) { p.done(i, i, null); p.drainTo(out::add, null); }
            assert out.size() == n : "all published";
            for (int i = 0; i < n; i++) assert out.get(i) == i : "submit order";
            assert p.size() == 0;
        }
    }

    static void publisherFailureRetriesInOrder() {
        var p = new RecalcPool.OrderedPublisher<Integer>();
        for (int i = 0; i < 4; i++) p.submitted(i);
        p.done(2, 2, null); p.done(1, 1, new RuntimeException("boom")); p.done(3, 3, null);
        List<Integer> out = new ArrayList<>(), retried = new ArrayList<>();
        p.done(0, 0, null);
        p.drainTo(out::add, x -> retried.add(x));
        assert out.equals(List.of(0, 1, 2, 3)) : out;
        assert retried.equals(List.of(1)) : "the failed one ran again, inline, between its neighbours";
    }

    static void publisherRetryNullWaits() {
        var p = new RecalcPool.OrderedPublisher<Integer>();
        p.submitted(0); p.submitted(1);
        p.done(1, 1, null); p.done(0, 0, new RuntimeException("x"));
        List<Integer> out = new ArrayList<>();
        p.drainTo(out::add, null);
        assert out.isEmpty() && p.size() == 2 : "a worker leaves the failed head to the streamer";
        p.drainTo(out::add, x -> {});
        assert out.equals(List.of(0, 1));
    }

    static void widthOneInline() {
        boolean on = RecalcPool.on; int w = RecalcPool.workers;
        RecalcPool.on = true; RecalcPool.workers = 1;
        try { assert !RecalcPool.offload(null) : "width 1 runs the pass inline"; }
        finally { RecalcPool.on = on; RecalcPool.workers = w; }
    }

    static void offloadInertCases() {
        boolean on = RecalcPool.on; var saved = RecalcPool.mp;
        try {
            RecalcPool.on = false;
            assert !RecalcPool.offload(null) : "off";
            RecalcPool.on = true;
            RecalcPool.mp = () -> true;
            assert !RecalcPool.offload(null) : "multiplayer stock";
            RecalcPool.mp = () -> false;
            assert !RecalcPool.offload(null) : "not the streamer thread (no tick yet)";
        } finally { RecalcPool.on = on; RecalcPool.mp = saved; }
        assert !RecalcPool.skipHead() : "a plain thread continues from the start";
    }

    static void getterPerWorker() throws Exception {
        Object stock = new Object(), mine = new Object();
        assert RecalcPool.getter(stock) == stock;
        Object[] seen = new Object[2];
        var t = new RecalcPool.RecalcThread(() -> { seen[0] = RecalcPool.getter(stock); seen[1] = RecalcPool.skipHead(); }, "t", mine);
        t.start(); t.join();
        assert seen[0] == mine && seen[1].equals(false) : "a worker uses its own getter";
        RecalcPool.RecalcThread[] w = new RecalcPool.RecalcThread[1];
        w[0] = new RecalcPool.RecalcThread(() -> seen[1] = RecalcPool.skipHead(), "t2", mine);
        w[0].phase2 = true;   // run() sets it around the pass
        w[0].start(); w[0].join();
        assert seen[1].equals(true) : "a worker in the second phase skips the square creation";
    }

    static void drainBeforeClear() {
        // stopped() with nothing in flight returns at once and forgets the streamer
        long t0 = System.nanoTime();
        RecalcPool.stopped();
        assert System.nanoTime() - t0 < 1_000_000_000L;
        assert !RecalcPool.busy(false) && RecalcPool.busy(true);
    }

    static void chunkRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = StreamRewrites.recalcChunk(FastTest.bytes(StreamRewrites.ISOCHUNK + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        assert StreamRewrites.recalcChunk(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void streamerRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = StreamRewrites.recalcStreamer(FastTest.bytes(StreamRewrites.WSTREAMER + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        assert StreamRewrites.recalcStreamer(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void chunkDumpInert() {
        boolean on = ChunkDump.on;
        try {
            ChunkDump.on = false;
            ChunkDump.tick();   // off: touches nothing
            ChunkDump.on = true;
            ChunkDump.tick();   // no world headless: waits, no exception, no file
            assert ChunkDump.FLAGS.length == 13;
        } finally { ChunkDump.on = on; ChunkDump.reset(); }
    }
}
