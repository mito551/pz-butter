package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** SquareDefer: the gate that queues other mods' square and chunk handlers, and every path out of the queue. */
public final class SquareDeferTest {
    private SquareDeferTest() {}

    public static void run() {
        offPasses();
        defersSquare();
        generatorAndThreadPass();
        dispatchedItemPasses();
        nestedArrivalsQueue();
        chunkTailRunsLast();
        nearestFirst();
        deadItemsNotRun();
        exitFlush();
        deferOnFootTrue();
        enterWorldDrainsAll();
        entryFlushRunsNestedInline();
        mainMenuClears();
        arrivalGateHolds();
        tripFlushesAndPasses();
        sweepDropsUnloaded();
        lmdBlocks();
        timingLine();
        newChunkRunsWhenItLeaves();
        oldChunkIsStillDropped();
        serverRunsWaitingSquaresBeforeAChunkIsWritten();
        saveRunsNewChunksOnly();
        slowFramesStillDrain();
        reset();
    }

    // ---- the fake engine ----

    static final class Ch {
        final int wx, wy;
        boolean fresh;
        Ch(int wx, int wy) { this.wx = wx; this.wy = wy; }
    }

    static final class Sq {
        final String name;
        int x, y;
        Ch chunk;
        boolean gen;
        Sq(String name, int x, int y, Ch chunk) { this.name = name; this.x = x; this.y = y; this.chunk = chunk; }
        @Override public String toString() { return name; }
    }

    static final class FakeWorld extends SquareDefer.World {
        final Map<Long, Ch> loaded = new HashMap<>();
        final List<String> ran = new ArrayList<>();
        Runnable onDispatch;
        boolean owner = true, hasPlayer = true, inVehicle = true, paused, server;

        @Override boolean server() { return server; }
        double px, py;
        int fpsCap;

        long key(int wx, int wy) { return wx * 1_000_000L + wy; }

        void load(Ch c) { loaded.put(key(c.wx, c.wy), c); }

        @Override boolean ownerThread() { return owner; }
        @Override Object chunkOf(Object square) { return ((Sq) square).chunk; }
        @Override int sx(Object square) { return ((Sq) square).x; }
        @Override int sy(Object square) { return ((Sq) square).y; }
        @Override boolean hasGenerator(Object square) { return ((Sq) square).gen; }
        @Override int cwx(Object chunk) { return ((Ch) chunk).wx; }
        @Override int cwy(Object chunk) { return ((Ch) chunk).wy; }
        @Override Object loadedChunk(int wx, int wy) { return loaded.get(key(wx, wy)); }
        @Override boolean newChunk(Object c) { return ((Ch) c).fresh; }
        @Override boolean hasPlayer() { return hasPlayer; }
        @Override double px() { return px; }
        @Override double py() { return py; }
        @Override boolean inVehicle() { return inVehicle; }
        @Override boolean paused() { return paused; }
        @Override int gameFpsCap() { return fpsCap; }

        @Override void dispatch(String event, Object item) {
            ran.add(event + ":" + item);
            if (onDispatch != null) onDispatch.run();
        }
    }

    static FakeWorld fake;
    static long now;
    static long step;

    /** A clock that moves 100 ns per read, so a budget of a few ms never runs out inside a test. */
    static void reset() {
        reset(100);
    }

    static void reset(long stepNs) {
        fake = new FakeWorld();
        SquareDefer.world = fake;
        SquareDefer.lmdActive = () -> false;
        SquareDefer.deferOnFoot = true;
        SquareDefer.maxBudgetMs = 4;
        SquareDefer.minFpsSetting = 0;
        SquareDefer.guard.on = true;
        SquareDefer.guard.rearm();
        SquareDefer.clock = () -> { long r = now; now += stepNs; return r; };
        now = 1_000_000_000L;
        step = stepNs;
        SquareDefer.mainMenu();
        SquareDefer.guard.on = true;   // not rearm(): that reads the settings file, where this key is off
    }

    static void world() {
        reset();
        SquareDefer.onEvent1("OnGameStart");
    }

    static void tick() { SquareDefer.onEvent("OnTick", null); }

    /** Steps the scheduler up to the maximum, as two seconds of fast frames would. */
    static void prime() {
        SquareDefer.sched.observe(5);   // the floor: with none, every frame looks slow and the budget stays at zero
        for (int i = 0; i < 10; i++) SquareDefer.sched.budget(false, true, 5, 0, 0, SquareDefer.maxBudgetMs, SquareDefer.ARRIVAL_GATE);
    }

    static Ch chunk(int wx, int wy) {
        Ch c = new Ch(wx, wy);
        fake.load(c);
        return c;
    }

    static Sq square(String name, int x, int y, Ch c) { return new Sq(name, x, y, c); }

    // ---- the tests ----

    static void offPasses() {
        reset();
        SquareDefer.guard.on = false;
        Sq s = square("s", 0, 0, chunk(0, 0));
        assert !SquareDefer.onEvent("LoadGridsquare", s) : "off hands the square to the engine";
        assert SquareDefer.q.depth == 0 : "and queues nothing, depth " + SquareDefer.q.depth;
    }

    static void defersSquare() {
        world();
        Sq s = square("s", 0, 0, chunk(0, 0));
        assert SquareDefer.onEvent("LoadGridsquare", s) : "a square in a driving world is deferred";
        assert SquareDefer.q.depth == 1 : "depth " + SquareDefer.q.depth;
    }

    static void generatorAndThreadPass() {
        world();
        Ch c = chunk(0, 0);
        Sq gen = square("gen", 0, 0, c);
        gen.gen = true;
        assert !SquareDefer.onEvent("LoadGridsquare", gen) : "a generator square runs at once";
        Sq s = square("s", 0, 0, c);
        fake.owner = false;
        assert !SquareDefer.onEvent("LoadGridsquare", s) : "another thread runs at once";
        assert SquareDefer.q.depth == 0 : "nothing queued, depth " + SquareDefer.q.depth;
    }

    static void dispatchedItemPasses() {
        world();
        Sq s = square("s", 0, 0, chunk(0, 0));
        SquareDefer.dispatching = s;
        assert !SquareDefer.onEvent("LoadGridsquare", s) : "the item the drain is running goes through";
        SquareDefer.dispatching = null;
    }

    static void nestedArrivalsQueue() {
        world();
        Ch c = chunk(0, 0);
        Sq first = square("first", 0, 0, c);
        Sq other = square("other", 1, 0, c);
        boolean[] nested = new boolean[1];
        fake.onDispatch = () -> {
            if (nested[0]) return;                        // only the first dispatch loads a square of its own
            nested[0] = SquareDefer.onEvent("LoadGridsquare", other);
        };
        SquareDefer.onEvent("LoadGridsquare", first);
        prime();
        tick();
        assert nested[0] : "a square another handler loads is deferred, not run inside the drain";
        assert fake.ran.get(0).equals("LoadGridsquare:first") : "the first square ran, got " + fake.ran;
        assert SquareDefer.q.depth == 1 : "the nested square is queued for the next tick, depth " + SquareDefer.q.depth;
    }

    static void chunkTailRunsLast() {
        world();
        Ch c = chunk(0, 0);
        Sq s1 = square("s1", 0, 0, c), s2 = square("s2", 1, 0, c);
        SquareDefer.onEvent("LoadGridsquare", s1);
        SquareDefer.onEvent("LoadGridsquare", s2);
        assert SquareDefer.onEvent("LoadChunk", c) : "a chunk is deferred too";
        prime();
        tick();
        assert fake.ran.equals(List.of("LoadGridsquare:s1", "LoadGridsquare:s2", "LoadChunk:" + c)) : "squares then chunk, got " + fake.ran;
    }

    static void nearestFirst() {
        world();
        fake.px = 4;
        fake.py = 4;
        Sq near = square("near", 0, 0, chunk(0, 0));
        Sq mid = square("mid", 80, 4, chunk(10, 0));
        Sq far = square("far", 320, 4, chunk(40, 0));
        SquareDefer.onEvent("LoadGridsquare", far);
        SquareDefer.onEvent("LoadGridsquare", mid);
        SquareDefer.onEvent("LoadGridsquare", near);
        prime();
        tick();
        assert fake.ran.equals(List.of("LoadGridsquare:near", "LoadGridsquare:mid", "LoadGridsquare:far"))
                : "nearest chunk first, then the ones behind it, got " + fake.ran;
    }

    static void deadItemsNotRun() {
        world();
        Ch c = chunk(0, 0);
        Sq a = square("a", 0, 0, c), b = square("b", 1, 0, c);
        SquareDefer.onEvent("LoadGridsquare", a);
        SquareDefer.onEvent("LoadGridsquare", b);
        fake.loaded.clear();                                  // the chunk unloads before the drain
        prime();
        tick();
        assert fake.ran.isEmpty() : "nothing from an unloaded chunk runs, got " + fake.ran;
        assert SquareDefer.dropped == 2 : "both counted dropped, got " + SquareDefer.dropped;
        assert SquareDefer.q.depth == 0 : "and gone, depth " + SquareDefer.q.depth;

        world();
        Ch old = chunk(0, 0);
        Sq movedSq = square("moved", 0, 0, old);
        old = null;
        SquareDefer.onEvent("LoadGridsquare", movedSq);
        movedSq.chunk = chunk(5, 5);                           // recycled into a chunk that has already loaded
        prime();
        tick();
        assert fake.ran.isEmpty() : "a square that moved chunks does not run, got " + fake.ran;
        assert SquareDefer.moved == 1 : "counted moved, got " + SquareDefer.moved;
    }

    static void exitFlush() {
        world();
        SquareDefer.deferOnFoot = false;
        Sq near = square("near", 8, 8, chunk(1, 1));
        Sq far = square("far", 400, 400, chunk(50, 50));
        SquareDefer.onEvent("LoadGridsquare", near);
        SquareDefer.onEvent("LoadGridsquare", far);
        fake.hasPlayer = true;
        fake.px = 8;
        fake.py = 8;
        fake.inVehicle = false;                                // stepped out: the near squares run now, unlimited
        SquareDefer.maxBudgetMs = 1;
        tick();
        assert fake.ran.equals(List.of("LoadGridsquare:near")) : "the near bucket ran in one tick, got " + fake.ran;
        assert SquareDefer.q.depth == 1 : "the far square still waits, depth " + SquareDefer.q.depth;
    }

    static void deferOnFootTrue() {
        world();
        SquareDefer.deferOnFoot = true;
        fake.inVehicle = false;
        fake.hasPlayer = true;
        Sq s = square("s", 0, 0, chunk(0, 0));
        assert SquareDefer.onEvent("LoadGridsquare", s) : "on foot with deferOnFoot the square is deferred";
        prime();
        tick();
        assert fake.ran.equals(List.of("LoadGridsquare:s")) : "and runs on the next tick, got " + fake.ran;
    }

    static void enterWorldDrainsAll() {
        reset();
        // rearm() leaves the gate armed while no world is in game, so the load's squares queue and enterWorld drains
        // them; this is that armed state (the test cannot call rearm(), which reads the settings file)
        SquareDefer.smoothing = SquareDefer.deferring = true;
        Ch c = chunk(0, 0);
        for (int i = 0; i < 500; i++) {
            Sq s = square("s" + i, i % 8, i / 8, c);
            SquareDefer.onEvent("LoadGridsquare", s);
        }
        assert SquareDefer.q.depth == 500 : "queued before the world starts, depth " + SquareDefer.q.depth;
        SquareDefer.onEvent1("OnGameStart");
        assert SquareDefer.q.depth == 0 : "the starting area is drained on entry, depth " + SquareDefer.q.depth;
        assert fake.ran.size() == 500 : "all 500 ran, got " + fake.ran.size();
        assert SquareDefer.inGame : "and the world is in game";
    }

    /** The unlimited entry flush has no per-pass chunk check: a square a handler loads there runs inline, not queued into the same pass. */
    static void entryFlushRunsNestedInline() {
        reset();
        SquareDefer.smoothing = SquareDefer.deferring = true;
        Ch c = chunk(0, 0);
        SquareDefer.onEvent("LoadGridsquare", square("first", 0, 0, c));
        int[] nested = {0, 0};   // loaded, deferred
        fake.onDispatch = () -> {
            if (nested[0] >= 1000) return;   // a self-feeding chain, capped so a regression fails instead of hanging
            nested[0]++;
            if (SquareDefer.onEvent("LoadGridsquare", square("n" + nested[0], nested[0] % 8, 0, c))) nested[1]++;
        };
        SquareDefer.onEvent1("OnGameStart");
        assert nested[0] == 1 && nested[1] == 0 : "the nested square ran inline, loaded " + nested[0] + ", deferred " + nested[1];
        assert SquareDefer.q.depth == 0 && SquareDefer.deferring : "nothing left queued, and deferral is back on after the flush";
    }

    static void mainMenuClears() {
        world();
        SquareDefer.onEvent("LoadGridsquare", square("s", 0, 0, chunk(0, 0)));
        SquareDefer.dispatching = null;
        SquareDefer.onEvent1("OnMainMenuEnter");
        assert SquareDefer.q.depth == 0 && SquareDefer.dispatching == null : "the menu clears the queue and the dispatch";
        assert !SquareDefer.inGame : "and leaves the game";
        SquareDefer.guard.on = true;
        tick();
        assert fake.ran.isEmpty() : "the next tick runs nothing, got " + fake.ran;
    }

    static void newChunkRunsWhenItLeaves() {
        world();
        Ch c = chunk(5, 5);
        c.fresh = true;
        assert SquareDefer.onEvent("LoadGridsquare", square("n", 40, 40, c));
        SquareDefer.leaving(c);
        assert fake.ran.equals(List.of("LoadGridsquare:n")) && SquareDefer.q.depth == 0 : "ran " + fake.ran;
        assert SquareDefer.deferring : "and the gate goes on queueing";
    }

    /** C-465: a server sends a chunk only after the handlers that wait for it ran; a client's hot save does not hurry them. */
    static void serverRunsWaitingSquaresBeforeAChunkIsWritten() {
        world();
        Ch a = chunk(5, 5), b = chunk(6, 5);
        SquareDefer.onEvent("LoadGridsquare", square("a", 40, 40, a));
        SquareDefer.onEvent("LoadGridsquare", square("b", 48, 40, b));
        SquareDefer.written(a);
        assert fake.ran.isEmpty() : "not a server: nothing is hurried, ran " + fake.ran;
        fake.server = true;
        fake.owner = false;
        SquareDefer.written(a);
        assert fake.ran.isEmpty() : "a save thread runs no Lua";
        fake.owner = true;
        SquareDefer.written(a);
        assert fake.ran.equals(List.of("LoadGridsquare:a")) && SquareDefer.q.depth == 1 : "only that chunk, ran " + fake.ran;
        SquareDefer.written(a);
        assert fake.ran.size() == 1 : "once";
    }

    static void oldChunkIsStillDropped() {
        world();
        Ch c = chunk(5, 5);
        assert SquareDefer.onEvent("LoadGridsquare", square("o", 40, 40, c));
        SquareDefer.leaving(c);
        assert fake.ran.isEmpty() : "its events fire again at the next load, ran " + fake.ran;
    }

    static void saveRunsNewChunksOnly() {
        world();
        Ch a = chunk(5, 5), b = chunk(6, 5);
        a.fresh = true;
        SquareDefer.onEvent("LoadGridsquare", square("a", 40, 40, a));
        SquareDefer.onEvent("LoadGridsquare", square("b", 48, 40, b));
        SquareDefer.onEvent1("OnSave");
        assert fake.ran.equals(List.of("LoadGridsquare:a")) && SquareDefer.q.depth == 1 : "ran " + fake.ran;
    }

    /** Uneven frames: one fast frame in four holds the scheduler's own budget near zero. */
    static void slowFramesStillDrain() {
        world();
        Ch c = chunk(0, 0);
        tick();
        for (int i = 0; i < 200; i++) { now += (i % 4 == 0 ? 5 : 12) * 1_000_000L; tick(); }
        fake.onDispatch = () -> now += 50_000;   // 0.05 ms an item
        for (int i = 0; i < 100; i++) SquareDefer.onEvent("LoadGridsquare", square("s" + i, i % 8, i / 8, c));
        for (int i = 0; i < 40 && SquareDefer.q.depth > 0; i++) { now += 12_000_000L; tick(); }
        assert SquareDefer.q.depth == 0 : "100 squares are done within 40 frames, left " + SquareDefer.q.depth;
    }

    static void arrivalGateHolds() {
        world();
        Ch c = chunk(0, 0);
        for (int i = 0; i < 256; i++) SquareDefer.onEvent("LoadGridsquare", square("s" + i, i % 8, i / 8, c));
        tick();
        assert fake.ran.isEmpty() : "a burst of 256 arrivals drains nothing, got " + fake.ran.size();
        assert SquareDefer.q.depth == 256 : "and the queue waits, depth " + SquareDefer.q.depth;
        prime();
        tick();
        assert !fake.ran.isEmpty() : "the next tick drains again";
    }

    static void tripFlushesAndPasses() {
        world();
        Ch c = chunk(0, 0);
        for (int i = 0; i < 10; i++) SquareDefer.onEvent("LoadGridsquare", square("s" + i, i, 0, c));
        fake.onDispatch = () -> { throw new RuntimeException("boom"); };
        prime();
        for (int i = 0; i < 6; i++) tick();
        assert !SquareDefer.guard.on : "the gate trips after repeated failures";
        assert SquareDefer.tripped : "and runs its trip action";
        fake.onDispatch = null;
        tick();
        assert SquareDefer.q.depth == 0 : "the queue is flushed once it is off, depth " + SquareDefer.q.depth;
        assert !SquareDefer.onEvent("LoadGridsquare", square("late", 50, 50, chunk(20, 20))) : "and the gate passes everything";
        SquareDefer.onEvent1("OnMainMenuEnter");
        SquareDefer.guard.on = true;
        SquareDefer.onEvent1("OnGameStart");
        assert SquareDefer.onEvent("LoadGridsquare", square("again", 0, 0, chunk(0, 0))) : "a new world defers again";
    }

    static void sweepDropsUnloaded() {
        world();
        for (int i = 0; i < 200; i++) {
            SquareDefer.onEvent("LoadGridsquare", square("s" + i, i * 8, 0, chunk(i, 0)));
        }
        assert SquareDefer.q.n == 200 : "one bucket per chunk, n " + SquareDefer.q.n;
        for (int i = 0; i < 100; i++) fake.loaded.remove(i * 1_000_000L);
        SquareDefer.maxBudgetMs = 0;
        now += SquareDefer.SWEEP_WINDOW_NS + 1;
        for (int i = 0; i < 4; i++) tick();
        assert SquareDefer.dropped == 100 : "the sweep drops the 100 unloaded chunks, got " + SquareDefer.dropped;
        assert SquareDefer.q.n == 100 : "and keeps the loaded ones, n " + SquareDefer.q.n;
    }

    static void timingLine() {
        world();
        SquareDefer.timing = true;
        prime();
        tick();   // the first tick only starts the minute
        Ch c = chunk(0, 0);
        for (int i = 0; i < 4; i++) SquareDefer.onEvent("LoadGridsquare", square("s" + i, i, 0, c));
        now += 6_000_000_000L;
        tick();
        assert SquareDefer.ran == 4 : "the four squares ran, got " + SquareDefer.ran;
        now += 61_000_000_000L;
        tick();
        String line = SquareDefer.lastReport;
        assert line != null : "a minute has passed, so the line is due";
        assert line.startsWith("squareDefer: last 60s: arrived 4, deferred 4, ran 4") : "line: " + line;
        assert line.contains("dropped 0") && line.contains("longest drain") : "line: " + line;
        SquareDefer.timing = false;
    }

    static void lmdBlocks() {
        reset();
        SquareDefer.lmdActive = () -> true;
        SquareDefer.onEvent1("OnGameStart");
        assert !SquareDefer.onEvent("LoadGridsquare", square("s", 0, 0, chunk(0, 0))) : "Let Me Drive! defers for us";
        assert SquareDefer.q.depth == 0 : "and nothing is queued";
        // a tick recomputes deferring from smoothing, so the blocked world must not leave smoothing set
        prime();
        for (int i = 0; i < 3; i++) tick();
        assert !SquareDefer.smoothing && !SquareDefer.deferring : "the tick keeps it off, smoothing " + SquareDefer.smoothing;
        assert !SquareDefer.onEvent("LoadGridsquare", square("s2", 1, 0, chunk(0, 0))) : "and a later square still goes straight through";
        assert SquareDefer.q.depth == 0 : "with nothing queued, depth " + SquareDefer.q.depth;
        SquareDefer.lmdActive = () -> false;
    }
}
