package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;

/** Plan spec-gaps 4.6: Viewpoint's own ChunkBuilds.queue with VpFirstMeshes woven onto it by the real ZombieBuddy. */
final class VpFirstMeshesWeaveTest {
    private static final ClassLoader CL = VpFirstMeshesWeaveTest.class.getClassLoader();
    private static final long MS = 1_000_000L;
    private static sun.misc.Unsafe unsafe;

    private static Field f(Class<?> c, String n) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); return f; }

    public static void main(String[] args) throws Throwable {
        unsafe = (sun.misc.Unsafe) f(sun.misc.Unsafe.class, "theUnsafe").get(null);
        Class<?> builds = Class.forName("viewpoint.world.ChunkBuilds", false, CL), queued = Class.forName("viewpoint.world.ChunkBuilds$Queued", false, CL),
            level = Class.forName("viewpoint.world.ChunkCache$Level", false, CL), mesh = Class.forName("viewpoint.render.ChunkMeshData", false, CL);
        Method queue = null;
        for (Method m : builds.getDeclaredMethods()) if (m.getName().equals("queue")) queue = m;
        queue.setAccessible(true);
        Field ins = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        ins.setAccessible(true);
        ins.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", CL); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
        VpT.check(!log.contains("ERROR") && log.contains("Transformed: viewpoint.world.ChunkBuilds"), log);

        // a..e: shows something, nothing, something, nothing, nothing; c and d are out of view
        Object[] ls = new Object[5];
        float[] at = {10, 500, 1e7f + 10, 1e7f + 500, 20};
        for (int i = 0; i < 5; i++) ls[i] = unsafe.allocateInstance(level);
        f(level, "data").set(ls[0], unsafe.allocateInstance(mesh));
        f(level, "data").set(ls[2], unsafe.allocateInstance(mesh));
        VpT.check(!VpFirstMeshes.gate.on, "held");
        VpT.check(order(builds, queued, queue, ls, at).equals("aebcd"), "off: by distance only");
        VpFirstMeshes.gate.on = true;
        VpT.check(order(builds, queued, queue, ls, at).equals("ebadc"), "on: what shows nothing goes first, in view before out of view");

        VpFirstMeshes.Counts c = new VpFirstMeshes.Counts();
        c.wanted(ls[1], true, 0);
        c.wanted(ls[4], false, 0);
        c.update(50 * MS);
        VpT.check(c.missing == 0, "50 ms: not late");
        c.update(150 * MS);
        VpT.check(c.updates == 2 && c.missing == 1 && c.nearMissing == 1, "150 ms: late, the near one too");
        f(level, "data").set(ls[1], unsafe.allocateInstance(mesh));
        c.update(220 * MS);
        VpT.check(c.waits[4] == 1 && c.nearWaits[4] == 1 && c.waiting.size() == 1 && c.missing == 2 && c.nearMissing == 1, "it shows after 220 ms");
        c.update(3500 * MS);
        VpT.check(c.gone == 1 && c.waiting.isEmpty() && VpFirstMeshes.Counts.under(c.waits, 90) == 250, "never asked for again: it left the view");
        System.out.println("VpFirstMeshesWeaveTest ok: " + c);
    }

    private static String order(Class<?> builds, Class<?> queued, Method queue, Object[] ls, float[] at) throws Exception {
        f(builds, "queued").setInt(null, 0);
        for (int i = 0; i < ls.length; i++) queue.invoke(null, ls[i], null, 0, false, at[i]);
        ArrayList<Object> q = new ArrayList<>((ArrayList<?>) f(builds, "queue").get(null));
        Field p = f(queued, "priority"), l = f(queued, "l");
        q.sort(Comparator.comparing(x -> { try { return p.getFloat(x); } catch (IllegalAccessException e) { throw new RuntimeException(e); } }));
        StringBuilder s = new StringBuilder();
        for (Object x : q) s.append((char) ('a' + java.util.Arrays.asList(ls).indexOf(l.get(x))));
        return s.toString();
    }
}
