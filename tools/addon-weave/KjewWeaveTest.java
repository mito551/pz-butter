package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Random;

/** C-312: our closing against vptw.Reveals.close in the installed jar, then the advice woven by the real ZombieBuddy. */
final class KjewWeaveTest {
    public static void main(String[] args) throws Throwable {
        ClassLoader cl = KjewWeaveTest.class.getClassLoader();
        Class<?> rev = Class.forName("vptw.Reveals", false, cl);
        Method close = null;
        int n = 0;
        for (Method m : rev.getDeclaredMethods()) if (m.getName().equals("close")) { close = m; n++; }
        assert n == 1 && java.lang.reflect.Modifier.isStatic(close.getModifiers())
            && Arrays.equals(close.getParameterTypes(), new Class<?>[] {boolean[].class, int.class})
            && close.getReturnType() == boolean[].class : "Reveals.close changed its signature: " + close;
        close.setAccessible(true);
        Random rnd = new Random(7);
        for (int t = 0; t < 100; t++) {
            boolean[] g = KjewTest.random(rnd, rnd.nextDouble());
            for (int r = 0; r <= 12; r++)
                assert Arrays.equals((boolean[]) close.invoke(null, g, r), KjewPatches.close(g, r)) : "t=" + t + " r=" + r;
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
        assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: vptw.Reveals") : log;
        KjewPatches.resetForTest();
        for (int i = 0; i < 200; i++) {
            boolean[] g = KjewTest.random(rnd, rnd.nextDouble());
            assert Arrays.equals((boolean[]) close.invoke(null, g, 4), KjewPatches.close(g, 4)) : "woven call " + i;
        }
        assert KjewPatches.checks.get() == 19 && KjewPatches.fastCalls.get() == 181 && KjewPatches.mismatches.get() == 0 && KjewPatches.GATE.on
            : "checks " + KjewPatches.checks + " fast " + KjewPatches.fastCalls + " mismatches " + KjewPatches.mismatches;
        System.out.println("KjewWeaveTest ok");
    }
}
