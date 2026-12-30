package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class CenterFirstTest {
    private CenterFirstTest() {}

    static void run() throws Exception {
        nearestFirstOrder();
        nearLoadedRadius3();
        entryRadiusFilter();
        pollDefersFarChunks();
        centerFirstMpInert();
        centerFirstJoin();
        centerFirstResetsOnWorldExit();
        rewrites();
    }

    static void nearestFirstOrder() {
        for (int w : new int[] {7, 19, 25}) {
            for (int cx : new int[] {0, w / 2, w - 1}) {
                int[] o = CenterFirst.order(w, cx, w / 2);
                assert o.length == w * w;
                Set<Integer> seen = new HashSet<>();
                long prev = -1; int prevIdx = -1;
                for (int c : o) {
                    assert seen.add(c);
                    long dx = c % w - cx, dy = c / w - w / 2, d = dx * dx + dy * dy;
                    assert d >= prev : "non-decreasing distance";
                    if (d == prev) assert c > prevIdx : "ties keep the stock row order";
                    prev = d; prevIdx = c;
                }
                assert o[0] == (w / 2) * w + cx : "the centre first";
            }
        }
    }

    static void nearLoadedRadius3() {
        Set<Long> got = new HashSet<>();
        for (int dy = -3; dy <= 3; dy++) for (int dx = -3; dx <= 3; dx++) got.add(CenterFirst.key(100 + dx, 200 + dy));
        assert CenterFirst.nearLoaded(100, 200, 3, (x, y) -> true, (x, y) -> got.contains(CenterFirst.key(x, y)));
        got.remove(CenterFirst.key(103, 203));
        assert !CenterFirst.nearLoaded(100, 200, 3, (x, y) -> true, (x, y) -> got.contains(CenterFirst.key(x, y))) : "a corner missing";
        assert CenterFirst.nearLoaded(100, 200, 3, (x, y) -> !(x == 103 && y == 203), (x, y) -> got.contains(CenterFirst.key(x, y))) : "an invalid chunk need not load";
        assert !CenterFirst.nearLoaded(100, 200, 3, (x, y) -> false, (x, y) -> true) : "an invalid centre never passes";
    }

    static void entryRadiusFilter() {
        assert CenterFirst.entryKeep(0, 0, 0) && !CenterFirst.entryKeep(1, 0, 0);
        assert CenterFirst.entryKeep(-3, 3, 3) && !CenterFirst.entryKeep(4, 0, 3) && !CenterFirst.entryKeep(0, -4, 3);
    }

    static void pollDefersFarChunks() {
        boolean on = CenterFirst.on; var poll = CenterFirst.poll; var add = CenterFirst.add; var coords = CenterFirst.coords; int r = CenterFirst.entryRadius;
        List<long[]> queue = new ArrayList<>();
        try {
            CenterFirst.on = true; CenterFirst.entryRadius = 1;
            CenterFirst.cx = 10; CenterFirst.cy = 10; CenterFirst.haveCenter = true;
            CenterFirst.poll = () -> queue.isEmpty() ? null : queue.remove(0);
            CenterFirst.add = c -> queue.add((long[]) c);
            CenterFirst.coords = c -> CenterFirst.key((int) ((long[]) c)[0], (int) ((long[]) c)[1]);
            for (int[] p : new int[][] {{10, 10}, {14, 10}, {11, 9}, {10, 13}, {9, 11}}) queue.add(new long[] {p[0], p[1]});
            CenterFirst.enteredEarly = false; CenterFirst.entryDone = false;
            assert ((long[]) CenterFirst.pollLoad())[0] == 10 : "stock before an early entry";
            queue.add(0, new long[] {10, 10});
            CenterFirst.enteredEarly = true;
            List<Long> kept = new ArrayList<>();
            for (Object c; (c = CenterFirst.pollLoad()) != null; ) kept.add(((long[]) c)[0] * 100 + ((long[]) c)[1]);
            assert kept.equals(List.of(1010L, 1109L, 911L)) : kept;
            assert queue.size() == 2 && queue.get(0)[0] == 14 && queue.get(1)[1] == 13 : "the far ones went back in order";
            assert CenterFirst.entryDone;
            assert CenterFirst.pollLoad() != null : "stock after the entry";
        } finally {
            CenterFirst.on = on; CenterFirst.poll = poll; CenterFirst.add = add; CenterFirst.coords = coords; CenterFirst.entryRadius = r; CenterFirst.reset();
        }
    }

    static void centerFirstMpInert() {
        boolean on = CenterFirst.on; var mp = CenterFirst.mp;
        try {
            CenterFirst.on = true; CenterFirst.mp = () -> true;
            CenterFirst.centerSet();
            assert !CenterFirst.haveCenter : "multiplayer: no centre";
            var pos = new zombie.iso.Vector2[] {new zombie.iso.Vector2(-1, -1), new zombie.iso.Vector2(-1, -1)};
            CenterFirst.comparatorFill(pos);
            assert pos[0].x == -1.0f && pos[0].y == -1.0f : "stock order";
        } finally { CenterFirst.on = on; CenterFirst.mp = mp; CenterFirst.reset(); }
    }

    /** A server: only with centerFirstJoin, and then the loading screen lets go when the near chunks did. */
    static void centerFirstJoin() throws Exception {
        boolean on = CenterFirst.on, join = CenterFirst.join;
        var mp = CenterFirst.mp;
        var valid = CenterFirst.valid; var coords = CenterFirst.coords; var loaded = CenterFirst.loadedNow;
        int players = zombie.iso.IsoChunkMap.worldXa;
        try {
            CenterFirst.on = CenterFirst.join = true;
            CenterFirst.mp = () -> true;
            zombie.iso.IsoChunkMap.worldXa = 807;
            CenterFirst.centerSet();
            assert CenterFirst.haveCenter && CenterFirst.cx == 100 : "the spawn the server sent";
            var ws = (zombie.iso.WorldStreamer) ModScanTest.unsafe().allocateInstance(zombie.iso.WorldStreamer.class);
            CenterFirst.enteredEarly = true;
            assert !CenterFirst.screenBusy(ws) : "the far chunks do not hold the screen";
            CenterFirst.reset();   // C-572: the first wait ended before a request was out; the screen asks for the near chunks itself
            CenterFirst.cx = CenterFirst.cy = 100; CenterFirst.haveCenter = true;
            CenterFirst.valid = (x, y) -> true;
            CenterFirst.coords = c -> (Long) c;
            var in = new ArrayList<Object>();
            CenterFirst.loadedNow = () -> in;
            for (String q : new String[] {"jobQueue", "chunkRequests0"}) { var f = zombie.iso.WorldStreamer.class.getDeclaredField(q); f.setAccessible(true); f.set(ws, new java.util.concurrent.ConcurrentLinkedQueue<>(List.of(new Object()))); }
            assert ws.isBusy() && CenterFirst.screenBusy(ws) && !CenterFirst.enteredEarly : "no chunk yet: the screen stays";
            for (int y = 97; y <= 103; y++) for (int x = 97; x <= 103; x++) if (x != 103 || y != 103) in.add(CenterFirst.key(x, y));
            assert CenterFirst.screenBusy(ws) : "one near chunk is missing";
            in.add(CenterFirst.key(103, 103));
            assert !CenterFirst.screenBusy(ws) && CenterFirst.enteredEarly : "all near chunks are in";
            in.clear();
            assert !CenterFirst.screenBusy(ws) : "once let go, it stays so";
            CenterFirst.mp = () -> false;
            assert CenterFirst.screenBusy(ws) : "single player: the game's own answer";
            CenterFirst.mp = () -> true;
            for (String q : new String[] {"jobQueue", "jobList"}) { var f = zombie.iso.WorldStreamer.class.getDeclaredField(q); f.setAccessible(true); f.set(ws, q.equals("jobList") ? new java.util.Stack<>() : new java.util.concurrent.ConcurrentLinkedQueue<>()); }
            CenterFirst.enteredEarly = false;   // the streamer looks idle while the near chunks are still on their way
            assert !ws.isBusy() && CenterFirst.loadBusy(ws) && CenterFirst.loadBusy(ws) : "idle for a moment is not done";
            CenterFirst.idleSince = System.nanoTime() - CenterFirst.IDLE_NS;
            assert !CenterFirst.loadBusy(ws) && !CenterFirst.screenBusy(ws) && !CenterFirst.enteredEarly : "idle for good: the game goes on";
            CenterFirst.idleSince = 0;
            CenterFirst.mp = () -> false;
            assert !CenterFirst.loadBusy(ws) : "single player: idle is done";
            CenterFirst.mp = () -> true;
            CenterFirst.valid = (x, y) -> false;
            assert !CenterFirst.loadBusy(ws) : "no land at the centre: nothing to wait for";
            CenterFirst.valid = (x, y) -> true;
            for (int y = 97; y <= 103; y++) for (int x = 97; x <= 103; x++) in.add(CenterFirst.key(x, y));
            assert !CenterFirst.loadBusy(ws) && CenterFirst.enteredEarly : "idle and the near ones are in: that is the early entry too";
            CenterFirst.join = false;
            CenterFirst.centerSet();
            assert !CenterFirst.haveCenter && !CenterFirst.enteredEarly && CenterFirst.idleSince == 0 : "without the key the game's own wait";
            { var f = zombie.iso.WorldStreamer.class.getDeclaredField("jobQueue"); f.setAccessible(true); f.set(ws, new java.util.concurrent.ConcurrentLinkedQueue<>(List.of(new Object()))); }
            assert CenterFirst.screenBusy(ws) : "without the key the game's own answer";
        } finally {
            CenterFirst.valid = valid; CenterFirst.coords = coords; CenterFirst.loadedNow = loaded;
            CenterFirst.on = on; CenterFirst.join = join; CenterFirst.mp = mp; zombie.iso.IsoChunkMap.worldXa = players; CenterFirst.reset(); }
    }

    static void centerFirstResetsOnWorldExit() {
        boolean on = CenterFirst.on;
        try {
            CenterFirst.on = true;
            CenterFirst.cx = 5; CenterFirst.cy = 6; CenterFirst.haveCenter = true; CenterFirst.enteredEarly = true; CenterFirst.entryDone = true;
            var pos = new zombie.iso.Vector2[] {new zombie.iso.Vector2(-1, -1), new zombie.iso.Vector2(-1, -1), new zombie.iso.Vector2(-1, -1), new zombie.iso.Vector2(-1, -1)};
            CenterFirst.comparatorFill(pos);
            assert pos[0].x == 44.0f && pos[0].y == 52.0f : "the centre of the centre chunk";
            pos[1].x = 3;
            pos[0].x = -1; pos[0].y = -1;
            CenterFirst.comparatorFill(pos);
            assert pos[0].x == -1.0f : "a player position keeps stock";
            CenterFirst.reset();
            assert !CenterFirst.haveCenter && !CenterFirst.enteredEarly && !CenterFirst.entryDone;
        } finally { CenterFirst.on = on; CenterFirst.reset(); }
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = StreamRewrites.centerWorld(FastTest.bytes(StreamRewrites.ISOWORLD + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = StreamRewrites.centerComparator(FastTest.bytes(StreamRewrites.COMPARATOR + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = StreamRewrites.centerHandoff(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] d = StreamRewrites.centerLighting(FastTest.bytes(StreamRewrites.LIGHTING + ".class"), cl);
        assert d != null && ZombieMemoTest.verified(d);
        byte[] s = StreamRewrites.centerScreen(FastTest.bytes("zombie/gameStates/GameLoadingState.class"), cl);
        assert s != null && ZombieMemoTest.verified(s);
        byte[] other = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert StreamRewrites.centerWorld(other, cl) == null && StreamRewrites.centerComparator(other, cl) == null && StreamRewrites.centerHandoff(other, cl) == null && StreamRewrites.centerLighting(other, cl) == null;
    }
}
