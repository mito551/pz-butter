package pzbutter;

import java.lang.reflect.Method;

final class JoinStepsTest {
    private JoinStepsTest() {}

    static void run() throws Exception {
        probeSameAsStock();
        finishOnUnload();
        dropOnReset();
        loadAllFinishes();
        luaLoadMpInert();
        slackOwnsInert();
        budgetFormula();
        fittingChunkNotSplit();
        chunkRewrites();
        slackProducer();
        phaseCosts();
        edgeOrder();
    }

    /** Plan 33 E6: the rest of a parked chunk is its unfinished current phase plus the later phases, from learned phase costs. */
    static void phaseCosts() {
        JoinSteps.reset();
        JoinSteps.phaseNs[0] = 100; JoinSteps.phaseNs[1] = 300; JoinSteps.phaseNs[2] = 50;
        var p = new JoinSteps.Parked();
        p.state = 0; p.phase[0] = 40;
        assert JoinSteps.restNs(p) == 60 + 300 + 50 : "parked in phase 0: its rest and both later phases";
        p.state = 1; p.phase[1] = 500;
        assert JoinSteps.restNs(p) == 0 + 50 : "past the learned cost of its phase: nothing left of it, the later phase still counts";
        p.state = 2; p.phase[2] = 10;
        assert JoinSteps.restNs(p) == 40;
        var q = new JoinSteps.Parked();
        JoinSteps.reset();
        JoinSteps.chunkNs = 900;
        assert JoinSteps.restNs(q) == 900 : "nothing learned: the whole-chunk estimate";
        assert JoinSteps.phaseOf(7) == 2 && JoinSteps.phaseOf(-1) == 0;
        JoinSteps.reset();
    }

    /** Plan 33 E6 Beat: with edgeFirst the chunk ahead nearest the edge runs first; behind comes last; standing still keeps arrival order. */
    static void edgeOrder() {
        JoinSteps.reset();
        boolean was = JoinSteps.edgeFirst;
        var wasAt = JoinSteps.chunkAt;
        try {
            JoinSteps.edgeFirst = true;
            JoinSteps.chunkAt = c -> (double[]) c;
            double[] behind = { -10, 0 }, near = { 5, 0 }, edge = { 26, 0 }, far = { 60, 0 }, side = { 24, 30 };
            for (double[] c : new double[][] { behind, near, far, edge, side }) JoinSteps.addParkedForTest(c);
            JoinSteps.setDirectionForTest(new double[] { 0, 0 }, 1, 0);
            assert JoinSteps.next() == edge : "ahead, 26 tiles: closest to the 24-tile edge";
            JoinSteps.setDirectionForTest(new double[] { 0, 0 }, -1, 0);
            assert JoinSteps.next() == behind : "heading the other way, the one at -10 is ahead";
            JoinSteps.setDirectionForTest(new double[] { 0, 0 }, 0.001, 0);
            assert JoinSteps.next() == behind : "standing still: arrival order (the first parked)";
            JoinSteps.edgeFirst = false;
            JoinSteps.setDirectionForTest(new double[] { 0, 0 }, 1, 0);
            assert JoinSteps.next() == behind : "off: arrival order";
        } finally { JoinSteps.edgeFirst = was; JoinSteps.chunkAt = wasAt; JoinSteps.reset(); }
    }

    /** Plan 33 E6: a parked chunk is slack work; its steps finish it with the stock result, and under a cap the frame spends only the minimum. */
    static void slackProducer() throws Exception {
        var ref = new JoinProbe(); ref.doLoad();
        setup(1);
        SlackWork.reset();
        Object p = probe(resumable());
        JoinSteps.frame(1, null);
        assert !JoinSteps.SLACK.pending() : "nothing parked: nothing pending";
        doLoad(p);
        assert JoinSteps.parkedCount() == 1 && JoinSteps.SLACK.pending() : "parked: pending";
        int guard = 0;
        while (JoinSteps.SLACK.pending() && guard++ < 1000) JoinSteps.SLACK.runOne();
        assert JoinSteps.parkedCount() == 0 && !JoinSteps.SLACK.pending() : "slack steps finished the chunk";
        assert state(p).equals(ref.total + "|" + ref.log) : "same result as stock";
        assert JoinSteps.SLACK.nextCostNs() >= 50_000L : "a step has a floor";
        JoinSteps.reset();
        SlackWork.reset();
    }

    /** Plan 33 E6: the backlog spread over the drain time, between the minimum and the frame share. */
    static void budgetFormula() {
        long ms = 1_000_000L, frame = 16 * ms, drain = 500 * ms;
        assert JoinSteps.budgetNs(1_500_000, 0, 0, frame, drain, 25) == 1_500_000 : "no backlog: the minimum";
        assert JoinSteps.budgetNs(1_500_000, 10, 100 * ms, frame, drain, 25) == 3_200_000 : "100 ms over 500 ms of 16 ms frames";
        assert JoinSteps.budgetNs(1_500_000, 10, 1000 * ms, frame, drain, 25) == 4 * ms : "capped at a quarter frame";
        assert JoinSteps.budgetNs(1_500_000, 64, 1000 * ms, frame, drain, 25) == 8 * ms : "burst doubles the cap";
        assert JoinSteps.budgetNs(1_500_000, 64, 1000 * ms, 40 * ms, drain, 100) == JoinSteps.MAX_FRAME_NS : "never past the frame limit";
        assert JoinSteps.budgetNs(1_500_000, 10, 100 * ms, 0, drain, 25) == 1_500_000 : "no frame seen yet: the minimum";
    }

    /** A chunk predicted to fit the budget runs through its square boundaries; one far past its prediction still parks. */
    static void fittingChunkNotSplit() {
        JoinSteps.reset();
        JoinSteps.on = true;
        JoinSteps.mp = () -> false; JoinSteps.slackOwns = () -> false; JoinSteps.loading = () -> false; JoinSteps.queued = () -> 0;
        long[] t = {1_000_000_000L};
        JoinSteps.clock = () -> t[0];
        JoinSteps.budgetUs = 1000;
        Object c = new Object();
        JoinSteps.frame(1, null);
        JoinSteps.chunkNs = 800_000;
        assert !JoinSteps.yieldHere(c);
        t[0] += 1_500_000;
        assert !JoinSteps.yieldHere(c) : "predicted to fit: not split although past the budget";
        t[0] += 600_000;
        assert JoinSteps.yieldHere(c) : "twice the budget: parked after all";
        JoinSteps.reset();
        JoinSteps.on = true;
        JoinSteps.frame(1, null);
        JoinSteps.chunkNs = 5_000_000;
        assert !JoinSteps.yieldHere(c);
        t[0] += 1_000_000;
        assert JoinSteps.yieldHere(c) : "predicted too big: parks at the budget";
        JoinSteps.reset();
    }

    /** The probe class with its doLoad made resumable, in a loader of its own. */
    static final class Loader extends ClassLoader {
        final byte[] bytes;
        Loader(byte[] b) { super(JoinStepsTest.class.getClassLoader()); bytes = b; }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals("pzbutter.JoinProbe")) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) c = defineClass(name, bytes, 0, bytes.length);
                    return c;
                }
            }
            return super.loadClass(name, resolve);
        }
    }

    static Object probe(byte[] bytes) throws Exception { return new Loader(bytes).loadClass("pzbutter.JoinProbe").getConstructor().newInstance(); }
    static void doLoad(Object p) { try { p.getClass().getMethod("doLoad").invoke(p); } catch (java.lang.reflect.InvocationTargetException e) { throw new RuntimeException(e.getCause()); } catch (Exception e) { throw new RuntimeException(e); } }
    static String state(Object p) throws Exception { return p.getClass().getField("total").get(p) + "|" + p.getClass().getField("log").get(p); }

    static byte[] resumable() {
        byte[] out = StreamRewrites.joinSteps(FastTest.bytes("pzbutter/JoinProbe.class"), ClassLoader.getSystemClassLoader(), "pzbutter/JoinProbe", "doLoad", "()V", 11, 2);
        assert out != null : "probe rewrite";
        assert ZombieMemoTest.verified(out);
        return out;
    }

    static void setup(int budgetTicks) {
        JoinSteps.reset();
        JoinSteps.on = true;
        JoinSteps.mp = () -> false; JoinSteps.slackOwns = () -> false; JoinSteps.loading = () -> false; JoinSteps.queued = () -> 0;
        long[] t = {0};
        JoinSteps.clock = () -> t[0] += 1000;
        JoinSteps.budgetUs = budgetTicks;
        JoinSteps.runner = c -> doLoad(c);
        JoinSteps.setLoaded = (c, v) -> { };
    }

    static void probeSameAsStock() throws Exception {
        var ref = new JoinProbe();
        ref.doLoad();
        String want = ref.total + "|" + ref.log;
        byte[] bytes = resumable();
        int maxSteps = 0;
        for (int budget = 1; budget <= 40; budget++) {
            setup(budget);
            Object p = probe(bytes);
            JoinSteps.frame(1, null);   // the frame the join starts in: the stock hand-over loop calls the method
            doLoad(p);
            int frames = 1;
            while (JoinSteps.parkedCount() > 0) {
                assert JoinSteps.frame(1, null) == 0 || JoinSteps.parkedCount() == 0 : "no new chunk while one waits";
                assert ++frames < 10_000 : "progress";
            }
            assert state(p).equals(want) : "budget " + budget + ": " + state(p) + " vs " + want;
            maxSteps = Math.max(maxSteps, frames);
        }
        assert maxSteps > 5 : "the join did split (" + maxSteps + ")";
        JoinSteps.reset();
    }

    static void finishOnUnload() throws Exception {
        var ref = new JoinProbe(); ref.doLoad();
        setup(1);
        Object p = probe(resumable());
        JoinSteps.frame(1, null);
        doLoad(p);
        assert JoinSteps.parkedCount() == 1 : "parked";
        JoinSteps.finishNow(p);
        assert JoinSteps.parkedCount() == 0 && state(p).equals(ref.total + "|" + ref.log) : "finished at once, same result";
        JoinSteps.reset();
    }

    static void dropOnReset() throws Exception {
        setup(1);
        Object p = probe(resumable());
        JoinSteps.frame(1, null);
        doLoad(p);
        assert JoinSteps.parkedCount() == 1;
        JoinSteps.reset();
        assert JoinSteps.parkedCount() == 0;
        JoinSteps.frame(1, null);   // nothing left to run
        assert JoinSteps.parkedCount() == 0;
    }

    static void loadAllFinishes() throws Exception {
        var ref = new JoinProbe(); ref.doLoad();
        setup(1);
        Object a = probe(resumable()), b = probe(resumable());
        JoinSteps.frame(1, null);
        doLoad(a);
        JoinSteps.loadAll();
        assert JoinSteps.parkedCount() == 0 && state(a).equals(ref.total + "|" + ref.log);
        doLoad(b);   // loadAll switched deferring off: a stock run in one go
        assert JoinSteps.parkedCount() == 0 && state(b).equals(ref.total + "|" + ref.log);
        JoinSteps.reset();
    }

    static void luaLoadMpInert() throws Exception {
        setup(1);
        JoinSteps.mp = () -> true;
        assert JoinSteps.frame(7, null) == 7;
        Object p = probe(resumable());
        doLoad(p);
        assert JoinSteps.parkedCount() == 0 : "multiplayer runs the join whole";
        JoinSteps.on = false;
        JoinSteps.mp = () -> false;
        assert JoinSteps.frame(7, null) == 7;
        JoinSteps.reset();
    }

    static void slackOwnsInert() throws Exception {
        setup(1);
        JoinSteps.slackOwns = () -> true;
        assert JoinSteps.frame(3, null) == 3;
        Object p = probe(resumable());
        doLoad(p);
        assert JoinSteps.parkedCount() == 0 : "chunkHandoffSlackWork owns the hand-over";
        JoinSteps.reset();
    }

    static void chunkRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = StreamRewrites.joinChunk(FastTest.bytes(StreamRewrites.ISOCHUNK + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a) : "doLoadGridsquare";
        byte[] b = StreamRewrites.joinFinish(FastTest.bytes(StreamRewrites.ISOCHUNK + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b) : "finish paths";
        byte[] c = StreamRewrites.joinLoadAll(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c) : "load all";
        byte[] g1 = StreamRewrites.handoffGate(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), cl);
        assert g1 != null && StreamRewrites.handoffGate(g1, cl) == g1 : "a second gate is a no-op";
        byte[] other = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert StreamRewrites.joinChunk(other, cl) == null && StreamRewrites.joinFinish(other, cl) == null && StreamRewrites.joinLoadAll(other, cl) == null;
    }
}
