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
        if (VpJar.missing("VpReadbacksTest")) return;
        try (var l = new VpJar.Loader()) {
            String gl = "org/lwjgl/opengl/GL15", us = "pzbutter/VpReadbacks";
            for (String c : VpReadbacks.READERS) {
                byte[] was = l.bytes(c), is = l.with(c, (b, x) -> VpReadbacks.rewriteReader(b, x, c)).own.get(c);
                assert VpJar.calls(is, null, gl, "glGetBufferSubData") == 0 && VpJar.calls(is, null, us, "fetch") == 1 && VpJar.calls(is, null, us, "allocate") == VpJar.calls(was, null, gl, "glBufferData")
                    && VpJar.calls(is, null, us, "bind") == VpJar.calls(was, null, gl, "glBindBuffer") && VpJar.calls(is, null, gl, "glDeleteBuffers") == 0 : c;
                assert VpReadbacks.rewriteReader(is, l, c) == null : c + " already rewritten";
            }
            byte[] flash = l.with(VpReadbacks.FLASH, VpReadbacks::rewriteFlash).own.get(VpReadbacks.FLASH);
            assert VpJar.calls(flash, "draw", us, "copyTable") == 1 && VpJar.calls(flash, "draw", us, "drawn") == 2 && VpJar.calls(flash, "draw", us, "bindTable") == 2 && VpJar.calls(flash, "draw", "org/lwjgl/opengl/GL11", "glReadPixels") == 0;
        }
        System.out.println("VpReadbacksTest ok");
    }
}
