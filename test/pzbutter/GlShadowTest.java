package pzbutter;

/** Plan 39 C7: the shadow answers readbacks once the hooks have seen the state, and says UNKNOWN after invalidate(). */
final class GlShadowTest {
    private GlShadowTest() {}

    private static final int TEX0 = 0x84C0, TEX_2D = 0x0DE1, ARRAY = 0x8892, FRAMEBUFFER = 0x8D40, DRAW = 0x8CA9, READ = 0x8CA8;

    /** C-317: a pop (glPopAttrib, glPopClientAttrib) restores bindings and the viewport with no bind call: the shadow says UNKNOWN again. */
    static void popInvalidates() {
        boolean wasOn = GlCounts.guard.on;
        try {
            GlCounts.guard.on = true;
            GlShadow.resetForTest();
            GlShadow.program(7); GlShadow.buffer(ARRAY, 5); GlShadow.viewport(0, 0, 800, 600); GlShadow.framebuffer(FRAMEBUFFER, 3);
            assert GlShadow.program() == 7 && GlShadow.arrayBuffer() == 5 && GlShadow.drawFbo() == 3 && GlShadow.viewport(new int[4]) : "fed";
            GlShadow.popped();
            assert GlShadow.program() == GlShadow.UNKNOWN && GlShadow.arrayBuffer() == GlShadow.UNKNOWN && GlShadow.drawFbo() == GlShadow.UNKNOWN
                && !GlShadow.viewport(new int[4]) : "after a pop nothing known survives";
            GlShadow.buffer(ARRAY, 6);
            assert GlShadow.arrayBuffer() == 6 : "and the shadow feeds again";
        } finally {
            GlCounts.guard.on = wasOn;
            GlShadow.resetForTest();
        }
    }

    /** C-554: the driver answers a texture binding for the active unit only; a read of another unit must ask with that unit active. */
    static void readsAnotherUnit() {
        boolean wasOn = GlCounts.guard.on;
        GlShadow.Driver saved = GlShadow.driver;
        int[] active = {TEX0}, bound = {378, 1660, 311};
        GlShadow.driver = new GlShadow.Driver() {
            public int integer(int pname) { return pname == 0x84E0 ? active[0] : bound[active[0] - TEX0]; }
            public void viewport(int[] out) {}
            public void activeTexture(int unitEnum) { active[0] = unitEnum; GlShadow.activeTexture(unitEnum); }   // the hook sees our call too
        };
        try {
            GlCounts.guard.on = true;
            GlShadow.resetForTest();
            GlShadow.activeTexture(TEX0);
            assert GlShadow.readTexture2d(1) == 1660 && active[0] == TEX0 : "unknown unit: its own binding, the active unit put back";
            GlShadow.resetForTest();
            GlShadow.activeTexture(TEX0 + 2); GlShadow.texture(TEX_2D, 311);
            GlShadow.activeTexture(TEX0);
            GlShadow.check = true;
            assert GlShadow.readTexture2d(2) == 311 && GlShadow.disagreements == 0 && active[0] == TEX0 : "the check compares the same unit";
        } finally {
            GlShadow.driver = saved;
            GlShadow.resetForTest();
            GlCounts.guard.on = wasOn;
        }
    }

    static void run() {
        popInvalidates();
        readsAnotherUnit();
        boolean wasOn = GlCounts.guard.on;
        GlShadow.Driver saved = GlShadow.driver;
        int[] asked = {0};
        int[] state = {7, TEX0 + 1, 5, 3, 4, 9};   // program, active texture, array buffer, draw fbo, read fbo, 2D binding
        GlShadow.driver = new GlShadow.Driver() {
            public int integer(int pname) {
                asked[0]++;
                return switch (pname) { case 0x8B8D -> state[0]; case 0x84E0 -> state[1]; case 0x8894 -> state[2]; case 0x8CA6 -> state[3]; case 0x8CAA -> state[4]; case 0x8069 -> state[5]; default -> -1; };
            }
            public void viewport(int[] out) { asked[0]++; out[0] = 0; out[1] = 0; out[2] = 800; out[3] = 600; }
            public void activeTexture(int unitEnum) { state[1] = unitEnum; GlShadow.activeTexture(unitEnum); }
        };
        try {
            GlCounts.guard.on = true;
            GlShadow.resetForTest();
            assert GlShadow.program() == GlShadow.UNKNOWN && GlShadow.activeTexture() == GlShadow.UNKNOWN && GlShadow.arrayBuffer() == GlShadow.UNKNOWN
                && GlShadow.drawFbo() == GlShadow.UNKNOWN && GlShadow.texture2d(1) == GlShadow.UNKNOWN && !GlShadow.viewport(new int[4]) : "nothing seen yet";
            GlShadow.program(7);
            GlShadow.activeTexture(TEX0 + 1);
            GlShadow.texture(TEX_2D, 9);
            GlShadow.buffer(ARRAY, 5);
            GlShadow.framebuffer(FRAMEBUFFER, 3);
            GlShadow.viewport(0, 0, 800, 600);
            assert GlShadow.program() == 7 && GlShadow.activeTexture() == TEX0 + 1 && GlShadow.texture2d(1) == 9 && GlShadow.arrayBuffer() == 5 : "a hooked bind updates the shadow";
            assert GlShadow.drawFbo() == 3 && GlShadow.readFbo() == 3 : "GL_FRAMEBUFFER sets both";
            GlShadow.framebuffer(DRAW, 4);
            assert GlShadow.drawFbo() == 4 && GlShadow.readFbo() == 3;
            int[] vp = new int[4];
            assert GlShadow.viewport(vp) && vp[2] == 800 && vp[3] == 600;
            asked[0] = 0;
            assert GlShadow.readProgram() == 7 && GlShadow.readActiveTexture() == TEX0 + 1 && GlShadow.readArrayBuffer() == 5 && GlShadow.readTexture2d(1) == 9 && asked[0] == 0 : "known state: no driver call";
            assert GlShadow.readProgram() == state[0] && GlShadow.readArrayBuffer() == state[2] : "the getter equals the driver";
            GlShadow.invalidate();
            assert GlShadow.program() == GlShadow.UNKNOWN && GlShadow.texture2d(1) == GlShadow.UNKNOWN && GlShadow.drawFbo() == GlShadow.UNKNOWN && !GlShadow.viewport(vp) : "after invalidate: UNKNOWN";
            assert GlShadow.readProgram() == 7 && asked[0] == 1 && GlShadow.program() == 7 : "one driver call, then known";
            assert GlShadow.readProgram() == 7 && asked[0] == 1;
            GlShadow.readViewport(vp);
            assert asked[0] == 2 && vp[2] == 800;
            GlShadow.readViewport(vp);
            assert asked[0] == 2 : "viewport learned";
            GlShadow.texture(TEX_2D, 2);   // unit unknown: the counter assumes unit 0, a read must not
            assert GlShadow.texture2d(0) == GlShadow.UNKNOWN : "a bind with the unit unknown is not recorded for reads";
            GlShadow.invalidate();
            GlShadow.buffer(ARRAY, 5);
            GlShadow.bufferDeleted(5);
            assert GlShadow.arrayBuffer() == GlShadow.UNKNOWN : "a deleted buffer is no binding";
            // off: the driver answers and nothing is learned
            GlCounts.guard.on = false;
            GlShadow.invalidate();
            asked[0] = 0;
            assert GlShadow.readProgram() == 7 && GlShadow.readProgram() == 7 && asked[0] == 2 && GlShadow.program() == GlShadow.UNKNOWN : "hooks off: the driver each time";
            // devGlStateCheck: a disagreement is counted
            GlCounts.guard.on = true;
            GlShadow.resetForTest();
            GlShadow.check = true;
            GlShadow.program(8);                 // the shadow says 8, the driver 7
            assert GlShadow.readProgram() == 7 && GlShadow.disagreements == 1 : "the check counts the disagreement";
        } finally {
            GlShadow.driver = saved;
            GlShadow.resetForTest();
            GlCounts.guard.on = wasOn;
        }
        System.out.println("[GlShadowTest] ok");
    }
}
