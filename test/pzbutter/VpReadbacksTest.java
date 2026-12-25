package pzbutter;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.HashMap;
import org.lwjgl.system.MemoryUtil;

/** VpReadbacks: what is mapped is read from memory, the installed classes take the edits. The card's side is checked by docs/tools/gl-lab (RealGl). */
public final class VpReadbacksTest {
    @SuppressWarnings("unchecked")
    public static void run() throws Exception {
        ByteBuffer card = MemoryUtil.memAlloc(64);
        FloatBuffer to = MemoryUtil.memAllocFloat(8);
        try {
            for (int i = 0; i < 16; i++) card.putFloat(i * 4, i);
            VpReadbacks.resetForTest();
            ((HashMap<Integer, ByteBuffer>) VpJar.field(VpReadbacks.class, "mapped").get(null)).put(5, card);
            VpJar.field(VpReadbacks.class, "pack").setInt(null, 5);
            to.position(1).limit(7);
            VpReadbacks.fetch(0x88EB, 8, to);   // reaches no OpenGL: there is no context here
            assert to.position() == 1 && to.limit() == 7 && to.get(1) == 2 && to.get(6) == 7 : "from the third number on, into the free part";
        } finally { VpReadbacks.resetForTest(); MemoryUtil.memFree(card); MemoryUtil.memFree(to); }
        VpReadbacks.copyTable(0, 0, 1, 1, 0, 0, 0);   // nothing drawn: nothing copied, and again no OpenGL
        VpReadbacks.drawn();
        assert VpJar.field(VpReadbacks.class, "drawn").getBoolean(null);
        VpReadbacks.resetForTest();
        copies();
        if (VpJar.missing("VpReadbacksTest")) return;
        try (var l = new VpJar.Loader()) {
            String gl = "org/lwjgl/opengl/GL15", us = "pzbutter/VpReadbacks";
            for (String c : VpReadbacks.READERS) {
                byte[] was = l.bytes(c), is = l.with(c, (b, x) -> VpReadbacks.rewriteReader(b, x, c)).own.get(c);
                assert VpJar.calls(is, null, gl, "glGetBufferSubData") == 0 && VpJar.calls(is, null, us, "fetch") == 1 && VpJar.calls(is, null, us, "allocate") == VpJar.calls(was, null, gl, "glBufferData")
                    && VpJar.calls(is, null, us, "bind") == VpJar.calls(was, null, gl, "glBindBuffer") && VpJar.calls(is, null, gl, "glDeleteBuffers") == 0 : c;
                int copies = VpJar.calls(was, null, "org/lwjgl/opengl/GL11", "glReadPixels");
                assert copies == (c.endsWith("GrassStorage") ? 0 : 1) && VpJar.calls(is, null, us, "copy") == copies && VpJar.calls(is, null, us, "attach") == copies && VpJar.calls(is, null, "org/lwjgl/opengl/GL11", "glReadPixels") == 0 : c;
                assert VpReadbacks.rewriteReader(is, l, c) == null : c + " already rewritten";
            }
            byte[] flash = l.with(VpReadbacks.FLASH, VpReadbacks::rewriteFlash).own.get(VpReadbacks.FLASH);
            assert VpJar.calls(flash, "draw", us, "copyTable") == 1 && VpJar.calls(flash, "draw", us, "drawn") == 2 && VpJar.calls(flash, "draw", us, "bindTable") == 2 && VpJar.calls(flash, "draw", "org/lwjgl/opengl/GL11", "glReadPixels") == 0 && VpJar.calls(flash, "fbo", us, "attach") == 1;
            byte[] was = l.bytes(VpReadbacks.AIR), air = l.with(VpReadbacks.AIR, VpReadbacks::rewriteAir).own.get(VpReadbacks.AIR);
            assert VpJar.calls(air, null, us, "copy") == 1 && VpJar.calls(air, null, us, "attach") == 1 && VpJar.calls(air, null, us, "bind") == VpJar.calls(was, null, gl, "glBindBuffer") && VpJar.calls(air, null, "org/lwjgl/opengl/GL11", "glReadPixels") == 0;
        }
        System.out.println("VpReadbacksTest ok");
    }

    /** Which copies the card's own program takes; every other one must stay with glReadPixels. */
    private static void copies() {
        boolean on = NoSync.guard.on, state = NoSync.stateGuard.on;
        try {
            NoSync.guard.on = NoSync.stateGuard.on = true;
            NoSync.programs.used(7);
            NoSync.state.bound(0x8D40, 3);
            VpCopies.attached(0x8D40, 0x8CE0, 3553, 11, 0);
            assert VpCopies.source() == 11 : "what the framebuffer read from draws into";
            NoSync.state.bound(0x8CA9, 4);
            assert VpCopies.source() == 11 : "another framebuffer to draw into leaves the one to read from";
            VpCopies.attached(0x8D40, 0x8CE0, 3553, 12, 0);
            assert VpCopies.source() == 11 : "that one's texture is its own";
            NoSync.state.bound(0x8D40, 4);
            assert VpCopies.source() == 12;
            VpCopies.attached(0x8D40, 0x8D00, 3553, 13, 0);
            assert VpCopies.source() == 12 : "a depth texture is not what glReadPixels reads here";
            VpCopies.attached(0x8D40, 0x8CE0, 3553, 12, 1);
            assert VpCopies.source() == 0 : "not the first level: unknown";
            VpCopies.attached(0x8D40, 0x8CE0, 3553, 12, 0);
            NoSync.state.forgetBindings();
            assert VpCopies.source() == 0 : "unknown framebuffer";
            VpCopies.attached(0x8D40, 0x8CE0, 3553, 14, 0);
            assert VpCopies.source() == 0 : "nothing is learned for an unknown one";
            NoSync.state.bound(0x8D40, 4);
            NoSync.programs.forget();
            assert VpCopies.source() == 0 : "the program to go back to is unknown";
            NoSync.programs.used(7);
            NoSync.stateGuard.on = false;
            assert VpCopies.source() == 0 : "the record is off";
            assert VpCopies.numbers(6403, 5126) == 1 && VpCopies.numbers(33319, 5126) == 2 && VpCopies.numbers(6408, 5126) == 4 && VpCopies.numbers(6403, 5121) == 0 && VpCopies.numbers(6408, 5121) < 0 && VpCopies.numbers(6402, 5126) < 0;
            assert VpCopies.words(128, 72, 2) == 18432 && VpCopies.words(5, 3, 0) == 4 && VpCopies.words(1, 1, 1) == 1;
        } finally { NoSync.guard.on = on; NoSync.stateGuard.on = state; NoSync.programs.forget(); NoSync.state.forget(); VpCopies.resetForTest(); }
    }
}
