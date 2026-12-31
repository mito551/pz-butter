package pzbutter.horde;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** horde perf: the fingerprint table, the epoch bump, Pack's float modulo, the KahluaTableImpl rawget patch's shape, the guard trip. */
public final class HordePerfTest {
    public static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() throws Throwable {
        knownKinds();
        epochBump();
        packMod();
        tabPatchShape();
        tabRefreshFlag();
        luajitEventsSafe();
        guardTrips();
        swapsResolve();
        calmPanels();
        hoveredPanelStaysLive();
        carPartsStayKnown();
        maskHit();
    }

    /** vehicleAnimIdleSkip: more parts than the first 4000 places keep their memory; only players no longer updated are dropped. */
    static void carPartsStayKnown() throws Exception {
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) f.get(null);
        var car = (zombie.vehicles.BaseVehicle) unsafe.allocateInstance(zombie.vehicles.BaseVehicle.class);
        var players = new zombie.core.skinnedmodel.animation.AnimationPlayer[7000];
        for (int i = 0; i < players.length; i++)
            players[i] = (zombie.core.skinnedmodel.animation.AnimationPlayer) unsafe.allocateInstance(zombie.core.skinnedmodel.animation.AnimationPlayer.class);
        long was = pzbutter.FrameClock.frameNo;
        Cars.clear();
        try {
            var known = new Cars.C[players.length];
            for (int i = 0; i < players.length; i++) known[i] = Cars.find(car, players[i], null);
            for (int i = 0; i < players.length; i++) assert Cars.find(car, players[i], null) == known[i] : "forgotten: " + i;

            pzbutter.FrameClock.frameNo += 1000;   // the first 6000 drove off
            for (int i = 6000; i < players.length; i++) Cars.find(car, players[i], null).seen = (int) pzbutter.FrameClock.frameNo;
            for (int i = 0; i < 2000; i++)
                Cars.find(car, (zombie.core.skinnedmodel.animation.AnimationPlayer) unsafe.allocateInstance(zombie.core.skinnedmodel.animation.AnimationPlayer.class), null);
            assert Cars.map.size() <= 4000 : "the old ones are dropped: " + Cars.map.size();
            assert Cars.find(car, players[6500], null) == known[6500] : "a live one stays";
        } finally {
            Cars.clear();
            pzbutter.FrameClock.frameNo = was;
        }
    }

    /** hordeMask: hit checks non-null state, KEEP expiry (including negative delta), and MaskDraw guards exit on skip. */
    static void maskHit() throws Exception {
        Object sq = new Object(), fbo = new Object();
        Mask.at = 1_000_000_000L; Mask.ep = 3; Mask.ox = 1f; Mask.oy = 2f; Mask.zoom = 1f; Mask.cz = 0f;
        Mask.w = 1920; Mask.h = 1080; Mask.sq = sq; Mask.n = 42; Mask.fbo = fbo;
        try {
            assert Mask.hit(Mask.at + Mask.KEEP - 1, 3, 1f, 2f, 1f, 0f, 1920, 1080, sq, 42, fbo);
            assert !Mask.hit(Mask.at + Mask.KEEP, 3, 1f, 2f, 1f, 0f, 1920, 1080, sq, 42, fbo) : "KEEP expired";
            assert !Mask.hit(Mask.at - 1, 3, 1f, 2f, 1f, 0f, 1920, 1080, sq, 42, fbo) : "clock went backwards";
            assert !Mask.hit(Mask.at + 1, 3, 1f, 2f, 1f, 0f, 1920, 1080, null, 42, fbo) : "null plrSquare";
            assert !Mask.hit(Mask.at + 1, 3, 1f, 2f, 1f, 0f, 1920, 1080, sq, 42, null) : "null fboMask";
            Mask.sq = null; Mask.fbo = null;
            assert !Mask.hit(Mask.at + 1, 3, 1f, 2f, 1f, 0f, 1920, 1080, null, 42, null) : "both null must not match";
        } finally {
            Mask.at = 0; Mask.ep = -1; Mask.sq = null; Mask.fbo = null;
        }
        // exit must ignore skipped frames (skip == true) so at is not refreshed forever
        boolean prevPerf = Sched.perfOn;
        pzbutter.SelfTest.load("enabled=true\ndefaultsRev=2\nhordeMask=true\n");
        Sched.perfOn = true;
        try {
            Mask.at = 123L;
            HordePerfPatches.MaskDraw.exit(0, true);
            assert Mask.at == 123L : "skipped drawFxMask must not refresh Mask.at";
        } finally {
            Sched.perfOn = prevPerf;
            Mask.at = 0;
        }
    }

    /** hordePanelsCalm: a picture that stays the same is kept longer, in two steps; without the setting always 66 ms. */
    static void calmPanels() {
        assert Panels.keep(0, true) == Panels.KEEP && Panels.keep(9, true) == Panels.KEEP : "just changed: as before";
        assert Panels.keep(10, true) == 2 * Panels.KEEP && Panels.keep(20, true) == 3 * Panels.KEEP && Panels.keep(1000, true) == 3 * Panels.KEEP : "never over 0.2 s";
        assert Panels.keep(1000, false) == Panels.KEEP;
    }

    /** A window under a resting mouse draws itself every frame: hover texts live only as long as its own code renews them. */
    static void hoveredPanelStaysLive() {
        int x = Panels.mx, y = Panels.my;
        try {
            Panels.mx = 150; Panels.my = 120;
            assert Panels.hovered(100, 100, 200, 50);
            Panels.mx = 900;
            assert !Panels.hovered(100, 100, 200, 50) : "the mouse is elsewhere";
        } finally { Panels.mx = x; Panels.my = y; }
    }

    /** The fingerprint -> filter-name table, spot checks. */
    private static void knownKinds() {
        assert Known.kind("cb97a75650945c6f").equals("CombatText");
        assert Known.kind("d066de72ddc3276f").equals("TchernoLib");
        assert Known.kind("aa3608ba21560171").equals("PZMCollide") && Known.kind("b44a750d595882db").equals("PZMCollide");
        assert Known.kind("no-such-fingerprint").isEmpty();
        assert Known.BOSS_ID.length() == 15 : "Long.toHexString drops the leading zero of the 16-digit fingerprint";
    }

    /** A changed horde gate bumps HordeCore.epoch; an unchanged run does not. */
    private static void epochBump() throws Exception {
        pzbutter.SelfTest.load("enabled=true\ndefaultsRev=2\n");
        Sched.gates();
        int e = HordeCore.epoch;
        Sched.gates();
        assert HordeCore.epoch == e : "an unchanged gate run does not bump";
        pzbutter.SelfTest.load("enabled=true\ndefaultsRev=2\nhordeNear=true\n");
        Sched.gates();
        assert HordeCore.epoch == e + 1 : "a changed gate bumps the epoch";
        pzbutter.SelfTest.load("enabled=true\ndefaultsRev=2\n");
        Sched.gates();
    }

    /** mod(): the float x%1000 to the bit. */
    private static void packMod() {
        assert Pack.mod(1234.5f) == 234.5f : "positive, got " + Pack.mod(1234.5f);
        assert Pack.mod(-234.5f) == -234.5f : "negative keeps the sign, as Java's %: got " + Pack.mod(-234.5f);
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < 20000; i++) { float x = (r.nextFloat() - 0.5f) * 40000f; assert Pack.mod(x) == x % 1000f : "bit-equal to x % 1000f at " + x; }
        assert Pack.mod(999.999f) == 999.999f;
        assert Pack.mod(0f) == 0f;
    }

    /** The rawget(Object)Object prologue on a synthetic KahluaTableImpl answers Tab.get first. */
    private static void tabPatchShape() throws Throwable {
        ClassDesc impl = ClassDesc.of("se.krka.kahlua.j2se.KahluaTableImpl");
        byte[] synth = ClassFile.of().build(impl, cb -> cb.withMethod("rawget",
            MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object),
            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
            mb -> mb.withCode(c -> { c.aconst_null().areturn(); })));
        byte[] out = Tab.patch(synth, null);
        assert out != null : "the synthetic table takes the patch";
        boolean swapped = false;
        for (var m : ClassFile.of().parse(out).methods())
            if (m.methodName().equalsString("rawget") && m.code().isPresent())
                for (CodeElement e : m.code().get())
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/horde/Tab")
                        && i.name().stringValue().equals("get") && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC) swapped = true;
        assert swapped : "the rawget body starts with Tab.get";
        assert Tab.patch(pzbutter.FastTest.bytes("zombie/GameWindow.class"), null) == null : "another class";
        assert Tab.patch(pzbutter.FastTest.bytes("se/krka/kahlua/j2se/KahluaTableImpl.class"), null) != null
            : "the installed game's KahluaTableImpl has the expected rawget";
    }

    private static void tabRefreshFlag() throws Exception {
        pzbutter.SelfTest.load("enabled=true\nhordeTab=false\n");
        Tab.refresh();
        assert !Tab.on : "hordeTab=false sets Tab.on false";
        pzbutter.SelfTest.load("enabled=true\nhordeTab=true\n");
        Tab.refresh();
        assert Tab.on : "hordeTab=true sets Tab.on true";
        pzbutter.SelfTest.load("enabled=false\nhordeTab=true\n");
        Tab.refresh();
        assert !Tab.on : "enabled=false sets Tab.on false";
        pzbutter.SelfTest.load("enabled=true\n");
        Tab.refresh();
    }

    private static void luajitEventsSafe() throws Exception {
        // pz-luajit Prototype has null code/constants: hash() must not throw NPE
        se.krka.kahlua.vm.Prototype empty = new se.krka.kahlua.vm.Prototype();
        assert Events.hash(empty) == 0L : "null code prototype hashes cleanly to 0";
        String was = System.getProperty("pzluajit.active");
        try {
            System.setProperty("pzluajit.active", "1");
            pzbutter.SelfTest.load("enabled=true\nhordeTab=true\n");
            Tab.refresh();
            assert !Tab.on : "Tab.on stays off while pz-luajit is active";
        } finally {
            if (was == null) System.clearProperty("pzluajit.active"); else System.setProperty("pzluajit.active", was);
            pzbutter.SelfTest.load("enabled=true\n");
            Tab.refresh();
        }
    }

    private static void guardTrips() {
        Events.guard.arm();
        for (int i = 0; i < 5; i++) Events.guard.fail(new RuntimeException(i + " boom"));
        assert !Events.guard.on : "five failures switch the perf module off";
    }

    /** Every call a swap produces must name a method that exists on its target (a NoSuchMethodError in the render path otherwise):
     *  UIManager.render also calls FadeInfo.render and ObjectTooltip.render, which Panels.element(UIElementInterface) cannot take. */
    private static void swapsResolve() throws Throwable {
        for (HordePerfRewrites.Swap s : HordePerfRewrites.SWAPS) {
            byte[] cf;
            try (java.io.InputStream in = ClassLoader.getSystemResourceAsStream(s.cls() + ".class")) {
                if (in == null) continue; // game jar not on this classpath
                cf = in.readAllBytes();
            }
            byte[] out = HordePerfRewrites.swap(cf, ClassLoader.getSystemClassLoader(), s);
            assert out != null : "swap finds a call in " + s.cls() + "." + s.method();
            java.util.Set<String> have = new java.util.HashSet<>();
            for (java.lang.reflect.Method m : Class.forName(s.target()).getDeclaredMethods())
                if (m.getName().equals(s.targetName()) && java.lang.reflect.Modifier.isStatic(m.getModifiers()))
                    have.add(java.lang.invoke.MethodType.methodType(m.getReturnType(), m.getParameterTypes()).descriptorString());
            int[] n = {0};
            for (var me : ClassFile.of().parse(out).methods())
                me.code().ifPresent(c -> { for (var e : c) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(s.target().replace('.', '/')) && i.name().equalsString(s.targetName())) {
                    n[0]++;
                    assert have.contains(i.type().stringValue()) : s.cls() + "." + s.method() + " calls " + s.target() + "." + s.targetName() + i.type().stringValue() + ", target has " + have;
                } });
            assert n[0] > 0;
        }
    }
}
