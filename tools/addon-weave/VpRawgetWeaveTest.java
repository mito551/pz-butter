package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

/** C-265: Viewpoint's FixHooks as shipped, then with VpRawget woven onto it by the real ZombieBuddy: an Integer key answers as before. */
final class VpRawgetWeaveTest {
    public static void main(String[] args) throws Throwable {
        System.setProperty("pzbutter.vp.rawgetFast", "true");   // held item: on before its gate is built
        ClassLoader cl = VpRawgetWeaveTest.class.getClassLoader();
        Class<?> fh = Class.forName("viewpoint.FixHooks", false, cl);
        java.lang.reflect.Method skip = fh.getDeclaredMethod("skipTableGet", Object.class);
        java.lang.reflect.Method get = null;
        for (java.lang.reflect.Method m : fh.getDeclaredMethods()) if (m.getName().equals("tableGet")) get = m;
        assert get != null && get.getParameterCount() == 3 && skip.getReturnType() == boolean.class && get.getReturnType() == Object.class
            : "FixHooks.skipTableGet / tableGet changed shape";
        skip.setAccessible(true);
        get.setAccessible(true);
        Object r = "result";
        assert Boolean.FALSE.equals(skip.invoke(null, 5)) : "before the weave: an Integer key is not ours";
        assert get.invoke(null, null, 5, r) == r : "before the weave: an Integer key returns the result it was given";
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
        assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: viewpoint.FixHooks") : log;
        assert Boolean.FALSE.equals(skip.invoke(null, 5)) : "woven: an Integer key is still not ours";
        assert get.invoke(null, null, 5, r) == r : "woven: an Integer key still returns the result it was given";
        assert get.invoke(null, null, 7, r) == r : "woven: another Integer key";
        System.out.println("VpRawgetWeaveTest ok");
    }
}
