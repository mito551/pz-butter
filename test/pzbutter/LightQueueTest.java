package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

final class LightQueueTest {
    private LightQueueTest() {}

    static void run() throws Exception {
        budgetDrainsOldestFirst();
        budgetCountsOnlyRefreshed();
        offscreenKept();
        flushEmptiesBeforePass();
        flushOffKeepsQueue();
        gateSkipsCleanLevelExceptUncached();
        dirtyReadOnce();
        takeConsumesBits();
        queueResetsOnWorldExit();
        newChunkBudgetNearestFirst();
        backlogDisablesUntilZero();
        budgetZeroStock();
        rewrites();
    }

    private static LightQueue.DirtyQueue q(long... keys) {
        var d = new LightQueue.DirtyQueue();
        for (long k : keys) d.put(k, "c" + k, 1L << 32);
        return d;
    }

    static void budgetDrainsOldestFirst() {
        var d = q(5, 3, 9, 1);
        var sel = d.select(2, (c, m) -> m);
        assert new ArrayList<>(sel.keySet()).equals(List.of(5L, 3L)) : sel.keySet();
        assert d.size() == 2 : "the rest stay";
        assert new ArrayList<>(d.select(2, (c, m) -> m).keySet()).equals(List.of(9L, 1L)) : "next frame continues";
        d.put(7, "c7", 2); d.put(7, "c7", 4);
        assert d.select(0, (c, m) -> m).get(7L).mask == 6 : "marks of one chunk merge";
    }

    static void budgetCountsOnlyRefreshed() {
        var d = q(1, 2, 3, 4);
        var sel = d.select(2, (c, m) -> c.equals("c2") ? 0L : m);   // chunk 2 has nothing on screen
        assert new ArrayList<>(sel.keySet()).equals(List.of(1L, 3L)) : "the dropped one does not use the budget: " + sel.keySet();
    }

    static void offscreenKept() {
        var d = q(1, 2);
        var sel = d.select(0, (c, m) -> 0L);
        assert sel.isEmpty() && d.size() == 2 : "off-screen entries stay queued: their mark cannot be read again";
        var part = d.select(0, (c, m) -> c.equals("c1") ? m : 0L);
        assert part.size() == 1 && d.size() == 1 : "the chunk that is on screen again is taken, the other waits";
        d.put(2, "c2", 2);
        var split = d.select(0, (c, m) -> 2L);
        assert split.get(2L).mask == 2 && d.q.get(2L).mask == (1L << 32) : "a chunk with some levels on screen is split";
    }

    static void flushEmptiesBeforePass() {
        var d = q(1, 2, 3);
        assert d.select(0, (c, m) -> m).size() == 3 && d.isEmpty();
    }

    static void flushOffKeepsQueue() {
        boolean f = LightQueue.flushOn; int b = LightQueue.budget;
        try {
            LightQueue.flushOn = false; LightQueue.budget = 8;
            LightQueue.queues[0].put(1, "x", 1);
            LightHooks.flush(0);
            assert !LightQueue.queues[0].isEmpty() : "flush off: queue kept";
            LightQueue.flushOn = true; LightQueue.budget = 0;
            LightHooks.flush(0);
            assert !LightQueue.queues[0].isEmpty() : "budget 0: nothing to flush";
        } finally { LightQueue.flushOn = f; LightQueue.budget = b; LightQueue.reset(); }
    }

    static void gateSkipsCleanLevelExceptUncached() {
        assert !LightQueue.refreshSquare(true, false, true) : "clean and cached: skipped";
        assert LightQueue.refreshSquare(true, false, false) : "never cached: refreshed";
        assert LightQueue.refreshSquare(true, true, true) : "marked: refreshed";
        assert LightQueue.refreshSquare(false, false, true) : "gate off: stock";
    }

    static void dirtyReadOnce() {
        var d = new LightQueue.DirtyQueue();
        int[] reads = {0};
        List<Object> chunks = List.of("a", "b", "c");
        LightQueue.collect(d, chunks, c -> { reads[0]++; return 1L << 32; }, c -> (long) c.hashCode());
        assert reads[0] == 3 : "one read per chunk per counter change";
        var sel = new HashMap<>(d.select(0, (c, m) -> m));
        long k = "a".hashCode();
        assert LightQueue.take(sel, k, 0) && !LightQueue.take(sel, k, 0) : "a mark is answered once";
        assert reads[0] == 3 : "answers never reach the engine";
    }

    static void takeConsumesBits() {
        var sel = new HashMap<Long, LightQueue.Entry>();
        sel.put(1L, new LightQueue.Entry("c", (1L << 32) | (1L << 33)));
        assert !LightQueue.take(sel, 1L, 5) && !LightQueue.take(sel, 2L, 0);
        assert LightQueue.take(sel, 1L, 0) && sel.containsKey(1L);
        assert LightQueue.take(sel, 1L, 1) && sel.isEmpty() : "the last bit removes the entry";
        assert LightQueue.key(-3, 7) != LightQueue.key(7, -3) && LightQueue.key(1, 2) == LightQueue.key(1, 2);
    }

    static void queueResetsOnWorldExit() {
        LightQueue.queues[1].put(1, "x", 1); LightQueue.seen[1] = 9; LightQueue.off[1] = true;
        LightQueue.reset();
        assert LightQueue.queues[1].isEmpty() && LightQueue.seen[1] == 0 && !LightQueue.off[1];
    }

    static void newChunkBudgetNearestFirst() {
        int[] xs = {0, 1, 2, 3, 4}, ys = {0, 0, 0, 0, 0};
        int[] p = LightQueue.nearest(xs, ys, 3, 0, 2);
        assert p.length == 2 && p[0] == 3 && p[1] == 2 : "nearest the centre first, ties by order: " + java.util.Arrays.toString(p);
        assert LightQueue.nearest(xs, ys, 3, 0, 9).length == 5;
        assert LightQueue.litThisPass(true, true, false) && !LightQueue.litThisPass(true, false, false) && LightQueue.litThisPass(false, false, false);
    }

    static void backlogDisablesUntilZero() {
        assert !LightQueue.backlogOff(false, 8, 8) && LightQueue.backlogOff(false, 9, 8) : "over the threshold turns it off";
        assert LightQueue.backlogOff(true, 3, 8) && LightQueue.backlogOff(true, 1, 8) : "stays off until none are left";
        assert !LightQueue.backlogOff(true, 0, 8) : "back on at zero";
    }

    static void budgetZeroStock() {
        assert LightQueue.litThisPass(true, false, true) : "off (budget 0 or backlog): every chunk is lit";
        int b = LightQueue.newBudget;
        try {
            LightQueue.newBudget = 0;
            assert LightHooks.gate(true, null, 0) : "budget 0: the check passes through";
            assert !LightHooks.gate(false, null, 0) : "no check: no lighting";
        } finally { LightQueue.newBudget = b; }
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = LightRewrites.budgetCell(FastTest.bytes(LightRewrites.CELL + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        assert LightRewrites.budgetCell(a, cl) == null : "a second pass finds no anchor";
        byte[] g = LightRewrites.gateCell(FastTest.bytes(LightRewrites.CELL + ".class"), cl);
        assert g != null && ZombieMemoTest.verified(g);
        byte[] f = LightRewrites.flushLight(FastTest.bytes(LightRewrites.JNI + ".class"), cl);
        assert f != null && ZombieMemoTest.verified(f);
        byte[] n = LightRewrites.newChunkLight(FastTest.bytes(LightRewrites.JNI + ".class"), cl);
        assert n != null && ZombieMemoTest.verified(n);
        byte[] fn = LightRewrites.newChunkLight(f, cl);
        assert fn != null && ZombieMemoTest.verified(fn) : "both on LightingJNI";
        byte[] other = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert LightRewrites.budgetCell(other, cl) == null && LightRewrites.gateCell(other, cl) == null
            && LightRewrites.flushLight(other, cl) == null && LightRewrites.newChunkLight(other, cl) == null;
    }
}
