import ws.perf.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

/** The advice in ws.perf.Patches woven by the real ZombieBuddy onto the installed Wind Sway jar, in a plain JVM (no game). Needs -Djdk.attach.allowAttachSelf=true. */
public class WeaveTest {
    public static void main(String[] args) throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        for (Class<?> a : Patches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) Class.forName(p.className(), false, WeaveTest.class.getClassLoader());
        }
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("ws.perf", WeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString();
        assert !log.contains("ERROR") && !log.contains("Exception") : log;
        for (Class<?> a : Patches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) assert log.contains("Transformed: " + p.className()) : p.className() + " not woven:\n" + log;
        }
        // the woven coverRows with the item off (held) runs the original: no cover is set, so it returns at once
        Class.forName("viewpointwind.LeafFall").getMethod("coverRows", int.class, int.class).invoke(null, -56, 56);
        assert !CoverCache.gate.on;
        System.out.println("WeaveTest ok");
    }
}
