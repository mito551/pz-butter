package pzbutter;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** shadowBatch: a corner turned into the first shadow's coordinates lands on the same spot of the screen; the class rewrites once. */
public final class ShadowBatchTest {
    private ShadowBatchTest() {}

    /** The matrix FBORenderShadows makes for a shadow at this distance from the camera. */
    private static Matrix4f matrix(float dx, float dy, float dz, float slopeX, float slopeY) {
        Matrix4f m = new Matrix4f().scaling(1.5f / 64 / 2).rotate((float) (Math.PI / 6), 1, 0, 0).rotate((float) (Math.PI * 3 / 4), 0, 1, 0)
            .translate(-dx, dz * 2.44949f, -dy).scale(-1, 1, -1).translate(0, -0.72f, 0);
        if (slopeX != 0) m.rotate(slopeX, 1, 0, 0);
        if (slopeY != 0) m.rotate(slopeY, 0, 0, 1);
        return m;
    }

    public static void run() throws Exception {
        Random r = new Random(5);
        float worst = 0;
        for (int n = 0; n < 20000; n++) {
            Matrix4f first = matrix(r.nextFloat(-60, 60), r.nextFloat(-60, 60), 0, 0, 0);
            Matrix4f own = matrix(r.nextFloat(-60, 60), r.nextFloat(-60, 60), r.nextInt(3) - 1, r.nextInt(4) == 0 ? 0.4f : 0, r.nextInt(4) == 0 ? -0.4f : 0);
            float x = r.nextFloat(-3, 3), z = r.nextFloat(-3, 3);
            Vector3f game = own.transformPosition(x, 0, z, new Vector3f());
            Vector3f ours = first.transformPosition(ShadowBatch.moved(first.invert(new Matrix4f()).mul(own, new Matrix4f()), x, 0, z, new Vector3f()));
            worst = Math.max(worst, Math.max(Math.abs(game.x - ours.x), Math.abs(game.y - ours.y)));
        }
        assert worst * 1920 < 0.01f : "off by " + worst * 1920 + " pixels";   // the projection is 1 unit for 1920 pixels
        ClassLoader cl = ShadowBatchTest.class.getClassLoader();
        var cf = FastTransform.classFile(cl);
        byte[] out = ShadowBatch.rewrite(cl.getResourceAsStream(ShadowBatch.CLS + ".class").readAllBytes(), cl);
        assert out != null && cf.verify(out).isEmpty();
        assert ShadowBatch.rewrite(out, cl) == null : "once";
        System.out.println("ShadowBatchTest: worst " + worst * 1920 + " pixels");
    }
}
