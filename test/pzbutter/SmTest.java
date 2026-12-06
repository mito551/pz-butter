package pzbutter;

import java.lang.reflect.Method;
import java.util.Random;

/** Plan 39 C9: the Size Matters patch (was PZButter_SizeMatter's SmCheck): the gate, the model gate's period and bind rules, and Size Matters' own selectVisual as the oracle when its jar is installed. */
final class SmTest {
    private SmTest() {}

    static void run() throws Exception {
        try {
            versionGate();
            failTurnsItemOff();
            modelGateReadsOncePerPeriod();
            modelGateBindDuringARead();
            oracle();
        } catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new RuntimeException(t); }
        finally {
            SmGate.reset();
            SmGate.version = SmGate::activeVersionForTest;
            SmGate.targetOn = () -> Targets.enabled(Targets.Target.SIZEMATTER);
        }
        System.out.println("[SmTest] ok");
    }

    private static void with(String version) {
        SmGate.reset();
        SmGate.targetOn = () -> true;
        SmGate.version = () -> version;
    }

    static void versionGate() {
        with("0.4.3");
        assert !SmGate.on() && !SmGate.item("U1");
        String[] v = {null};
        SmGate.reset();
        SmGate.targetOn = () -> true;
        SmGate.version = () -> v[0];
        assert !SmGate.item("U1");                       // mod list not known yet
        v[0] = "0.4.4";
        assert SmGate.item("U1");                        // asked again, and now on
        SmGate.reset();
        SmGate.targetOn = () -> true;
        SmGate.version = () -> { throw new IllegalStateException(); };
        assert !SmGate.on();
        with("0.4.4");
        SmGate.targetOn = () -> false;
        assert !SmGate.on() : "the target off (mod absent or -modSizeMatter): nothing acts";
    }

    static void failTurnsItemOff() {
        with("0.4.4");
        assert SmGate.item("R2") && SmGate.item("U1");
        SmGate.fail("R2", new IllegalStateException("x"));
        assert !SmGate.item("R2") && SmGate.item("U1");
        SmGate.fail("neverAsked", new IllegalStateException("x"));
        assert !SmGate.item("neverAsked");
    }

    private static long now;

    private static void gateWith(SmModelGate.Probe p) {
        with("0.4.4");
        now = 1000;
        SmModelGate.clock = () -> now;
        SmModelGate.probe = p;
        SmModelGate.reset();
    }

    static void modelGateReadsOncePerPeriod() {
        boolean[] tomb = {false};
        int[] reads = {0};
        gateWith(() -> { reads[0]++; return tomb[0]; });
        assert SmModelGate.idle() && SmModelGate.idle() && reads[0] == 1;
        tomb[0] = true;
        now += 99_999_999L;
        assert SmModelGate.idle() && reads[0] == 1;
        now += 1;
        assert !SmModelGate.idle() && reads[0] == 2;
        tomb[0] = false;
        SmModelGate.bound();                                  // a bind is read at once, without waiting for the period
        assert SmModelGate.idle() && reads[0] == 3;
        gateWith(() -> { throw new IllegalStateException("x"); });
        assert !SmModelGate.idle() && !SmGate.item("U1");       // a failed read leaves Size Matters' path and turns the item off
        gateWith(() -> false);
        with("0.4.3");
        assert !SmModelGate.idle();
    }

    static void modelGateBindDuringARead() {
        boolean[] first = {true};
        int[] reads = {0};
        gateWith(() -> {
            reads[0]++;
            if (first[0]) { first[0] = false; SmModelGate.bound(); return false; }   // read the map just before the put
            return true;
        });
        assert !SmModelGate.idle() && !SmModelGate.idle() && reads[0] == 2;
    }

    static final class FakeVisual {
        Object owner, forceModel, forceModelScript;
        public boolean isFemale() { return true; }
        public boolean isSkeleton() { return false; }
    }

    /** Size Matters' real selectVisual: whenever the real gate says idle, it returns its input. */
    /** Runs only where the Size Matters jar is installed (the Workshop copy, or SM_JAR). */
    static void oracle() throws Throwable {
        java.nio.file.Path jar = java.nio.file.Path.of(System.getenv().getOrDefault("SM_JAR", System.getProperty("user.home")
            + "/.local/share/Steam/steamapps/workshop/content/108600/3821185516/mods/SizeMatter/42/media/java/SizeMatter.jar"));
        if (!java.nio.file.Files.isRegularFile(jar)) { System.out.println("[SmTest] oracle skipped: no Size Matters jar at " + jar); return; }
        ClassLoader was = Thread.currentThread().getContextClassLoader();
        try (var loader = new java.net.URLClassLoader(new java.net.URL[] {jar.toUri().toURL()}, SmTest.class.getClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);
            oracleWith(loader);
        } finally { Thread.currentThread().setContextClassLoader(was); }
    }

    private static void oracleWith(ClassLoader loader) throws Throwable {
        Class<?> players = Class.forName(SmModelGate.PLAYER_MODELS, true, loader);
        var nextLoad = players.getDeclaredField("nextLoad");
        nextLoad.setAccessible(true);
        nextLoad.setLong(null, Long.MAX_VALUE);              // models() answers from its cache: no game needed
        Class<?> perf = Class.forName("igorgogolev.zombieheight.ZombiePerformance", true, loader);
        var perfRead = perf.getDeclaredField("nextRead");
        perfRead.setAccessible(true);
        perfRead.setLong(null, Long.MAX_VALUE);
        gateWith(SmModelGate.probe);
        var real = SmModelGate.class.getDeclaredMethod("read");
        real.setAccessible(true);
        SmModelGate.probe = () -> (boolean) real.invoke(null);
        SmModelGate.reset();
        assert SmModelGate.idle() && SmGate.item("U1") : "no atlas visual and no Tomb body: idle";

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
        SmModelGate.bound();
        assert !SmModelGate.idle() : "a bound atlas visual keeps Size Matters' path";
        assert stock.invoke(null, bound, "in", false) == model;
        bind.invoke(null, bound, null, null);
        SmModelGate.bound();
        assert SmModelGate.idle();
    }
}
