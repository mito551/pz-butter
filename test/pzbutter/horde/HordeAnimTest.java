package pzbutter.horde;

/** horde animation: pose interpolation from a flat clip, the matrix helpers, the palette cache's four slots, the guard trip. */
public final class HordeAnimTest {
    public static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() throws Exception {
        clipPose();
        matrixHelpers();
        paletteCache();
        guardTrips();
        offTouchesNothing();
        foreignBonesDropTheCopy();
    }

    /** With the bones switched off (another mod may pose the zombie) the flat copy goes stale before anything else; the player's fields are closed offline, so this reads the code. */
    private static void foreignBonesDropTheCopy() throws java.io.IOException {
        StringBuilder order = new StringBuilder();
        try (var in = ClassLoader.getSystemResourceAsStream("pzbutter/horde/Bones.class")) {
            for (var m : java.lang.classfile.ClassFile.of().parse(in.readAllBytes()).methods()) {
                if (!m.methodName().equalsString("deferredOnly")) continue;
                for (var e : m.code().get()) {
                    if (e instanceof java.lang.classfile.instruction.FieldInstruction f) order.append(f.name().stringValue()).append(' ');
                    else if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) order.append(i.name().stringValue()).append(' ');
                }
            }
        }
        assert order.toString().startsWith("updateBones game animOn ") : "deferredOnly: " + order;
    }

    /** Module never on (enabled=false): no hook reads the player. A plain Object stands in for it: any touch fails its cast. */
    private static void offTouchesNothing() {
        boolean was = Bones.live, anim = Sched.animOn;
        Object notAPlayer = new Object();
        try {
            Sched.animOn = false;
            Bones.live = false;
            int failed = fails();
            Bones.ensure(notAPlayer); Bones.game(notAPlayer); Bones.parent(notAPlayer); Bones.drop(notAPlayer);
            Bones.trackGet(notAPlayer, 0, null, null, null);
            HordeHooks.game(notAPlayer);
            assert !HordeHooks.standard(notAPlayer, 0.1f);
            assert fails() == failed : "a hook of the switched-off module touched the player";
            Bones.live = true;
            HordeHooks.game(notAPlayer);
            assert fails() > failed : "the probe object does fail a touch";
        } finally { Bones.live = was; Sched.animOn = anim; Bones.guard.rearm(); }
    }

    private static int fails() {
        try {
            var f = pzbutter.Guard.class.getDeclaredField("failures");
            f.setAccessible(true);
            return ((java.util.concurrent.atomic.AtomicInteger) f.get(Bones.guard)).get();
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    /** pose(): before the first frame, between frames (interpolated), past the last; a one-frame bone is constant. */
    private static void clipPose() {
        Clips.Clip c = new Clips.Clip();   // bone 0: frames at t=0 (pos 1,0,0) and t=1 (pos 2,0,0); bone 1: one frame at t=0.5
        c.at[0] = 0; c.at[1] = 2; c.at[2] = 3;
        c.t = new float[]{0f, 1f, 0.5f};
        c.v = new float[]{1f, 0f, 0f, 0f, 0f, 0f, 1f, 2f, 0f, 0f, 0f, 0f, 0f, 1f, 5f, 0f, 0f, 0f, 0f, 0f, 1f};
        float[] d = new float[8];
        Bones.pose(c, 0, -0.5f, true, d, null);        // before the span: the first frame
        assert d[0] == 1f && d[7] == 1f : "before the span";
        Bones.pose(c, 0, 0.5f, true, d, null);         // between: interpolated position 1.5
        assert Math.abs(d[0] - 1.5f) < 1e-5f : "interpolated pos x " + d[0];
        assert Math.abs(d[4] * d[4] + d[5] * d[5] + d[6] * d[6] + d[7] * d[7] - 1f) < 1e-4f : "a unit quaternion";
        Bones.pose(c, 0, 2f, true, d, null);           // past the span: the last frame
        assert d[0] == 2f : "past the span";
        Bones.pose(c, 1, 99f, true, d, null);          // one frame: constant
        assert d[0] == 5f && d[7] == 1f : "one frame";
        Bones.pose(c, 0, 0.5f, false, d, null);        // no interpolation: the later frame
        assert d[0] == 2f : "no interp";
    }

    private static void matrixHelpers() {
        float[] m = new float[12];
        // a quarter turn about Z: x -> y
        double s = Math.sin(Math.PI / 4), c = Math.cos(Math.PI / 4);   // unit quaternion (0,0,sin 45,cos 45): 90 degrees about Z
        M.rot(0f, 0f, (float) s, (float) c, m, 0);
        assert Math.abs(m[4] - 1f) < 1e-4f && Math.abs(m[0]) < 1e-4f : "quarter turn about Z maps x to y";
        float[] a = {1, 0, 0, 5, 0, 1, 0, 0, 0, 0, 1, 0}, b = {1, 0, 0, 2, 0, 1, 0, 3, 0, 0, 1, 0}, d = new float[12];
        M.mul(a, 0, b, 0, d, 0);
        assert d[3] == 7f && d[7] == 3f && d[11] == 0f : "mul(a,b) composes the translations";
        float[] iv = new float[12];
        assert M.inv(b, 0, iv, 0) : "invertible";
        float[] id = new float[12];
        M.mul(b, 0, iv, 0, id, 0);
        assert Math.abs(id[0] - 1) < 1e-5f && Math.abs(id[5] - 1) < 1e-5f && Math.abs(id[10] - 1) < 1e-5f && Math.abs(id[3]) < 1e-5f && Math.abs(id[7]) < 1e-5f && Math.abs(id[11]) < 1e-5f : "b*inv(b)=1";
        float[] e = {0, 0, 0, 1, 0, 0.6f, 0, 0.8f, 0, 0, 0, 0}, q = new float[4];
        M.slerp(e, 0, e, 4, 0.5f, q, 0);   // identity slerped halfway to a 73-degree yaw
        assert Math.abs(q[0]) < 1e-5f && Math.abs(q[1] - 0.316228f) < 1e-4f && Math.abs(q[3] - 0.948683f) < 1e-4f : "slerp from identity to (0,.6,0,.8) halfway is (0,.3162,0,.9487): " + java.util.Arrays.toString(q);
    }

    /** pal(): four slots, the least recently used is dropped, cycles leave no growth. */
    private static void paletteCache() {
        Bones.St s = new Bones.St();
        s.ver = 3; s.flat = true;
        Clips.Skin[] k = new Clips.Skin[6];
        for (int i = 0; i < k.length; i++) {
            k[i] = new Clips.Skin();
            k[i].id = i + 1; k[i].ok = true; k[i].n = 1; k[i].from = null;
            k[i].map = new int[]{0}; k[i].off = new float[12];
        }
        long made0 = Prep.made, ready0 = Prep.ready;
        HordeCore.frame = 100;
        float[] p1 = Prep.pal(s, k[0]);
        assert p1 != null && p1.length == 16 : "one bone, one palette";
        assert Prep.made == made0 + 1 : "first use fills";
        float[] again = Prep.pal(s, k[0]);
        assert again == p1 && Prep.made == made0 + 1 && Prep.ready == ready0 + 1 : "the same skeleton answers ready, no fill";
        for (int i = 1; i <= 4; i++) { HordeCore.frame++; Prep.pal(s, k[i]); }       // the four slots fill (the least recently used goes: the frame counter orders them)
        HordeCore.frame++;
        assert Prep.pal(s, k[0]) != null;
        for (int cycle = 0; cycle < 20; cycle++) for (Clips.Skin x : k) { HordeCore.frame++; Prep.pal(s, x); }
        int total = 0;
        for (int j = 0; j < 4; j++) if (s.pal[j] != null) total++;
        assert total == 4 : "the cache stays four slots over cycles, not " + total;
        assert s.ps[0] != null && s.ps[3] != null;
    }

    private static void guardTrips() {
        Bones.guard.arm();
        for (int i = 0; i < 5; i++) Bones.guard.fail(new RuntimeException(i + " boom"));
        assert !Bones.guard.on : "five failures switch the animation module off";
    }
}
