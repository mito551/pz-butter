package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** C-301: Viewpoint's own LampReadbacks.copy with VpLampCopies woven onto it by the real ZombieBuddy: the same bytes as before, one array for equal ones. */
final class VpLampCopiesWeaveTest {
    public static void main(String[] args) throws Throwable {
        ClassLoader cl = VpLampCopiesWeaveTest.class.getClassLoader();
        Class<?> c = Class.forName("viewpoint.render.LampReadbacks", false, cl);
        Method copy = c.getDeclaredMethod("copy", ByteBuffer.class, long.class, long.class);
        copy.setAccessible(true);
        int n = 2048 * 2048 * 4, at = 4096;
        ByteBuffer car = ByteBuffer.allocateDirect(at + n + 64), other = ByteBuffer.allocateDirect(at + n + 64);
        for (int i = 0; i < car.capacity(); i += 4) { car.putInt(i, i * 31); other.putInt(i, i * 31); }
        other.put(at + n - 1, (byte) (other.get(at + n - 1) + 1));   // differs in the last byte only
        byte[] stock = (byte[]) copy.invoke(null, car, (long) at, (long) at + n);
        VpT.check(stock != copy.invoke(null, car, (long) at, (long) at + n), "unpatched: a new array each time");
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
        VpT.check(!log.contains("ERROR") && log.contains("Transformed: viewpoint.render.LampReadbacks"), log);
        byte[] a = (byte[]) copy.invoke(null, car, (long) at, (long) at + n), b = (byte[]) copy.invoke(null, car, (long) at, (long) at + n);
        VpT.check(Arrays.equals(a, stock) && a == b, "an equal copy is the same array");
        byte[] d = (byte[]) copy.invoke(null, other, (long) at, (long) at + n);
        VpT.check(d != a && d[n - 1] != a[n - 1] && Arrays.equals(d, 0, n - 1, a, 0, n - 1), "one byte apart: its own array");
        int between = at + (n - 8 >>> 4) / 2;   // a byte none of the sampled words covers
        car.put(between, (byte) (car.get(between) ^ 1));
        byte[] e = (byte[]) copy.invoke(null, car, (long) at, (long) at + n);
        car.put(between, (byte) (car.get(between) ^ 1));
        VpT.check(e != a && e[between - at] != a[between - at], "one bit apart between the samples: its own array");
        VpT.check(copy.invoke(null, car, 0L, 64L) != copy.invoke(null, car, 0L, 64L), "small ones are left alone");
        VpT.check(VpLampCopies.shared == 1 && VpLampCopies.fresh == 3 && car.position() == 0, "counts, and the buffer is not moved");
        VpLampCopies.gate.on = false;
        VpT.check(a != copy.invoke(null, car, (long) at, (long) at + n), "off: as Viewpoint");
        VpLampCopies.gate.on = true;
        long t = System.nanoTime();
        for (int i = 0; i < 200; i++) copy.invoke(null, car, (long) at, (long) at + n);
        long shared = System.nanoTime() - t;
        VpLampCopies.gate.on = false;
        t = System.nanoTime();
        for (int i = 0; i < 200; i++) copy.invoke(null, car, (long) at, (long) at + n);
        long stockNs = System.nanoTime() - t;
        java.lang.ref.Reference.reachabilityFence(a);
        System.out.printf("VpLampCopiesWeaveTest ok, a 16 MB copy: %.2f ms shared, %.2f ms as Viewpoint%n", shared / 200e6, stockNs / 200e6);
    }
}
