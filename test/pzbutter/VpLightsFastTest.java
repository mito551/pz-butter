package pzbutter;

import java.util.Arrays;
import java.util.Random;

/** VpLightsFast: the lamps' order and their easing as Viewpoint makes them. */
public final class VpLightsFastTest {
    public static void run() throws Exception {
        sameOrder();
        rootOnlyWhereItCounts();
        arraysTakeTurns();
        installedMod();
        System.out.println("VpLightsFastTest ok");
    }

    static void sameOrder() {
        var r = new Random(7);
        for (int n : new int[] {0, 1, 2, 48, 200, 512, 700}) for (int round = 0; round < 50; round++) {
            float[] d = new float[Math.max(n, 512)];
            for (int i = 0; i < n; i++) d[i] = round % 2 == 0 ? r.nextInt(6) * 4 : r.nextFloat() * 24;   // many equal ones
            Integer[] a = new Integer[d.length], b = new Integer[d.length];
            for (int i = 0; i < n; i++) a[i] = b[i] = i;
            Arrays.sort(a, 0, n, (x, y) -> Float.compare(d[x], d[y]));
            VpLightsFast.sort(b, 0, n, d);
            assert Arrays.equals(a, b) : n;
        }
    }

    /** The one use: (float) root < 24. */
    static void rootOnlyWhereItCounts() {
        for (float s = 575.99f; s < 576.01f; s = Math.nextUp(s)) assert (float) VpLightsFast.root(s) < 24 == (float) Math.sqrt(s) < 24 : s;
        for (float s = 0; s < 576; s += 0.37f) assert VpLightsFast.root(s) == Math.sqrt(s);
    }

    static void arraysTakeTurns() {
        long[] a = VpLightsFast.keys(5), b = VpLightsFast.keys(5);
        assert a != b && VpLightsFast.keys(5) == a && VpLightsFast.keys(5) == b && VpLightsFast.keys(7).length == 7 && VpLightsFast.keys(5) == b;
        float[] c = VpLightsFast.weights(5), d = VpLightsFast.weights(5);
        assert c != d && VpLightsFast.weights(5) == c;
    }

    /** ease() of both, twenty frames of lamps that come, go and change places. The clock is the only thing they do not share: the steps are at their most. */
    static void installedMod() throws Exception {
        if (VpJar.missing("VpLightsFastTest")) return;
        try (var stock = new VpJar.Loader(); var ours = new VpJar.Loader().with(VpLightsFast.CLS, VpLightsFast::rewrite)) {
            float[][][] seen = new float[2][20][];
            for (int k = 0; k < 2; k++) {
                var l = k == 0 ? stock : ours;
                Class<?> c = l.load(VpLightsFast.CLS), frameClass = l.load("viewpoint/core/Frame"), sceneClass = l.load("viewpoint/render/SceneData");
                Object frame = VpJar.blank(frameClass), scene = VpJar.blank(sceneClass);
                VpJar.field(frameClass, "scene").set(frame, scene);
                VpJar.field(sceneClass, "lights").set(scene, new float[48 * 20]);
                VpJar.field(sceneClass, "lightKeys").set(scene, new long[48]);
                var ease = VpJar.method(c, "ease", frameClass);
                var r = new Random(8);
                for (int f = 0; f < 20; f++) {
                    float[] lights = (float[]) VpJar.field(sceneClass, "lights").get(scene);
                    long[] own = (long[]) VpJar.field(c, "ownKeys").get(null);
                    int n = f % 4 == 3 ? 7 : 12;
                    VpJar.field(sceneClass, "lightCount").setInt(scene, n);
                    for (int i = 0; i < n; i++) { own[i] = r.nextInt(16); lights[i * 20 + 7] = r.nextFloat(); }
                    VpJar.field(c, "lastEase").setLong(null, System.nanoTime() - 1_000_000_000L);   // the step is capped
                    ease.invoke(null, frame);
                    seen[k][f] = new float[n];
                    for (int i = 0; i < n; i++) seen[k][f][i] = lights[i * 20 + 7];
                }
            }
            for (int f = 0; f < 20; f++) assert Arrays.equals(seen[0][f], seen[1][f]) : f + ": " + Arrays.toString(seen[0][f]) + " " + Arrays.toString(seen[1][f]);
            assert VpJar.calls(ours.own.get(VpLightsFast.CLS), "snapshot", "java/util/Arrays", "sort") == 0;
        }
    }
}
