package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;

/** C-360: Viewpoint Visual Fixes' own RuntimeProfile.legacy() with the first answer kept by the real ZombieBuddy: the same answer, without the text pattern. */
final class VpFixVersionWeaveTest {
    public static void main(String[] args) throws Throwable {
        ClassLoader cl = VpFixVersionWeaveTest.class.getClassLoader();
        Class<?> c = Class.forName("boundaryfix.RuntimeProfile", false, cl);
        Method legacy = c.getMethod("legacy");
        boolean stock = (boolean) legacy.invoke(null);
        double before = ns(legacy);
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
        VpT.check(!log.contains("ERROR") && log.contains("Transformed: boundaryfix.RuntimeProfile"), log);
        VpT.check(VpPatches.fixVersion == 0 && (boolean) legacy.invoke(null) == stock && VpPatches.fixVersion == (stock ? 2 : 1), "the first answer is the mod's own and stays");
        VpT.check((boolean) legacy.invoke(null) == stock, "the same answer from then on");
        double after = ns(legacy);
        VpPatches.fixVersion = stock ? 1 : 2;
        VpT.check((boolean) legacy.invoke(null) != stock, "answered from the kept value");
        System.out.printf("VpFixVersionWeaveTest ok, legacy() is %s, %.0f ns before, %.1f ns after%n", stock, before, after);
    }

    private static double ns(Method m) throws Exception {
        double best = 1e9;
        for (int r = 0; r < 8; r++) {
            long t = System.nanoTime();
            for (int i = 0; i < 200_000; i++) m.invoke(null);
            best = Math.min(best, (System.nanoTime() - t) / 200_000.0);
        }
        return best;
    }
}
