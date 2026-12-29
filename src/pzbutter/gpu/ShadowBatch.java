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

    public static final Guard guard = Guard.auto("shadowBatch");
    static final String CLS = "zombie/iso/fboRenderChunk/FBORenderShadows", VBO = "zombie/core/opengl/VBORenderer";
    private static final LongAdder WORK = Work.counter("shadowBatch");

    // render thread, one FBORenderShadows.render at a time
    private static final Matrix4f inverse = new Matrix4f(), relative = new Matrix4f();
    private static float base00, base01, base02, base10, base11, base12, base20, base21, base22, base30, base31, base32;
    private static float tx, ty, tz;
    private static boolean pushed, own, translateOnly;
    private static int pushedMode = 5888;

    /** The shadow's corner (x, y, z) as the first shadow's matrix has to get it to put it in the same place. */
    static Vector3f moved(Matrix4f relative, float x, float y, float z, Vector3f to) { return relative.transformPosition(x, y, z, to); }

    /** Precomputes the inverse of the first shadow's affine matrix and saves its upper 3x3 + translation for zero-slope fast path. */
    static void setBase(Matrix4f m) {
        m.invertAffine(inverse);
        base00 = m.m00(); base01 = m.m01(); base02 = m.m02();
        base10 = m.m10(); base11 = m.m11(); base12 = m.m12();
        base20 = m.m20(); base21 = m.m21(); base22 = m.m22();
        base30 = m.m30(); base31 = m.m31(); base32 = m.m32();
    }

    /** Computes relative transform for shadow matrix m: pure translation fast path (~95% flat ground) or affine mul. */
    static void nextMatrix(Matrix4f m) {
        if (m.m00() == base00 && m.m01() == base01 && m.m02() == base02
                && m.m10() == base10 && m.m11() == base11 && m.m12() == base12
                && m.m20() == base20 && m.m21() == base21 && m.m22() == base22) {
            float dx = m.m30() - base30, dy = m.m31() - base31, dz = m.m32() - base32;
            tx = inverse.m00() * dx + inverse.m10() * dy + inverse.m20() * dz;
            ty = inverse.m01() * dx + inverse.m11() * dy + inverse.m21() * dz;
            tz = inverse.m02() * dx + inverse.m12() * dy + inverse.m22() * dz;
            translateOnly = true;
        } else {
            inverse.mulAffine(m, relative);
            translateOnly = false;
        }
    }

    static float movedX(float x, float y, float z) {
        return translateOnly ? x + tx : relative.m00() * x + relative.m10() * y + relative.m20() * z + relative.m30();
    }
    static float movedY(float x, float y, float z) {
        return translateOnly ? y + ty : relative.m01() * x + relative.m11() * y + relative.m21() * z + relative.m31();
    }
    static float movedZ(float x, float y, float z) {
        return translateOnly ? z + tz : relative.m02() * x + relative.m12() * y + relative.m22() * z + relative.m32();
    }

    // In place of the calls in render(), receiver first. Public: the rewritten class calls them.

    public static void push(VBORenderer r, int mode, Matrix4f m) {
        if (!pushed) {
            r.cmdPushAndLoadMatrix(mode, m);
            own = true;
            if (guard.on && VboMerge.guard.on) {
                Threads.assertRender("shadowBatch push");
                pushed = true;
                pushedMode = mode;
                setBase(m);
            }
            return;
        }
        own = false;
        nextMatrix(m);
        WORK.increment();
    }

    public static void quad(VBORenderer v, float x0, float y0, float z0, float u0, float v0, float d0, float x1, float y1, float z1, float u1, float v1, float d1,
                            float x2, float y2, float z2, float u2, float v2, float d2, float x3, float y3, float z3, float u3, float v3, float d3, float r, float g, float b, float a) {
        if (!own) {
            if (translateOnly) {
                float dx = tx, dy = ty, dz = tz;
                x0 += dx; y0 += dy; z0 += dz;
                x1 += dx; y1 += dy; z1 += dz;
                x2 += dx; y2 += dy; z2 += dz;
                x3 += dx; y3 += dy; z3 += dz;
            } else {
                Matrix4f rel = relative;
                float m00 = rel.m00(), m01 = rel.m01(), m02 = rel.m02();
                float m10 = rel.m10(), m11 = rel.m11(), m12 = rel.m12();
                float m20 = rel.m20(), m21 = rel.m21(), m22 = rel.m22();
                float m30 = rel.m30(), m31 = rel.m31(), m32 = rel.m32();
                float nx, ny, nz;
                nx = m00 * x0 + m10 * y0 + m20 * z0 + m30; ny = m01 * x0 + m11 * y0 + m21 * z0 + m31; nz = m02 * x0 + m12 * y0 + m22 * z0 + m32; x0 = nx; y0 = ny; z0 = nz;
                nx = m00 * x1 + m10 * y1 + m20 * z1 + m30; ny = m01 * x1 + m11 * y1 + m21 * z1 + m31; nz = m02 * x1 + m12 * y1 + m22 * z1 + m32; x1 = nx; y1 = ny; z1 = nz;
                nx = m00 * x2 + m10 * y2 + m20 * z2 + m30; ny = m01 * x2 + m11 * y2 + m21 * z2 + m31; nz = m02 * x2 + m12 * y2 + m22 * z2 + m32; x2 = nx; y2 = ny; z2 = nz;
                nx = m00 * x3 + m10 * y3 + m20 * z3 + m30; ny = m01 * x3 + m11 * y3 + m21 * z3 + m31; nz = m02 * x3 + m12 * y3 + m22 * z3 + m32; x3 = nx; y3 = ny; z3 = nz;
            }
        }
        v.addQuadDepth(x0, y0, z0, u0, v0, d0, x1, y1, z1, u1, v1, d1, x2, y2, z2, u2, v2, d2, x3, y3, z3, u3, v3, d3, r, g, b, a);
    }

    public static void pop(VBORenderer r, int mode) { if (!pushed) r.cmdPopMatrix(mode); }

    /** All shadows are queued: the matrix goes, and they are drawn. */
    public static void flush(VBORenderer r) {
        if (pushed) { pushed = false; r.cmdPopMatrix(pushedMode); }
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
