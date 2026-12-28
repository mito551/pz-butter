package pzbutter;

import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import me.zed_0xff.zombie_buddy.Patch;
import org.joml.Matrix4f;
import sun.misc.Unsafe;
import zombie.core.Core;
import zombie.core.opengl.ShaderProgram;

/**
 * uniformNames: a shader's values are looked up by name in a map whose keys come from the graphics driver, so every lookup compares the
 * text of the name with the constant in the caller. The map gets the JVM's one copy of each name instead: the comparison ends at the
 * reference. And before every use of a shader the game copies both matrices and compares them number by number with the ones the shader
 * has; the same comparison in one go, without the copies, answers the usual case (nothing changed).
 */
public final class UniformNames {
    private UniformNames() {}

    static final String PROGRAM = "zombie/core/opengl/ShaderProgram";
    public static final Guard guard = Guard.auto("uniformNames");

    /** Verifies at clinit that Matrix4f's 16 floats m00..m33 occupy 64 contiguous bytes so same() can compare 8 longs with zero vmovd. */
    private static final class Layout {
        static final Unsafe U;
        static final long OFF;
        static final boolean OK;
        static {
            Unsafe u = null;
            long off = -1;
            boolean ok = false;
            try {
                var f = Unsafe.class.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                u = (Unsafe) f.get(null);
                String[] names = {
                    "m00", "m01", "m02", "m03",
                    "m10", "m11", "m12", "m13",
                    "m20", "m21", "m22", "m23",
                    "m30", "m31", "m32", "m33"
                };
                off = u.objectFieldOffset(Matrix4f.class.getDeclaredField(names[0]));
                ok = true;
                for (int i = 1; i < 16; i++) {
                    if (u.objectFieldOffset(Matrix4f.class.getDeclaredField(names[i])) != off + (long) i * 4L) { ok = false; break; }
                }
            } catch (Throwable ignored) {}
            U = u;
            OFF = off;
            OK = ok;
        }
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, PROGRAM, "onCompileSuccess()V", Edit.at(1, Edit.call("java/util/HashMap", "put", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
            (cb, e, _) -> cb.swap().invokevirtual(ConstantDescs.CD_String, "intern", MethodTypeDesc.of(ConstantDescs.CD_String)).swap().with(e)));
    }

    /** The shader already has the matrices on top of both stacks: setModelViewProjection would change nothing. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean unchanged(Object program) {
        return program instanceof ShaderProgram p && unchangedShader(p);
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean unchanged(ShaderProgram p) {
        return p != null && unchangedShader(p);
    }

    private static boolean unchangedShader(ShaderProgram p) {
        Threads.assertRender("uniformNames matrices");
        Core core = Core.getInstance();
        Matrix4f view = core.modelViewMatrixStack.peek();
        if (view == null || !same(view, p.modelView)) return false;
        Matrix4f projection = core.projectionMatrixStack.peek();
        return projection != null && same(projection, p.projection);
    }

    /** Bit for bit: never true where Matrix4f.equals is false; compares translation (m30..m33) first, then the remaining 6 longs. */
    static boolean same(Matrix4f a, Matrix4f b) {
        if (a == b) return true;
        if (Layout.OK) {
            Unsafe u = Layout.U;
            long o = Layout.OFF;
            if (((u.getLong(a, o + 48) ^ u.getLong(b, o + 48))
                | (u.getLong(a, o + 56) ^ u.getLong(b, o + 56))) != 0L) return false;
            return (((u.getLong(a, o) ^ u.getLong(b, o))
                | (u.getLong(a, o + 8) ^ u.getLong(b, o + 8))
                | (u.getLong(a, o + 16) ^ u.getLong(b, o + 16))
                | (u.getLong(a, o + 24) ^ u.getLong(b, o + 24))
                | (u.getLong(a, o + 32) ^ u.getLong(b, o + 32))
                | (u.getLong(a, o + 40) ^ u.getLong(b, o + 40))) == 0L);
        }
        return sameSlow(a, b);
    }

    private static boolean sameSlow(Matrix4f a, Matrix4f b) {
        return (diff(a.m30(), b.m30()) | diff(a.m31(), b.m31()) | diff(a.m32(), b.m32()) | diff(a.m33(), b.m33())
            | diff(a.m00(), b.m00()) | diff(a.m01(), b.m01()) | diff(a.m02(), b.m02()) | diff(a.m03(), b.m03())
            | diff(a.m10(), b.m10()) | diff(a.m11(), b.m11()) | diff(a.m12(), b.m12()) | diff(a.m13(), b.m13())
            | diff(a.m20(), b.m20()) | diff(a.m21(), b.m21()) | diff(a.m22(), b.m22()) | diff(a.m23(), b.m23())) == 0;
    }

    private static int diff(float a, float b) { return Float.floatToRawIntBits(a) ^ Float.floatToRawIntBits(b); }

    @Patch(className = "zombie.core.skinnedmodel.model.VertexBufferObject", methodName = "setModelViewProjection", strictMatch = true)
    @Uses({"uniformNames"})
    @On(Threads.Kind.RENDER)
    public static class Matrices {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) ShaderProgram program) { return unchanged(program); }
    }
}
