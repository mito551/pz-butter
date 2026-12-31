package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Unit tests for G1: ahead-first chunk handoff ordering, urgent bypass, rest frame, and split-screen points. */
final class ChunkPacerOrderTest {
    private ChunkPacerOrderTest() {}

    private record FakeChunk(int wx, int wy) {}

    static void run() {
        urgentBeforeAheadBeforeBehind();
        splitScreenUsesNearestOfTwoPlayers();
        restFrameTruthTable();
        giveBackPreservesEveryChunk();
        backlogLimitDisablesHolding();
        System.out.println("ok chunkPacerOrder");
    }

    static void urgentBeforeAheadBeforeBehind() {
        // Player at (100, 100), driving east (+1, 0) at 80 km/h -> ahead point (120, 100)
        float[] px = {100f}, py = {100f}, ax = new float[1], ay = new float[1], tmp = new float[2];
        ChunkPacer.aheadPoint(100f, 100f, 1f, 0f, 80f, tmp);
        check(Math.abs(tmp[0] - 120f) < 1e-4f && Math.abs(tmp[1] - 100f) < 1e-4f, "80 km/h -> +20 tiles ahead");
        // Speed cap: 200 km/h still caps at 24 tiles
        ChunkPacer.aheadPoint(100f, 100f, 1f, 0f, 200f, tmp);
        check(Math.abs(tmp[0] - 124f) < 1e-4f, "ahead point capped at 24 tiles");
        ax[0] = 120f; ay[0] = 100f;

        FakeChunk behind = new FakeChunk(6, 12);   // centre (52, 100), 48 tiles behind
        FakeChunk ahead = new FakeChunk(18, 12);   // centre (148, 100), 28 tiles from ahead, 48 from player (not urgent)
        FakeChunk urgent = new FakeChunk(12, 12);  // centre (100, 100), 0 tiles from player (urgent <= 32)
        FakeChunk urgent2 = new FakeChunk(14, 12); // centre (116, 100), 16 tiles from player (urgent <= 32)
        List<FakeChunk> list = new ArrayList<>(List.of(behind, ahead, urgent2, urgent));

        int u = ChunkPacer.orderChunks(list, FakeChunk::wx, FakeChunk::wy, px, py, ax, ay, 1, 32);
        check(u == 2, "two urgent chunks, got " + u);
        check(list.get(0) == urgent && list.get(1) == urgent2, "urgent chunks ordered nearest player first");
        check(list.get(2) == ahead && list.get(3) == behind, "non-urgent ordered ahead before behind");
    }

    static void splitScreenUsesNearestOfTwoPlayers() {
        float[] px = {100f, 500f}, py = {100f, 500f};
        float[] ax = {120f, 520f}, ay = {100f, 500f};
        FakeChunk farBoth = new FakeChunk(35, 35);   // (284, 284)
        FakeChunk nearP2 = new FakeChunk(62, 62);    // (500, 500), urgent for P2
        FakeChunk aheadP1 = new FakeChunk(18, 12);   // (148, 100), near P1 ahead
        List<FakeChunk> list = new ArrayList<>(List.of(farBoth, aheadP1, nearP2));

        int u = ChunkPacer.orderChunks(list, FakeChunk::wx, FakeChunk::wy, px, py, ax, ay, 2, 32);
        check(u == 1 && list.get(0) == nearP2, "P2 urgent chunk sorted first");
        check(list.get(1) == aheadP1 && list.get(2) == farBoth, "P1 ahead chunk before midpoint");
    }

    static void restFrameTruthTable() {
        long now = 100_000_000L;
        // Heavy prev join (> 8 ms) with queue <= row -> rest
        check(ChunkPacer.shouldRest(10, 19, 0, false, 9_000_000L, 0L, 0L, now, false), "heavy join triggers rest");
        // Recent scroll (> 0.2 ms within 6 ms) -> rest
        check(ChunkPacer.shouldRest(10, 19, 0, false, 1_000_000L, now - 3_000_000L, 500_000L, now, false), "recent scroll triggers rest");
        // Stale scroll (> 6 ms ago) -> no rest
        check(!ChunkPacer.shouldRest(10, 19, 0, false, 1_000_000L, now - 7_000_000L, 500_000L, now, false), "stale scroll does not rest");
        // Back-to-back rest forbidden
        check(!ChunkPacer.shouldRest(10, 19, 0, false, 9_000_000L, 0L, 0L, now, true), "no two rest frames in a row");
        // Urgent chunk blocks rest
        check(!ChunkPacer.shouldRest(10, 19, 0, true, 9_000_000L, 0L, 0L, now, false), "urgent chunk blocks rest");
        // Queue > 1 row blocks rest
        check(!ChunkPacer.shouldRest(20, 19, 0, false, 9_000_000L, 0L, 0L, now, false), "queue > row blocks rest");
        // Queue > backlogLimit blocks rest
        check(!ChunkPacer.shouldRest(12, 19, 10, false, 9_000_000L, 0L, 0L, now, false), "queue > backlogLimit blocks rest");
    }

    static void giveBackPreservesEveryChunk() {
        var q = new java.util.ArrayDeque<FakeChunk>();
        Set<FakeChunk> orig = new HashSet<>();
        for (int i = 0; i < 12; i++) {
            FakeChunk c = new FakeChunk(i * 3, i * 2);
            q.offer(c);
            orig.add(c);
        }
        List<FakeChunk> drained = new ArrayList<>();
        while (!q.isEmpty()) drained.add(q.poll());
        float[] px = {100f}, py = {100f};
        ChunkPacer.orderChunks(drained, FakeChunk::wx, FakeChunk::wy, px, py, px, py, 1, 32);
        for (FakeChunk c : drained) q.offer(c);
        check(q.size() == orig.size() && new HashSet<>(q).equals(orig), "give-back preserves exact chunk membership");
    }

    static void backlogLimitDisablesHolding() {
        ChunkPacer.resetForTest();
        try {
            ChunkPacer.backlogLimit = 12;
            check(ChunkPacer.hold(1, 10, 19, 5_000_000L, 2_000_000L, 4, 3_000_000L), "holds below backlogLimit");
            check(!ChunkPacer.hold(1, 13, 19, 5_000_000L, 2_000_000L, 4, 3_000_000L), "backlogLimit disables holding");
        } finally {
            ChunkPacer.resetForTest();
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
