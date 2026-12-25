package pzbutter;

import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

/**
 * Viewpoint reads five small results back from the card (brightness, what is under the mouse, what hides what, how much grass was drawn). It waits for a
 * fence without blocking, then fetches the bytes with glGetBufferSubData: a threaded driver finishes all queued work before it hands them over, 0.35 ms
 * a frame together once {@link VpGlShadow} answers the questions before them (2026-12-24). These buffers now stay mapped, so the bytes are read from memory:
 * the mapping is coherent and the fence has passed, which is what OpenGL asks for. The flashlight's light table is copied every frame even while no
 * flashlight was on since the last copy; that copy is left out. The six glReadPixels calls that fill these buffers
 * wait the same way; {@link VpCopies} does them. Render thread. Off: {@code overrides=-vp.readbacksMapped}.
 */
public final class VpReadbacks {
    private VpReadbacks() {}

    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "readbacksMapped");
    static final String[] READERS = {"viewpoint/render/EyeMeter", "viewpoint/render/MousePick", "viewpoint/render/FarOcclusion", "viewpoint/render/ReflectionGate", "viewpoint/render/GrassStorage"};
    static final String FLASH = "viewpoint/render/FlashBounce", AIR = "viewpoint/render/AirLuts";
    private static final String GL15_ = "org/lwjgl/opengl/GL15", GL11_ = "org/lwjgl/opengl/GL11", GL30_ = "org/lwjgl/opengl/GL30";

    private static final int PACK = 0x88EB, COPY_WRITE = 0x8F37, STREAM_READ = 0x88E1;
    private static final int READ = 1, PERSISTENT = 0x40, COHERENT = 0x80, IN_MAIN_MEMORY = 0x200;
    /** Buffer name -> its mapped bytes. Five buffers; one more after each change of the window's size replaces the one deleted. */
    private static final HashMap<Integer, ByteBuffer> mapped = new HashMap<>();
    private static int pack, copyWrite;

    // ---- the five readers ----

    public static void bind(int target, int id) {
        GL15.glBindBuffer(target, id);
        if (target == PACK) pack = id;
        else if (target == COPY_WRITE) copyWrite = id;
    }

    private static int bound(int target) { return target == PACK ? pack : target == COPY_WRITE ? copyWrite : 0; }

    /** glBufferData without data: a buffer to be read back is made to stay mapped. */
    public static void allocate(int target, long size, int usage) {
        int id = bound(target);
        if (id != 0 && usage == STREAM_READ && size > 0 && gate.on && GL.getCapabilities().glBufferStorage != 0L) {
            GL44.glBufferStorage(target, size + 3 & ~3L, READ | PERSISTENT | COHERENT | IN_MAIN_MEMORY);
            try {
                ByteBuffer m = GL30.glMapBufferRange(target, 0L, size, READ | PERSISTENT | COHERENT);
                if (m != null) mapped.put(id, m);   // else it is a buffer like before, only of fixed size
            } catch (Throwable t) { gate.fail(t); }
        } else GL15.glBufferData(target, size, usage);
    }

    /** True when the bytes came from the mapping. */
    private static boolean copied(int target, long from, long address, long bytes) {
        ByteBuffer m = gate.on ? mapped.get(bound(target)) : null;
        if (m == null || from < 0 || from + bytes > m.capacity()) return false;
        MemoryUtil.memCopy(MemoryUtil.memAddress(m, 0) + from, address, bytes);
        return true;
    }

    public static void fetch(int target, long from, FloatBuffer to) { if (!copied(target, from, MemoryUtil.memAddress(to), 4L * to.remaining())) GL15.glGetBufferSubData(target, from, to); }

    public static void fetch(int target, long from, IntBuffer to) { if (!copied(target, from, MemoryUtil.memAddress(to), 4L * to.remaining())) GL15.glGetBufferSubData(target, from, to); }

    public static void fetch(int target, long from, ByteBuffer to) { if (!copied(target, from, MemoryUtil.memAddress(to), to.remaining())) GL15.glGetBufferSubData(target, from, to); }

    /** Deleting a buffer ends its mapping. */
    public static void delete(int id) {
        mapped.remove(id);
        if (pack == id) pack = 0;
        if (copyWrite == id) copyWrite = 0;
        GL15.glDeleteBuffers(id);
    }

    public static void attach(int target, int at, int kind, int texture, int level) {
        GL30.glFramebufferTexture2D(target, at, kind, texture, level);
        VpCopies.attached(target, at, kind, texture, level);
    }

    /** glReadPixels into the buffer bound for it. */
    public static void copy(int x, int y, int w, int h, int format, int type, long at) {
        try {
            if (gate.on && x == 0 && y == 0 && at == 0 && (type != GL11.GL_UNSIGNED_BYTE || mapped.containsKey(pack)) && VpCopies.queued(pack, w, h, format, type)) return;
        } catch (Throwable t) { gate.fail(t); }
        GL11.glReadPixels(x, y, w, h, format, type, at);
    }

    private static Edit ours(int want, String owner, String name, String type, String as) {
        ClassDesc self = ClassDesc.of(VpReadbacks.class.getName());
        return Edit.at(want, Edit.call(owner, name, type), (cb, e, n) -> cb.invokestatic(self, as, ((InvokeInstruction) e).typeSymbol()));
    }

    private static Edit attach(int want) { return ours(want, GL30_, "glFramebufferTexture2D", "(IIIII)V", "attach"); }

    private static Edit copy(int want) { return ours(want, GL11_, "glReadPixels", "(IIIIIIJ)V", "copy"); }

    static byte[] rewriteReader(byte[] bytes, ClassLoader loader, String cls) {
        int copies = cls.endsWith("GrassStorage") ? 0 : 1;
        return Edit.in(bytes, loader, cls, null, ours(Edit.atLeast(4), GL15_, "glBindBuffer", "(II)V", "bind"), ours(Edit.atLeast(1), GL15_, "glBufferData", "(IJI)V", "allocate"), ours(1, GL15_, "glGetBufferSubData", null, "fetch"),
            ours(cls.endsWith("ReflectionGate") ? 1 : 0, GL15_, "glDeleteBuffers", "(I)V", "delete"), attach(copies), copy(copies));
    }

    static byte[] rewriteAir(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, AIR, null, ours(Edit.atLeast(4), GL15_, "glBindBuffer", "(II)V", "bind"), attach(1), copy(1));
    }

    // ---- the flashlight's light table ----

    private static boolean drawn;
    private static int copiedInto;

    /** Something was drawn into the table (eased, or the clear when the light goes out). */
    public static void drawn() { drawn = true; }

    public static void bindTable(int target, int id) {
        bind(target, id);
        if (target == PACK && id != 0 && id != copiedInto) { drawn = true; copiedInto = id; }   // a new table
    }

    /** glReadPixels into the table. */
    public static void copyTable(int x, int y, int w, int h, int format, int type, long at) {
        if (drawn || !gate.on) copy(x, y, w, h, format, type, at);
        drawn = false;
    }

    static byte[] rewriteFlash(byte[] bytes, ClassLoader loader) {
        ClassDesc self = ClassDesc.of(VpReadbacks.class.getName());
        Edit.Put mark = (cb, e, n) -> cb.with(e).invokestatic(self, "drawn", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void));
        byte[] drawing = Edit.in(bytes, loader, FLASH, "draw", Edit.at(1, Edit.call(FLASH, "eased", null), mark), Edit.at(1, Edit.call(GL11_, "glClear", "(I)V"), mark),
            ours(2, GL15_, "glBindBuffer", "(II)V", "bindTable"), ours(1, GL11_, "glReadPixels", "(IIIIIIJ)V", "copyTable"));
        return drawing == null ? null : Edit.in(drawing, loader, FLASH, "fbo", attach(1));
    }

    static void resetForTest() { mapped.clear(); pack = copyWrite = copiedInto = 0; drawn = false; VpCopies.resetForTest(); }
}
