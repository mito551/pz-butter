package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;

/** ZF 5.3: Viewpoint's LightLayout.neighbour as shipped, then with VpLightNeighbour woven onto it by the real ZombieBuddy: same answer for every index and direction. */
final class VpLightNeighbourWeaveTest {
    public static void main(String[] args) throws Throwable {
        System.setProperty("pzbutter.vp.lightNeighbour", "true");   // held item: on before its gate is built
        ClassLoader cl = VpLightNeighbourWeaveTest.class.getClassLoader();
        Class<?> c = Class.forName("viewpoint.light.LightLayout", false, cl);
        var ctor = c.getDeclaredConstructor(int.class, int.class, int.class, int.class, int.class, int.class);
        ctor.setAccessible(true);
        Method nb = c.getDeclaredMethod("neighbour", int.class, int.class);
        nb.setAccessible(true);
        var dirs = c.getDeclaredField("DIRECTIONS");
        dirs.setAccessible(true);
        int nd = dirs.getInt(null);
        int[][] shapes = {{0, 0, 0, 7, 5, 3}, {-4, 9, 1, 1, 1, 1}, {10, -3, -2, 13, 2, 4}, {0, 0, 0, 3, 3, 1}};
        Object[] ls = new Object[shapes.length];
        int[][][] before = new int[shapes.length][][];
        for (int s = 0; s < shapes.length; s++) {
            int[] a = shapes[s];
            ls[s] = ctor.newInstance(a[0], a[1], a[2], a[3], a[4], a[5]);
            int n = a[3] * a[4] * a[5];
            before[s] = new int[n + 2][nd];
            for (int i = -1; i <= n; i++) for (int d = 0; d < nd; d++) before[s][i + 1][d] = (int) nb.invoke(ls[s], i, d);
        }
        java.lang.reflect.Field f = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        f.setAccessible(true);
        f.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", cl); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
        assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: viewpoint.light.LightLayout") : log;
        int compared = 0;
        for (int s = 0; s < shapes.length; s++) {
            int n = shapes[s][3] * shapes[s][4] * shapes[s][5];
            for (int i = -1; i <= n; i++) for (int d = 0; d < nd; d++) {
                assert (int) nb.invoke(ls[s], i, d) == before[s][i + 1][d] : "shape " + s + " index " + i + " dir " + d;
                compared++;
            }
        }
        System.out.println("VpLightNeighbourWeaveTest ok, " + compared + " answers equal");
    }
}
