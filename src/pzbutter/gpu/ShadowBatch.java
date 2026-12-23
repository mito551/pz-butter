package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.util.concurrent.atomic.LongAdder;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import zombie.core.opengl.VBORenderer;

/**
 * shadowBatch (audit R-01): each shadow on the ground is drawn with a matrix of its own, so a horde costs a matrix, a set of GL state and
 * a draw call per zombie. The first shadow's matrix stays for all shadows of the level, and the corners of the others are turned into
 * its coordinates first; without a matrix between them vboRunMerge makes one draw of all shadows in a row with the same picture. Same
 * order, colours and depths (the game gives each corner its depth). The corners go through one more multiplication in float, far
 * below a pixel.
 */
@On(Threads.Kind.ANY)
public final class ShadowBatch {
    private ShadowBatch() {}

    public static final Guard guard = new Guard("shadowBatch");
    static final String CLS = "zombie/iso/fboRenderChunk/FBORenderShadows", VBO = "zombie/core/opengl/VBORenderer";
    private static final LongAdder WORK = Work.counter("shadowBatch");

    static void init() { guard.arm(); }

    // render thread, one FBORenderShadows.render at a time
    private static final Matrix4f inverse = new Matrix4f(), relative = new Matrix4f();
    private static final Vector3f corner = new Vector3f();
    private static boolean pushed, own;   // own: this shadow is drawn with the matrix that is pushed

    /** The shadow's corner (x, y, z) as the first shadow's matrix has to get it to put it in the same place. */
    static Vector3f moved(Matrix4f relative, float x, float y, float z, Vector3f to) { return relative.transformPosition(x, y, z, to); }

    // In place of the calls in render(), receiver first. Public: the rewritten class calls them.

    public static void push(VBORenderer r, int mode, Matrix4f m) {
        if (!pushed) {
            r.cmdPushAndLoadMatrix(mode, m);
            own = true;
            if (guard.on) { Threads.assertRender("shadowBatch push"); pushed = true; m.invert(inverse); }
            return;
        }
        own = false;
        inverse.mul(m, relative);
        WORK.increment();
    }

    public static void quad(VBORenderer v, float x0, float y0, float z0, float u0, float v0, float d0, float x1, float y1, float z1, float u1, float v1, float d1,
                            float x2, float y2, float z2, float u2, float v2, float d2, float x3, float y3, float z3, float u3, float v3, float d3, float r, float g, float b, float a) {
        if (!own) {
            Vector3f c = moved(relative, x0, y0, z0, corner); x0 = c.x; y0 = c.y; z0 = c.z;
            c = moved(relative, x1, y1, z1, corner); x1 = c.x; y1 = c.y; z1 = c.z;
            c = moved(relative, x2, y2, z2, corner); x2 = c.x; y2 = c.y; z2 = c.z;
            c = moved(relative, x3, y3, z3, corner); x3 = c.x; y3 = c.y; z3 = c.z;
        }
        v.addQuadDepth(x0, y0, z0, u0, v0, d0, x1, y1, z1, u1, v1, d1, x2, y2, z2, u2, v2, d2, x3, y3, z3, u3, v3, d3, r, g, b, a);
    }

    public static void pop(VBORenderer r, int mode) { if (!pushed) r.cmdPopMatrix(mode); }

    /** All shadows are queued: the matrix goes, and they are drawn. */
    public static void flush(VBORenderer r) {
        if (pushed) { pushed = false; r.cmdPopMatrix(5888); }
        r.flush();
    }

    private static final java.util.Map<String, String> HOOKS = java.util.Map.of("cmdPushAndLoadMatrix", "push", "addQuadDepth", "quad", "cmdPopMatrix", "pop", "flush", "flush");

    private static String hook(CodeElement e) { return e instanceof InvokeInstruction i && i.owner().asInternalName().equals(VBO) ? HOOKS.get(i.name().stringValue()) : null; }

    /** Null unless render() holds the four calls once each, in this order. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("ShadowBatch.rewrite: another class");
        StringBuilder order = new StringBuilder();
        for (var x : m.methods()) if (x.methodName().equalsString("render") && x.code().isPresent())
            for (var e : x.code().get().elementList()) { String k = hook(e); if (k != null) order.append(k).append(' '); }
        if (!order.toString().equals("push quad pop flush ")) return Miss.because("ShadowBatch.rewrite: the calls are " + order);
        ClassDesc me = ClassDesc.of("pzbutter.ShadowBatch"), vbo = ClassDesc.ofInternalName(VBO);
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("render"), (cb, e) -> {
            String k = hook(e);
            if (k == null) cb.with(e); else cb.invokestatic(me, k, ((InvokeInstruction) e).typeSymbol().insertParameterTypes(0, vbo));
        });
    }
}
