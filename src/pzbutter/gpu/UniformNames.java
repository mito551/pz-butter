package pzbutter;

import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import me.zed_0xff.zombie_buddy.Patch;
import org.joml.Matrix4f;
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

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, PROGRAM, "onCompileSuccess()V", Edit.at(1, Edit.call("java/util/HashMap", "put", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
            (cb, e, _) -> cb.swap().invokevirtual(ConstantDescs.CD_String, "intern", MethodTypeDesc.of(ConstantDescs.CD_String)).swap().with(e)));
    }

    /** The shader already has the matrices on top of both stacks: setModelViewProjection would change nothing. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean unchanged(Object program) {
        Threads.assertRender("uniformNames matrices");
        if (!(program instanceof ShaderProgram p)) return false;
        Matrix4f view = Core.getInstance().modelViewMatrixStack.peek(), projection = Core.getInstance().projectionMatrixStack.peek();
        return view != null && projection != null && same(view, p.modelView) && same(projection, p.projection);
    }

    /** Bit for bit: never true where Matrix4f.equals is false. */
    static boolean same(Matrix4f a, Matrix4f b) {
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
