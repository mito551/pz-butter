package pzbutter.sm;

import java.lang.reflect.Method;
import java.util.Properties;
import java.util.Random;

/** Offline checks, run by tools/build_jar.sh test. */
public final class SmCheck {
    public static void main(String[] args) throws Throwable {
        versionGate();
        itemDefaultsAndSettings();
        failTurnsItemOff();
        modelGateReadsOncePerPeriod();
        modelGateBindDuringARead();
        modelGateSkipsOnlyWhatStockLeavesAlone();
        System.out.println("SmCheck ok");
    }

    private static void with(String version, Properties p) {
        Gate.reset();
        Gate.version = () -> version;
        Gate.settings = () -> p;
    }

    static void versionGate() {
        with("0.4.3", new Properties());
        assert !Gate.on() && !Gate.item("U1");
        String[] v = {null};
        Gate.reset();
        Gate.version = () -> v[0];
        assert !Gate.item("U1");                       // mod list not known yet
        v[0] = "0.4.4";
        assert Gate.item("U1");                        // asked again, and now on
        Gate.reset();
        Gate.version = () -> { throw new IllegalStateException(); };
        assert !Gate.on();
    }

    static void itemDefaultsAndSettings() {
        var p = new Properties();
        p.setProperty("sm.U1", "false");
        p.setProperty("sm.X7", " TRUE ");
        with("0.4.4", p);
        assert !Gate.item("U1") && Gate.item("R2");     // identical output: on unless turned off
        assert Gate.item("X7") && !Gate.item("X1");     // differs: off unless turned on
        with("0.4.4", null);                            // settings unreadable: the defaults
        assert Gate.item("R2") && !Gate.item("X1");
    }

    static void failTurnsItemOff() {
        with("0.4.4", new Properties());
        assert Gate.item("R2") && Gate.item("U1");
        Gate.fail("R2", new IllegalStateException("x"));
        assert !Gate.item("R2") && Gate.item("U1");
        Gate.fail("neverAsked", new IllegalStateException("x"));
        assert !Gate.item("neverAsked");
    }

    private static long now;

    private static void gateWith(ModelGate.Probe p) {
        with("0.4.4", new Properties());
        now = 1000;
        ModelGate.clock = () -> now;
        ModelGate.probe = p;
        ModelGate.reset();
    }

    static void modelGateReadsOncePerPeriod() {
        boolean[] tomb = {false};
        int[] reads = {0};
        gateWith(() -> { reads[0]++; return tomb[0]; });
        assert ModelGate.idle() && ModelGate.idle() && reads[0] == 1;
        tomb[0] = true;
        now += 99_999_999L;
        assert ModelGate.idle() && reads[0] == 1;
        now += 1;
        assert !ModelGate.idle() && reads[0] == 2;
        tomb[0] = false;
        ModelGate.bound();                                  // a bind is read at once, without waiting for the period
        assert ModelGate.idle() && reads[0] == 3;
        gateWith(() -> { throw new IllegalStateException("x"); });
        assert !ModelGate.idle() && !Gate.item("U1");       // a failed read leaves Size Matters' path and turns the item off
        gateWith(() -> false);
        with("0.4.3", new Properties());
        assert !ModelGate.idle();
    }

    static void modelGateBindDuringARead() {
        boolean[] first = {true};
        int[] reads = {0};
        gateWith(() -> {
            reads[0]++;
            if (first[0]) { first[0] = false; ModelGate.bound(); return false; }   // read the map just before the put
            return true;
        });
        assert !ModelGate.idle() && !ModelGate.idle() && reads[0] == 2;
    }

    static final class FakeVisual {
        Object owner, forceModel, forceModelScript;
        public boolean isFemale() { return true; }
        public boolean isSkeleton() { return false; }
    }

    /** Size Matters' real selectVisual: whenever the real gate says idle, it returns its input. */
    static void modelGateSkipsOnlyWhatStockLeavesAlone() throws Throwable {
        Class<?> players = Class.forName(ModelGate.PLAYER_MODELS);
        var nextLoad = players.getDeclaredField("nextLoad");
        nextLoad.setAccessible(true);
        nextLoad.setLong(null, Long.MAX_VALUE);              // models() answers from its cache: no game needed
        Class<?> perf = Class.forName("igorgogolev.zombieheight.ZombiePerformance");
        var perfRead = perf.getDeclaredField("nextRead");
        perfRead.setAccessible(true);
        perfRead.setLong(null, Long.MAX_VALUE);
        gateWith(ModelGate.probe);
        var real = ModelGate.class.getDeclaredMethod("read");
        real.setAccessible(true);
        ModelGate.probe = () -> (boolean) real.invoke(null);
        ModelGate.reset();
        assert ModelGate.idle() && Gate.item("U1") : "no atlas visual and no Tomb body: idle";

        Method stock = players.getMethod("selectVisual", Object.class, Object.class, boolean.class);
        Method enter = players.getDeclaredMethod("enterChoice", String.class), exit = players.getMethod("exitUI", Object.class);
        enter.setAccessible(true);
        var random = new Random(17);
        for (int i = 0; i < 1000; i++) {
            Object visual = random.nextInt(10) == 0 ? null : new FakeVisual();
            if (visual instanceof FakeVisual f) {
                f.owner = random.nextBoolean() ? null : "owner";
                f.forceModel = random.nextBoolean() ? null : "forced";
            }
            Object input = new Object(), scope = null;
            if (random.nextBoolean()) scope = enter.invoke(null, random.nextBoolean() ? "original" : "tomb");   // a preview choice open
            assert stock.invoke(null, visual, input, random.nextBoolean()) == input : "stock changed the result, case " + i;
            if (scope != null) exit.invoke(null, scope);
        }
        var bind = players.getDeclaredMethod("bindAtlasVisual", Object.class, Object.class, Object.class);
        bind.setAccessible(true);
        Object bound = new FakeVisual(), model = new Object();
        bind.invoke(null, bound, model, new Object());
        ModelGate.bound();
        assert !ModelGate.idle() : "a bound atlas visual keeps Size Matters' path";
        assert stock.invoke(null, bound, "in", false) == model;
        bind.invoke(null, bound, null, null);
        ModelGate.bound();
        assert ModelGate.idle();
    }
}
