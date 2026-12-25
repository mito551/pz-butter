package pzbutter;

import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Random;

/** VpGlShadow against a small model of OpenGL's own rules: whatever it answers is what the driver would say. */
public final class VpGlShadowTest {
    private static final int[] CAPS = {2884, 2929, 2960, 3042, 3089, 3008, 3553}, NAMES = {34016, 32873, 34229, 34964, 35055, 2932};

    /** The driver. */
    private static final class Model implements Cloneable {
        int unit, vao, array, unpack, func = 513, restored = 192;   // restored: how many texture units a pop brings back, no rule says it
        boolean write = true;
        int[] texture = new int[192], scissor = new int[4], view = new int[4];
        float[] clear = new float[4];
        boolean[] cap = new boolean[CAPS.length];

        Model copy() {
            try { Model m = (Model) clone(); m.texture = texture.clone(); m.scissor = scissor.clone(); m.view = view.clone(); m.clear = clear.clone(); m.cap = cap.clone(); return m; }
            catch (CloneNotSupportedException e) { throw new AssertionError(e); }
        }

        /** glPopAttrib of what was pushed with this mask. */
        void restore(Model was, int mask) {
            int[] group = {0x8, 0x100, 0x400, 0x4000, 0x80000, 0x4000, 0x40000};
            for (int i = 0; i < CAPS.length; i++) if ((mask & (0x2000 | group[i])) != 0) cap[i] = was.cap[i];
            if ((mask & 0x100) != 0) { func = was.func; write = was.write; }
            if ((mask & 0x80000) != 0) scissor = was.scissor.clone();
            if ((mask & 0x800) != 0) view = was.view.clone();
            if ((mask & 0x40000) != 0) { unit = was.unit; System.arraycopy(was.texture, 0, texture, 0, restored); }
            if ((mask & 0x4000) != 0) clear = was.clear.clone();
        }

        int integer(int name) {
            return switch (name) { case 34016 -> 33984 + unit; case 32873 -> texture[unit]; case 34229 -> vao; case 34964 -> array; case 35055 -> unpack; case 2932 -> func; default -> throw new AssertionError(name); };
        }

        boolean on(int name) { if (name == 2930) return write; for (int i = 0; i < CAPS.length; i++) if (CAPS[i] == name) return cap[i]; throw new AssertionError(name); }
    }

    public static void run() throws Exception {
        assert GlPops.MORE && VpGlShadow.gate.on : "on by default";
        System.setProperty("pzbutter.vp.glStateShadow", "false");
        try { assert !AddonGate.shippedOn("vp", "glStateShadow") : "and off by its property"; }
        finally { System.clearProperty("pzbutter.vp.glStateShadow"); }
        Thread was = PresentLog.renderThread;
        try {
            PresentLog.renderThread = Thread.currentThread();
            NoSync.guard.on = NoSync.stateGuard.on = VpGlShadow.gate.on = true;
            neverWrong();
            knownWithoutAsking();
            onlyWhatThePopTouches();
            whatAddonsAskFor();
            otherThreadsAndOff();
            checkedAgainstTheDriver();
            throughTheExistingHook();
        } finally {
            PresentLog.renderThread = was;
            VpGlShadow.gate.on = true;
            VpGlShadow.resetForTest();
            NoSync.resetForTest();
        }
        System.out.println("VpGlShadowTest ok");
    }

    static void neverWrong() {
        var r = new Random(1);
        long known = 0, asked = 0;
        for (int round = 0; round < 300; round++) {
            VpGlShadow.resetForTest();
            NoSync.state.forget();
            Model gl = new Model();
            gl.restored = new int[] {192, 8, 1}[round % 3];
            int fbo = 0;
            for (int u = 0; u < 5; u++) gl.texture[u] = r.nextInt(6);   // whatever happened before we listened
            gl.cap[r.nextInt(7)] = true;
            var stack = new ArrayDeque<Object[]>();
            for (int step = 0; step < 2000; step++) {
                int id = r.nextInt(6), u = r.nextInt(5);
                switch (r.nextInt(21)) {
                    case 0 -> { gl.unit = u; VpGlShadow.active(33984 + u); }
                    case 1, 2 -> { gl.texture[gl.unit] = id; VpGlShadow.bound(3553, id); }
                    case 3 -> VpGlShadow.bound(35866, id);   // another kind of texture
                    case 4 -> { gl.vao = id; VpGlShadow.vertexArray(id); }
                    case 5 -> { gl.array = id; VpGlShadow.buffer(34962, id); }
                    case 6 -> { gl.unpack = id; VpGlShadow.buffer(35052, id); }
                    case 7, 8 -> { int c = r.nextInt(CAPS.length); gl.cap[c] = r.nextBoolean(); VpGlShadow.enabled(CAPS[c], gl.cap[c] ? 1 : 0); }
                    case 9 -> { gl.func = 512 + id; VpGlShadow.depthFunc(gl.func); }
                    case 10 -> { gl.write = r.nextBoolean(); VpGlShadow.depthMask(gl.write); }
                    case 11 -> { gl.scissor = new int[] {id, u, 7, 8}; VpGlShadow.scissor(id, u, 7, 8); }
                    case 12 -> { gl.view = new int[] {id, u, 9, 9}; NoSync.onViewport(id, u, 9, 9); }
                    case 13 -> { if (stack.size() < 20) { int mask = r.nextInt(0x100000); stack.push(new Object[] {gl.copy(), mask}); VpGlShadow.pushed(mask); } }
                    case 14 -> { if (!stack.isEmpty()) { var top = stack.pop(); gl.restore((Model) top[0], (int) top[1]); if (VpGlShadow.popped(false)) NoSync.onPopAttrib(); } }
                    case 15 -> { gl.vao = r.nextInt(6); gl.array = r.nextInt(6); gl.unpack = r.nextInt(6); assert !VpGlShadow.popped(true); }   // glPopClientAttrib
                    case 16 -> { if (id != 0) { for (int i = 0; i < 192; i++) if (gl.texture[i] == id) gl.texture[i] = 0; if (r.nextBoolean()) VpGlShadow.deleted(id); else VpGlShadow.deletedAll(r.nextBoolean() ? new int[] {id} : IntBuffer.wrap(new int[] {9, id, 9}, 1, 1)); for (var s : stack) for (int i = 0; i < 192; i++) if (((Model) s[0]).texture[i] == id) ((Model) s[0]).texture[i] = 0; } }
                    case 17 -> { gl.texture[u] = id; VpGlShadow.unitsBound(u, 1); }
                    case 19 -> { gl.clear = new float[] {id / 5f, u / 4f, 0, 1}; if (r.nextInt(3) == 0) gl.clear[2] = r.nextBoolean() ? 2 : -0f; VpGlShadow.clearColour(gl.clear[0], gl.clear[1], gl.clear[2], gl.clear[3]); }
                    case 18 -> { gl.cap[3] = r.nextBoolean(); VpGlShadow.enabled(3042, VpGlShadow.UNKNOWN); }   // glEnablei
                    default -> { fbo = id; NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, id); }
                }
                assert NoSync.state.draw < 0 || NoSync.state.draw == fbo : "no push or pop holds the framebuffer";
                for (int q = 0; q < 3; q++) {
                    int name = NAMES[r.nextInt(NAMES.length)], v = VpGlShadow.integer(name);
                    if (v != VpGlShadow.UNKNOWN) { known++; assert v == gl.integer(name) : round + "/" + step + " " + name + ": " + v + " not " + gl.integer(name); }
                    else { asked++; VpGlShadow.learn(name, gl.integer(name)); assert name == 32873 && VpGlShadow.integer(34016) == VpGlShadow.UNKNOWN || VpGlShadow.integer(name) == gl.integer(name); }
                    int c = r.nextInt(3) == 0 ? 2930 : CAPS[r.nextInt(CAPS.length)], on = VpGlShadow.on(c);
                    if (on != VpGlShadow.UNKNOWN) { known++; assert on == (gl.on(c) ? 1 : 0) : round + "/" + step + " " + c; }
                    else { asked++; VpGlShadow.learnOn(c, gl.on(c)); }
                }
                boolean s = r.nextBoolean();
                int[] a = new int[4];
                IntBuffer b = IntBuffer.allocate(6).position(1);
                if (VpGlShadow.four(s ? 3088 : 2978, a)) { known++; assert java.util.Arrays.equals(a, s ? gl.scissor : gl.view); assert VpGlShadow.four(s ? 3088 : 2978, b) && b.get(1) == a[0] && b.get(4) == a[3] && b.position() == 1; }
                else { asked++; VpGlShadow.learnFour(s ? 3088 : 2978, s ? gl.scissor.clone() : gl.view.clone()); }
                float[] c = new float[4];
                var d = java.nio.FloatBuffer.allocate(6).position(1);
                if (VpGlShadow.floats(3106, c)) { known++; assert java.util.Arrays.equals(c, gl.clear) && gl.clear[2] <= 1 : round + "/" + step; assert VpGlShadow.floats(3106, d) && d.get(1) == c[0] && d.get(4) == c[3] && d.position() == 1; }
                else asked++;
                assert !VpGlShadow.floats(2982, c) && !VpGlShadow.floats(3106, new float[3]);
            }
        }
        assert known > asked * 2 : known + " known, " + asked + " asked";
    }

    /** Viewpoint's own round: reset, bind, ask, draw, put back. */
    static void knownWithoutAsking() {
        VpGlShadow.resetForTest();
        for (int c : new int[] {3089, 3042, 2884, 2960}) VpGlShadow.enabled(c, 0);
        VpGlShadow.enabled(2929, 1);
        VpGlShadow.active(33984);
        VpGlShadow.bound(3553, 42);
        VpGlShadow.active(33985);
        VpGlShadow.bound(3553, 999);
        VpGlShadow.active(33984);
        assert VpGlShadow.integer(32873) == 42 && VpGlShadow.integer(34016) == 33984 : "unit 1 has its own";
        for (int c : new int[] {3089, 3042, 2884, 2960}) assert VpGlShadow.on(c) == 0;
        assert VpGlShadow.on(2929) == 1 && VpGlShadow.on(3008) == VpGlShadow.UNKNOWN;
        assert VpGlShadow.integer(37087) == VpGlShadow.UNKNOWN;
        VpGlShadow.learn(37087, 16);
        VpGlShadow.forget();
        assert VpGlShadow.integer(37087) == 16 : "the card's own number never changes" ;
    }

    /** GlCheck around an addon's drawing: its groups come back, bindings stay known. */
    static void onlyWhatThePopTouches() {
        knownWithoutAsking();
        VpGlShadow.active(33984); VpGlShadow.bound(3553, 42); VpGlShadow.enabled(2929, 1); VpGlShadow.vertexArray(5);
        NoSync.onViewport(1, 2, 3, 4);
        NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 9);
        VpGlShadow.pushed(549132);
        VpGlShadow.enabled(2929, 0); VpGlShadow.bound(3553, 43);
        assert !VpGlShadow.popped(false) : "no viewport among them";
        assert VpGlShadow.on(2929) == 1 && VpGlShadow.integer(32873) == 43 && VpGlShadow.integer(34229) == 5 && NoSync.state.draw == 9 && NoSync.state.viewportKnown;
        VpGlShadow.pushed(0x800);
        NoSync.onViewport(5, 6, 7, 8);
        assert !VpGlShadow.popped(false) && NoSync.state.viewport[0] == 1 && NoSync.state.viewport[3] == 4 && NoSync.state.draw == 9 : "the viewport comes back, the framebuffer was never away";
        NoSync.state.viewportKnown = false;
        VpGlShadow.pushed(0x800);
        NoSync.onViewport(5, 6, 7, 8);
        assert !VpGlShadow.popped(false) && !NoSync.state.viewportKnown : "unknown before, unknown again";
        assert VpGlShadow.popped(false) && VpGlShadow.on(2929) == VpGlShadow.UNKNOWN : "a pop whose push nobody saw";
    }

    /** Grassier Grass and Wind Sway: array textures, samplers, the numbered buffers, how to blend. */
    static void whatAddonsAskFor() {
        VpGlShadow.resetForTest();
        for (int name : new int[] {35869, 35097, 36675, 37075, 32969, 32968, 32971, 32970, 32777, 34877}) assert VpGlShadow.integer(name) == VpGlShadow.UNKNOWN : name;
        VpGlShadow.active(34044);   // unit 60
        VpGlShadow.bound(35866, 7); VpGlShadow.bound(3553, 8); VpGlShadow.sampler(60, 9); VpGlShadow.sampler(61, 10);
        assert VpGlShadow.integer(35869) == 7 && VpGlShadow.integer(32873) == 8 && VpGlShadow.integer(35097) == 9 : "each kind of its own";
        VpGlShadow.deleted(7);
        assert VpGlShadow.integer(35869) == 0 && VpGlShadow.integer(32873) == 8;
        VpGlShadow.samplersUnknown();
        assert VpGlShadow.integer(35097) == VpGlShadow.UNKNOWN;
        VpGlShadow.learn(35097, 4);
        assert VpGlShadow.integer(35097) == 4;
        VpGlShadow.buffer(36671, 3); VpGlShadow.buffer(37074, 5);
        VpGlShadow.bufferAt(37074, 1, 6); VpGlShadow.bufferAt(35345, 0, 99);
        assert VpGlShadow.integer(36675) == 3 && VpGlShadow.integer(37075) == 6 && VpGlShadow.integerAt(37075, 1) == 6 && VpGlShadow.integerAt(37075, 0) == VpGlShadow.UNKNOWN && VpGlShadow.integerAt(35368, 1) == VpGlShadow.UNKNOWN : "a numbered place is the plain one too";
        VpGlShadow.learnAt(37075, 0, 2); VpGlShadow.learnAt(37075, 8, 2);
        assert VpGlShadow.integerAt(37075, 0) == 2 && VpGlShadow.integerAt(37075, 8) == VpGlShadow.UNKNOWN;
        VpGlShadow.buffersDeleted();
        assert VpGlShadow.integer(36675) == VpGlShadow.UNKNOWN && VpGlShadow.integer(37075) == VpGlShadow.UNKNOWN && VpGlShadow.integerAt(37075, 1) == VpGlShadow.UNKNOWN;
        VpGlShadow.blend(770, 771, 1, 0); VpGlShadow.equation(32774, 32775);
        VpGlShadow.pushed(0x4000);
        VpGlShadow.blend(1, 1, 1, 1); VpGlShadow.equation(1, 1);
        VpGlShadow.pushed(0x100);
        VpGlShadow.popped(false);
        assert VpGlShadow.integer(32969) == 1 : "depth holds no blending";
        VpGlShadow.popped(false);
        assert VpGlShadow.integer(32969) == 770 && VpGlShadow.integer(32968) == 771 && VpGlShadow.integer(32971) == 1 && VpGlShadow.integer(32970) == 0 && VpGlShadow.integer(32777) == 32774 && VpGlShadow.integer(34877) == 32775 : "colour does";
        VpGlShadow.blend(VpGlShadow.UNKNOWN, VpGlShadow.UNKNOWN, VpGlShadow.UNKNOWN, VpGlShadow.UNKNOWN);
        assert VpGlShadow.integer(32969) == VpGlShadow.UNKNOWN;
        VpGlShadow.bound(35866, 7); VpGlShadow.sampler(60, 9);
        VpGlShadow.pushed(0x40000);
        VpGlShadow.bound(3553, 1); VpGlShadow.bound(3553, 8);
        VpGlShadow.popped(false);
        assert VpGlShadow.integer(35869) == 7 && VpGlShadow.integer(35097) == 9 && VpGlShadow.integer(32873) == 8 : "the same as before the push: brought back or not, it is that";
        VpGlShadow.pushed(0x40000);
        VpGlShadow.bound(35866, 2); VpGlShadow.sampler(60, 3); VpGlShadow.bound(3553, 1);
        VpGlShadow.popped(false);
        assert VpGlShadow.integer(35869) == VpGlShadow.UNKNOWN && VpGlShadow.integer(35097) == VpGlShadow.UNKNOWN && VpGlShadow.integer(32873) == VpGlShadow.UNKNOWN : "changed in between: which units come back is the driver's affair";
        VpGlShadow.bound(35866, 7); VpGlShadow.sampler(60, 9);
        VpGlShadow.pushed(0x40000);
        VpGlShadow.deleted(7); VpGlShadow.samplersUnknown();
        VpGlShadow.bound(35866, 7); VpGlShadow.sampler(60, 9);   // new ones that got the same names
        VpGlShadow.popped(false);
        assert VpGlShadow.integer(35869) == VpGlShadow.UNKNOWN && VpGlShadow.integer(35097) == VpGlShadow.UNKNOWN : "what was pushed is gone";
        assert VpGlShadow.program(5) == VpGlShadow.UNKNOWN;
        VpGlShadow.learnProgram(5, false); VpGlShadow.learnProgram(6, true);
        assert VpGlShadow.program(5) == VpGlShadow.UNKNOWN && VpGlShadow.program(6) == 1 : "only a yes is kept";
        NoSync.onProgramGone(6);
        assert VpGlShadow.program(6) == VpGlShadow.UNKNOWN;
    }

    static void otherThreadsAndOff() throws Exception {
        knownWithoutAsking();
        VpGlShadow.active(33984); VpGlShadow.bound(3553, 42);
        var other = new Thread(() -> { VpGlShadow.bound(3553, 7); assert VpGlShadow.integer(32873) == VpGlShadow.UNKNOWN; });
        other.start();
        other.join();
        assert VpGlShadow.integer(32873) == 42;
        NoSync.stateGuard.on = false;
        assert VpGlShadow.integer(32873) == VpGlShadow.UNKNOWN : "no answers without bakeNoSyncState";
        VpGlShadow.pushed(0xFFFFF); VpGlShadow.bound(3553, 7); VpGlShadow.enabled(3042, 1);
        assert !VpGlShadow.popped(false);
        VpGlShadow.bound(3553, 8);
        NoSync.stateGuard.on = true;
        assert VpGlShadow.integer(32873) == 8 : "but it kept listening";
    }

    static void checkedAgainstTheDriver() {
        VpGlShadow.resetForTest();
        NoSync.check = true;
        int[] asked = {0};
        VpGlShadow.driver = name -> { asked[0]++; return false; };
        VpGlShadow.enabled(2929, 1);
        int before = NoSync.checker.mismatches, last = 1;
        for (int i = 0; i < 256 && last == 1; i++) last = VpGlShadow.on(2929);
        assert asked[0] == 1 && last == 0 && NoSync.checker.mismatches == before + 1 && VpGlShadow.on(2929) == 0 : "one in 256, and the driver is right";
        NoSync.check = false;
    }

    /** glGetInteger's hook asks NoSync, which asks this record. */
    static void throughTheExistingHook() {
        VpGlShadow.resetForTest();
        VpGlShadow.vertexArray(5);
        assert NoSync.onGetInteger(34229) && NoSync.onGetIntegerExit(34229, 0) == 5 : "known: answered";
        VpGlShadow.vertexArray(VpGlShadow.UNKNOWN);
        assert !NoSync.onGetInteger(34229) && NoSync.onGetIntegerExit(34229, 8) == 8 && VpGlShadow.integer(34229) == 8 : "unknown: the driver is asked once";
    }
}
