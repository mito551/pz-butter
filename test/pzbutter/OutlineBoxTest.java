package pzbutter;

import java.lang.classfile.ClassFile;
import org.joml.Matrix4f;

/** outlineBox: the three outline draws cover the outlined characters and nothing they need is cut off. */
public final class OutlineBoxTest {
    public static void run() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] a = OutlineBox.outlines(FastTest.bytes(OutlineBox.OUTLINES + ".class"), l), b = OutlineBox.slot(FastTest.bytes(OutlineBox.SLOT + ".class"), l);
        assert a != null && b != null : Miss.take("left stock");
        assert ClassFile.of().verify(a).isEmpty() && ClassFile.of().verify(b).isEmpty();
        assert OutlineBox.outlines(a, l) == null && OutlineBox.slot(b, l) == null : "already rewritten";

        OutlineBox.reset();
        quad(0, 0, 1920, 1080);                  // nothing boxed: the whole view
        // a view 20 units wide: the box is 4 of them wide and 4.5 high, one unit is 96 pixels
        Matrix4f projection = new Matrix4f().setOrtho(-10, 10, -5.625f, 5.625f, -10, 10);
        OutlineBox.begun();
        OutlineBox.add(projection, new Matrix4f());
        quad(764, 248, 1156, 688);
        OutlineBox.begun();
        quad(0, 0, 1920, 1080);                  // an outline that is no character: the whole view
        OutlineBox.add(projection, new Matrix4f().translation(9, 0, 0));
        quad(764, 248, 1920, 688);   // the second one leaves the view: cut at its edge

        // every corner of the box, two pixels further out, lies in the quad, for cameras all around
        var rnd = new java.util.Random(7);
        for (int i = 0; i < 2000; i++) {
            Matrix4f mv = new Matrix4f().rotateX(rnd.nextFloat()).rotateY(rnd.nextFloat() * 7).translate(rnd.nextFloat() * 16 - 8, rnd.nextFloat() * 6 - 3, rnd.nextFloat() * 8 - 4).scale(0.5f + rnd.nextFloat());
            OutlineBox.reset(); OutlineBox.begun(); OutlineBox.add(projection, mv);
            float[] q = draw();
            for (int c = 0; c < 8; c++) {
                var p = new Matrix4f(projection).mul(mv).transformPosition(new org.joml.Vector3f((c & 1) == 0 ? -2 : 2, (c & 2) == 0 ? -1.5f : 3, (c & 4) == 0 ? -2 : 2));
                float x = (p.x + 1) * 960, y = (1 - p.y) * 540;
                if (x < 0 || x > 1920 || y < 0 || y > 1080) continue;
                assert q[0] <= Math.max(0, x - 2) && q[4] >= Math.min(1920, x + 2) && q[1] <= Math.max(0, y - 2) && q[5] >= Math.min(1080, y + 2) : i + " " + x + "," + y + " " + java.util.Arrays.toString(q);
            }
        }
        OutlineBox.reset();
        // characterStateLean, the same class: the groups hold what the probe saw change (cull face and mode, scissor, depth and alpha function, texture)
        byte[] lean = Rewrites.characterStateLean(FastTest.bytes(OutlineBox.SLOT + ".class"), l);
        assert lean != null : Miss.take("characterStateLean left the class stock");
        assert ClassFile.of().verify(lean).isEmpty() && Rewrites.characterStateLean(lean, l) == null : "already rewritten";
        for (int group : new int[] {0x8, 0x100, 0x2000, 0x4000, 0x40000}) assert (Rewrites.CHARACTER_GROUPS & group) != 0 : Integer.toHexString(group);
        System.out.println("OutlineBoxTest ok");
    }

    /** x0 y0 u0 v0 x1 y1 u1 v1 as drawn for a 1920 x 1080 view. */
    private static float[] draw() { return OutlineBox.cut(0, 0, 0, 1, 1920, 1080, 1, 0); }

    /** The drawn corners, up to one pixel of rounding, and the texture read exactly where it is drawn. */
    private static void quad(float x0, float y0, float x1, float y1) {
        float[] q = draw(), want = {x0, y0, x1, y1}, got = {q[0], q[1], q[4], q[5]};
        for (int i = 0; i < 4; i++) assert Math.abs(got[i] - want[i]) <= 1 : i + ": " + java.util.Arrays.toString(got) + " for " + java.util.Arrays.toString(want);
        assert Math.abs(q[2] - q[0] / 1920) < 1e-6 && Math.abs(q[6] - q[4] / 1920) < 1e-6 && Math.abs(q[3] - (1 - q[1] / 1080)) < 1e-6 && Math.abs(q[7] - (1 - q[5] / 1080)) < 1e-6;
    }
}
