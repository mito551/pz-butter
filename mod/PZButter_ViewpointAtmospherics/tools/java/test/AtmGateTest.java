import atm.perf.*;

public class AtmGateTest {
    public static void main(String[] args) throws Exception {
        checkCounts();
        frameAdvances();
        uniformOncePerFrame();
        uniformOnceNewFrame();
        snowColourWetNeverSkipped();
        p1OverloadsStrict();
        captureSkipsSameKey();
        captureRunsOnTick();
        captureRunsOnCell();
        captureRunsOnEpoch();
        captureRespectsOutsideWrite();
        System.out.println("AtmGateTest ok");
    }

    static void checkCounts() {
        Gate g = new Gate("t"); Check c = new Check(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        Gate g2 = new Gate("t2"); Check c2 = new Check(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    static void frameAdvances() {
        long a = Frame.no; Frame.next(); assert Frame.no == a + 1;
    }

    static void uniformOncePerFrame() {
        Object p = new Object();
        assert !UniformOnce.seen(UniformOnce.CLOUDS, p, 5);
        assert UniformOnce.seen(UniformOnce.CLOUDS, p, 5) : "second bind in the same frame";
        assert !UniformOnce.seen(UniformOnce.TREES, p, 5) : "separate slots";
        assert !UniformOnce.seen(UniformOnce.CLOUDS, new Object(), 5) : "other program";
    }

    static void uniformOnceNewFrame() {
        Object p = new Object();
        assert !UniformOnce.seen(UniformOnce.CLOUDS, p, 5);
        assert !UniformOnce.seen(UniformOnce.CLOUDS, p, 6) : "new frame uploads again";
        assert UniformOnce.seen(UniformOnce.CLOUDS, p, 6);
    }

    public static final class Prog {
        final boolean wet;
        Prog(boolean wet) { this.wet = wet; }
        public boolean has(String u) { return wet && u.equals("uImmersiveWet"); }
    }

    static final class Hidden { public boolean has(String u) { return false; } }

    static void snowColourWetNeverSkipped() {
        UniformOnce.gate.on = true;
        Prog wet = new Prog(true);
        for (int i = 0; i < 3; i++) assert !UniformOnce.skip(UniformOnce.COLOUR, wet, 9) : "wet program binds texture units";
        Prog dry = new Prog(false);
        assert !UniformOnce.skip(UniformOnce.COLOUR, dry, 9);
        assert UniformOnce.skip(UniformOnce.COLOUR, dry, 9) : "dry program: once per frame";
        Hidden h = new Hidden();
        assert !UniformOnce.skip(UniformOnce.COLOUR, h, 9);
        assert !UniformOnce.skip(UniformOnce.COLOUR, h, 9) : "has() not reachable: treated as wet";
        assert !UniformOnce.skip(UniformOnce.CLOUDS, null, 9) : "no program";
        UniformOnce.gate.on = false;
        Object p = new Object();
        assert !UniformOnce.skip(UniformOnce.CLOUDS, p, 10);
        assert !UniformOnce.skip(UniformOnce.CLOUDS, p, 10) : "held: stock";
    }

    /** SnowLighting.use(Object) and SnowColour.use(Object) call the 2-argument overload: an advice on both would record the
     * program in the outer call and skip the inner, real upload. strictMatch with the full argument list picks the 2-argument one. */
    static void p1OverloadsStrict() throws Exception {
        for (Class<?> c : new Class<?>[]{Patches.LightingUse.class, Patches.ColourUse.class, Patches.FoliageUse.class, Patches.TreesUse.class}) {
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            assert p.strictMatch() : c;
            java.lang.reflect.Method m = c.getMethod("enter", Object.class, Object.class);
            assert m != null;
        }
    }

    static void captureSkipsSameKey() {
        CaptureGate.gate.on = true;
        assert !CaptureGate.skip(7, 1, 2, 3, 100) : "nothing captured yet";
        CaptureGate.ran(7, 1, 2, 3, 100);
        assert CaptureGate.skip(7, 1, 2, 3, 100);
        CaptureGate.gate.on = false;
        assert !CaptureGate.skip(7, 1, 2, 3, 100) : "held: stock";
    }

    static void captureRunsOnTick() {
        CaptureGate.gate.on = true;
        CaptureGate.ran(7, 1, 2, 3, 100);
        assert !CaptureGate.skip(8, 1, 2, 3, 100);
    }

    static void captureRunsOnCell() {
        CaptureGate.ran(7, 1, 2, 3, 100);
        assert !CaptureGate.skip(7, 2, 2, 3, 100);
        assert !CaptureGate.skip(7, 1, 3, 3, 100);
    }

    /** The original's own gate also recaptures when Main.epoch changes. */
    static void captureRunsOnEpoch() {
        CaptureGate.ran(7, 1, 2, 3, 100);
        assert !CaptureGate.skip(7, 1, 2, 4, 100);
    }

    /** Renderer.drawRoofs writes capturedFrame to force a recapture. */
    static void captureRespectsOutsideWrite() {
        CaptureGate.ran(7, 1, 2, 3, 100);
        assert !CaptureGate.skip(7, 1, 2, 3, -1);
        CaptureGate.gate.on = false;
    }
}
