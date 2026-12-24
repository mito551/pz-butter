package pzbutter;

import java.util.ArrayList;
import java.util.Random;

/** VpChunkWalk: the view test without arc cosine and arc sine gives the same answer for every direction and cone. */
public final class VpChunkWalkTest {
    public static void run() throws Exception {
        sameAnswerEverywhere();
        coneOnlyOncePerWalk();
        installedMod();
        System.out.println("VpChunkWalkTest ok");
    }

    static void sameAnswerEverywhere() {
        var r = new Random(1);
        double[] cones = {0, 0.3, 0.8, 1.2, Math.PI / 2, 1.57, 2.0, 2.6, 3.1, Math.PI, 3.5, -0.2};
        VpChunkWalk.asked = 0;
        int in = 0;
        for (double cone : cones) for (int i = 0; i < 200_000; i++) {
            // half of them right at the edge, where the two are hardest to tell apart
            double s = i % 7 == 0 ? (float) (7 / 7.000001) : (float) r.nextDouble(), c;
            if (i % 2 == 0) c = (float) (r.nextDouble() * 2 - 1);
            else c = Math.cos(cone + Math.asin(s)) + (r.nextInt(5) - 2) * Math.pow(10, -r.nextInt(18));
            c = Math.max(-1, Math.min(1, c));
            boolean want = Math.acos(c) <= cone + Math.asin(s);
            assert VpChunkWalk.within(c, cone, s) == want : c + " " + cone + " " + s;
            in += want ? 1 : 0;
        }
        assert in > 500_000 && in < 2_000_000 : in;
        for (double[] e : new double[][] {{1, 0.3, 0}, {-1, 0.3, 0}, {-1, 2, 1}, {-1, 1, 1}, {0, 0, 1}, {Double.NaN, 1, 0.5}})
            assert VpChunkWalk.within(e[0], e[1], e[2]) == (Math.acos(e[0]) <= e[1] + Math.asin(e[2])) : java.util.Arrays.toString(e);
    }

    static void coneOnlyOncePerWalk() {
        int before = VpChunkWalk.cones, asked = VpChunkWalk.asked;
        var r = new Random(2);
        for (int i = 0; i < 1000; i++) VpChunkWalk.within((float) (r.nextDouble() * 2 - 1), 1.234, (float) r.nextDouble());
        assert VpChunkWalk.cones == before + 1 && VpChunkWalk.asked - asked < 3 : VpChunkWalk.cones - before + " cones, " + (VpChunkWalk.asked - asked) + " by the old formula";
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpChunkWalkTest")) return;
        try (var stock = new VpJar.Loader(); var ours = new VpJar.Loader().with(VpChunkWalk.CLS, VpChunkWalk::rewrite)) {
            byte[] is = ours.own.get(VpChunkWalk.CLS);
            assert VpJar.calls(is, "inView", "java/lang/Math", "acos") + VpJar.calls(is, "inView", "java/lang/Math", "asin") == 0;
            var f = float.class;
            var walks = new Object[2];
            var inView = new java.lang.reflect.Method[2];
            for (int i = 0; i < 2; i++) {
                Class<?> c = (i == 0 ? stock : ours).load(VpChunkWalk.CLS);
                walks[i] = VpJar.blank(c);
                VpJar.field(c, "kept").set(walks[i], new ArrayList<>());   // the walk that does not ask the live camera
                VpJar.field(c, "cone").setDouble(walks[i], 1.21);
                inView[i] = VpJar.method(c, "inView", f, f, f, f, f, f);
            }
            var r = new Random(3);
            int in = 0;
            for (int i = 0; i < 50_000; i++) {
                Object[] a = new Object[6];
                float far = i % 5 == 0 ? 8 : 150;
                for (int k = 0; k < 3; k++) a[k] = (r.nextFloat() * 2 - 1) * far;
                double yaw = r.nextDouble() * 7, pitch = r.nextDouble() * 3 - 1.5;
                a[3] = (float) (Math.cos(yaw) * Math.cos(pitch)); a[4] = (float) (Math.sin(yaw) * Math.cos(pitch)); a[5] = (float) Math.sin(pitch);
                Object want = inView[0].invoke(walks[0], a);
                assert inView[1].invoke(walks[1], a).equals(want) : java.util.Arrays.toString(a);
                in += (boolean) want ? 1 : 0;
            }
            assert in > 5_000 && in < 45_000 : in;
            // visit: the chunk is looked up before the ground's height
            var order = new StringBuilder();
            for (var e : VpSteps.code(java.lang.classfile.ClassFile.of().parse(is), "visit"))
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) order.append(i.name().stringValue()).append(' ');
            assert order.toString().startsWith("getChunkForGridSquare scene liftRange leave ") && order.indexOf("getChunkForGridSquare") == order.lastIndexOf("getChunkForGridSquare") : order;
        }
    }
}
