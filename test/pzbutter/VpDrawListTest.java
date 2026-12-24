package pzbutter;

import java.util.Random;
import org.joml.Matrix4f;

/** VpDrawList: the light's view of a box, to the bit what the walk over its eight corners gives. */
public final class VpDrawListTest {
    public static void run() throws Exception {
        sameAsTheCorners();
        installedMod();
        System.out.println("VpDrawListTest ok");
    }

    /** x: bit 1, height: bit 2, y: bit 4, summed in this order. */
    static float[] corners(float[] b, Matrix4f m) {
        float[] r = {Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int i = 0; i < 8; i++) {
            float x = b[i & 1], h = b[4 + (i >> 1 & 1)], y = b[2 + (i >> 2)];
            float u = m.m00() * x + m.m10() * h + m.m20() * y, v = m.m01() * x + m.m11() * h + m.m21() * y;
            r[0] = Math.min(r[0], u); r[1] = Math.max(r[1], u); r[2] = Math.min(r[2], v); r[3] = Math.max(r[3], v);
        }
        return r;
    }

    static void sameAsTheCorners() {
        var r = new Random(4);
        float[] out = new float[6];
        for (int i = 0; i < 200_000; i++) {
            var m = new Matrix4f();
            float[] e = new float[6];
            for (int k = 0; k < 6; k++) e[k] = ((i >> k & 1) == 0 ? 1 : -1) * (r.nextInt(9) == 0 ? 0 : r.nextFloat());   // every combination of signs
            m.m00(e[0]).m10(e[1]).m20(e[2]).m01(e[3]).m11(e[4]).m21(e[5]);
            float x = r.nextFloat() * 300 - 150, y = r.nextFloat() * 300 - 150, h = r.nextFloat() * 40 - 20;
            float[] b = {x - 4, x + 4, y - 4, y + 4, h, h + (i % 10 == 0 ? -3 : 4.45f)};   // sometimes upside down
            VpDrawList.footprint(out, 1, b[0], b[1], b[2], b[3], b[4], b[5], m);
            float[] want = corners(b, m);
            for (int k = 0; k < 4; k++) assert out[1 + k] == want[k] : k + ": " + out[1 + k] + " not " + want[k];
        }
        assert out[0] == 0 && out[5] == 0 : "only its four places";
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpDrawListTest")) return;
        try (var stock = new VpJar.Loader(); var ours = new VpJar.Loader().with(VpDrawList.CLS, VpDrawList::rewrite)) {
            var r = new Random(5);
            float[][] feet = new float[2][];
            for (int k = 0; k < 2; k++) {
                r.setSeed(5);
                Class<?> c = (k == 0 ? stock : ours).load(VpDrawList.CLS);
                java.lang.reflect.Method candidate = null;
                for (var m : c.getDeclaredMethods()) if (m.getName().equals("candidate")) { candidate = m; m.setAccessible(true); }
                ((Matrix4f) VpJar.field(c, "lightView").get(null)).setLookAt(0.4f, 0.7f, -0.3f, 0, 0, 0, 0, 1, 0);
                for (int i = 0; i < 1500; i++)   // past the first growth of its arrays
                    candidate.invoke(null, null, 1f, 2f, 3f, (byte) 1, 9f, i % 50 != 0, r.nextFloat() * 200 - 100, r.nextFloat() * 200 - 100, r.nextInt(9) - 3, r.nextFloat() * 20, r.nextFloat(), 1 + r.nextFloat(), 0f, 1f, i, i, null);
                assert VpJar.field(c, "candidates").getInt(null) == 1500;
                feet[k] = (float[]) VpJar.field(c, "candFoot").get(null);
            }
            assert java.util.Arrays.equals(feet[0], feet[1]) && feet[0][4] != 0;
        }
    }
}
