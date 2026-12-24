package pzbutter;

import zombie.iso.IsoGridSquare;
import zombie.iso.LosUtil.TestResults;

/** lightVisionOnce (SPEC 1118): the kept answers live only inside one updateChunk, and the ten questions of a square end as without them. */
final class LightTest {

    static void run() throws Exception {
        boolean wasOn = LightingPatches.guard.on;
        LightingPatches.guard.on = true;
        try {
            onlyInsideTheUpdate();
            sameAnswersAsTheGame();
        } finally {
            LightingPatches.guard.on = wasOn;
        }
        guardBypass();
        settingsTemplate();
    }

    private static void ok(String what, boolean cond) {
        if (!cond) {
            throw new AssertionError(what);
        }
    }

    private static IsoGridSquare square(int x, int y, int z) throws Exception {
        IsoGridSquare s = (IsoGridSquare) ModScanTest.unsafe().allocateInstance(IsoGridSquare.class);
        s.x = x; s.y = y; s.z = z;
        return s;
    }

    private static TestResults get(IsoGridSquare s, int dx, int dy) { return LightingPatches.memoGet(s, dx, dy, 0, false, false); }

    private static void put(IsoGridSquare s, int dx, int dy, TestResults r) { LightingPatches.memoStore(s, dx, dy, 0, false, false, r); }

    private static void onlyInsideTheUpdate() throws Exception {
        IsoGridSquare a = square(-24, 16, 0), b = square(-25, 15, 0), out = square(-26, 16, 0), up = square(-24, 16, 1);   // chunk -3, 2
        put(a, 1, 0, TestResults.Blocked);
        ok("nothing kept outside", get(a, 1, 0) == null);
        LightingPatches.windowBegin(-3, 2);
        ok("starts empty", get(a, 1, 0) == null);
        for (TestResults r : TestResults.values()) { put(a, 1, 0, r); ok("each answer comes back: " + r, get(a, 1, 0) == r); }
        put(b, 1, 0, TestResults.Clear);
        ok("a square around the chunk has its own", get(b, 1, 0) == TestResults.Clear && get(a, 1, 0) == TestResults.ClearThroughClosedDoor);
        ok("so has each direction", get(a, -1, 0) == null && get(a, 1, 1) == null);
        put(a, 0, 1, null);
        ok("no answer, nothing kept", get(a, 0, 1) == null);
        put(out, 1, 0, TestResults.Blocked);
        ok("two squares away: the game's", get(out, 1, 0) == null);
        put(a, 2, 0, TestResults.Blocked);
        ok("two steps: the game's", get(a, 2, 0) == null && get(a, -1, 1) == null);
        LightingPatches.memoStore(a, 1, -1, 0, true, false, TestResults.Blocked);
        LightingPatches.memoStore(a, 0, -1, 0, false, true, TestResults.Blocked);
        LightingPatches.memoStore(a, 0, 0, 1, true, false, TestResults.Blocked);
        ok("corner, open-door and height questions are the game's", get(a, 1, -1) == null && get(a, 0, -1) == null && get(a, 0, 0) == null);
        TestResults[] other = {TestResults.Blocked};
        Thread t = new Thread(() -> { other[0] = get(a, 1, 0); LightingPatches.windowBegin(5, 5); put(a, 0, 1, TestResults.Blocked); LightingPatches.windowEnd(); });
        t.start(); t.join();
        ok("another thread neither reads, writes nor ends it", other[0] == null && get(a, 0, 1) == null && get(a, 1, 0) == TestResults.ClearThroughClosedDoor);
        ok("the next level starts empty", get(up, 1, 0) == null && get(a, 1, 0) == null);
        put(a, 1, 0, TestResults.Blocked);
        LightingPatches.windowEnd();
        ok("the end closes it", get(a, 1, 0) == null);
        LightingPatches.windowBegin(-3, 2);
        ok("and the next update starts empty", get(a, 1, 0) == null);
        LightingPatches.windowEnd();
        LightingPatches.windowEnd();
    }

    /** The game's order of questions (testVisionAdjacent, DoDiagnalCheck) over random plain answers. */
    private static final int W = 10;
    private static TestResults[] plain;
    private static IsoGridSquare[] grid;
    private static int asked;

    private static TestResults vision(int i, int dx, int dy, boolean corners) {
        TestResults known = LightingPatches.memoGet(grid[i], dx, dy, 0, corners, false);
        if (known != null) return known;
        TestResults r;
        if (corners && dx != 0 && dy != 0) {
            r = diagonal(i, dx, dy);
            int x = i % W + dx, y = i / W + dy;
            if (r != TestResults.Blocked && x >= 0 && y >= 0 && x < W && y < W) r = diagonal(y * W + x, -dx, -dy);
        } else { asked++; r = plain[i * 9 + dy * 3 + dx + 4]; }
        LightingPatches.memoStore(grid[i], dx, dy, 0, corners, false, r);
        return r;
    }

    private static TestResults diagonal(int i, int dx, int dy) {
        TestResults a = vision(i, dx, 0, false);
        if (a == TestResults.Blocked) return a;
        TestResults b = vision(i, 0, dy, false);
        if (b == TestResults.Blocked) return b;
        return a != TestResults.ClearThroughWindow && b != TestResults.ClearThroughWindow ? vision(i, dx, dy, false) : TestResults.ClearThroughWindow;
    }

    private static TestResults[] chunk() {
        TestResults[] out = new TestResults[64 * 8];
        int n = 0;
        for (int y = 1; y <= 8; y++) for (int x = 1; x <= 8; x++)
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) if (dx != 0 || dy != 0) out[n++] = vision(y * W + x, dx, dy, true);
        return out;
    }

    private static void sameAnswersAsTheGame() throws Exception {
        java.util.Random r = new java.util.Random(7);
        plain = new TestResults[W * W * 9];
        grid = new IsoGridSquare[W * W];
        for (int i = 0; i < grid.length; i++) grid[i] = square(8 * 1700 - 1 + i % W, 8 * 390 - 1 + i / W, 0);
        for (int round = 0; round < 200; round++) {
            int walls = r.nextInt(12);
            for (int i = 0; i < plain.length; i++) plain[i] = r.nextInt(12) < walls ? TestResults.values()[r.nextInt(5)] : TestResults.Clear;
            asked = 0;
            TestResults[] game = chunk();
            int alone = asked;
            asked = 0;
            LightingPatches.windowBegin(1700, 390);
            TestResults[] ours = chunk();
            LightingPatches.windowEnd();
            ok("same answers in round " + round, java.util.Arrays.equals(game, ours));
            ok("each question once: " + asked + " of " + alone, asked <= W * W * 8 && (walls > 0 || alone > 3 * asked / 2));
        }
    }

    // ---- guard off (template default): the windows do not open ----
    private static void guardBypass() throws Exception {
        SelfTest.load("enabled=true\n");
        LightingPatches.guard.arm();
        ok("template default off", !LightingPatches.guard.on);

        IsoGridSquare a = square(0, 0, 0);
        LightingPatches.windowBegin(0, 0);
        put(a, 1, 0, TestResults.Clear);
        ok("switched off: nothing kept", get(a, 1, 0) == null);
        LightingPatches.windowEnd();
    }

    private static void settingsTemplate() throws Exception {
        SelfTest.load("enabled=true\nlightVisionOnce=true\n");
        LightingPatches.guard.arm();
        ok("template on", LightingPatches.guard.on);
        SelfTest.load("enabled=true\n");
        LightingPatches.guard.arm();
        ok("reload back to off", !LightingPatches.guard.on);
    }

    private LightTest() {
    }
}
