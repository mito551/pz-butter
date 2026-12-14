package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;

/** C-319: Viewpoint's PackPath.inside as shipped, then with CaseFs woven onto it by the real ZombieBuddy. */
final class CaseFsWeaveTest {
    public static void main(String[] args) throws Throwable {
        if (CaseFs.WINDOWS) { System.out.println("CaseFsWeaveTest skipped on Windows"); return; }
        ClassLoader cl = CaseFsWeaveTest.class.getClassLoader();
        Class<?> pp = Class.forName("viewpoint.platform.PackPath", false, cl);
        Method inside = null;
        int n = 0;
        for (Method m : pp.getDeclaredMethods()) if (m.getName().equals("inside")) { inside = m; n++; }
        assert n == 1 && java.lang.reflect.Modifier.isStatic(inside.getModifiers())
            && java.util.Arrays.equals(inside.getParameterTypes(), new Class<?>[] {Path.class, Path.class}) && inside.getReturnType() == Path.class
            : "PackPath.inside changed its signature: " + inside;
        inside.setAccessible(true);
        Path root = Files.createTempDirectory("casefsweave");
        try {
            Path dir = Files.createDirectories(root.toRealPath());
            Path png = Files.writeString(dir.resolve("smoltvnew.png"), "x");
            Path asked = dir.resolve("Smoltvnew.png");
            assert inside.invoke(null, dir, asked).equals(asked) : "before the weave: the path as asked";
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
            assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: viewpoint.platform.PackPath") : log;
            assert inside.invoke(null, dir, asked).equals(png) : "woven: the real file";
            assert inside.invoke(null, dir, dir.resolve("nothing.png")).equals(dir.resolve("nothing.png")) : "woven: a missing file stays missing";
        } finally {
            try (var w = Files.walk(root)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
        System.out.println("CaseFsWeaveTest ok");
    }
}
