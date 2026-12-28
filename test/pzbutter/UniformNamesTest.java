package pzbutter;

import java.util.Random;
import org.joml.Matrix4f;
import zombie.core.Core;
import zombie.core.opengl.ShaderProgram;

/** uniformNames: the shader's map holds the JVM's copy of each name; two equal matrices are recognised exactly where the game's comparison is. */
final class UniformNamesTest {
    static void run() throws Exception {
        byte[] stock = FastTest.bytes("zombie/core/opengl/ShaderProgram.class");
        byte[] ours = UniformNames.rewrite(stock, ClassLoader.getSystemClassLoader());
        assert ours != null && ZombieMemoTest.verified(ours) && XmlShareTest.count(ours, "java/lang/String", "intern") == XmlShareTest.count(stock, "java/lang/String", "intern") + 1;

        Random r = new Random(3);
        for (int i = 0; i < 20_000; i++) {
            float[] f = new float[16];
            for (int k = 0; k < 16; k++) f[k] = r.nextInt(6) == 0 ? new float[] {0f, -0f, Float.NaN, 1f}[r.nextInt(4)] : r.nextFloat() * 100 - 50;
            Matrix4f a = new Matrix4f().set(f), b = new Matrix4f().set(f);
            assert UniformNames.same(a, b) && a.equals(b);
            int k = r.nextInt(16);
            f[k] = r.nextBoolean() ? -f[k] : Math.nextUp(f[k]);
            b.set(f);
            assert !UniformNames.same(a, b) || a.equals(b) : "never same where the game sees a change";
            if (!Float.isNaN(f[k])) assert UniformNames.same(a, b) == a.equals(b) : "number " + k;
        }

        var u = ModScanTest.unsafe();
        ShaderProgram p = (ShaderProgram) u.allocateInstance(ShaderProgram.class);
        Matrix4f view = new Matrix4f().translate(1, 2, 3), projection = new Matrix4f().ortho(0, 1920, 1080, 0, -1, 1);
        Game.poke(ShaderProgram.class, "modelView", p, new Matrix4f(view));
        Game.poke(ShaderProgram.class, "projection", p, new Matrix4f(projection));
        var core = Core.getInstance();
        boolean on = UniformNames.guard.on;
        try {
            UniformNames.guard.on = true;
            assert !UniformNames.unchanged(p) : "empty stacks: the game's own body";
            core.modelViewMatrixStack.push(view);
            core.projectionMatrixStack.push(projection);
            assert UniformNames.unchanged(p);
            assert !UniformNames.unchanged(null);
            view.scale(2f);   // the tree pass scales the matrix on the stack in place
            assert !UniformNames.unchanged(p) : "a matrix changed in place";
            UniformNames.guard.on = false;
            view.scale(0.5f);
            assert !UniformNames.unchanged(p) : "off";
        } finally {
            UniformNames.guard.on = on;
            core.modelViewMatrixStack.clear();
            core.projectionMatrixStack.clear();
        }
    }
}
