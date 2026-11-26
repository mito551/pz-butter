import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

/**
 * The advice in vh.perf.Patches woven by the real ZombieBuddy onto the installed target jar, in a plain JVM (no game):
 * ZombieBuddy's PatchEngine on an Instrumentation from its bundled ByteBuddyAgent. Needs -Djdk.attach.allowAttachSelf=true.
 */
public class WeaveTest {
    static String log;

    public static void main(String[] args) throws Throwable {
        weave();
        weavesClean();
        System.out.println("WeaveTest ok");
    }

    /** Loads every class the advice names, then weaves; ZombieBuddy's and Byte Buddy's output is kept for the checks. */
    static void weave() throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        for (Class<?> a : vh.perf.Patches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) Class.forName(p.className());
        }
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("vh.perf", WeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        log = buf.toString();
    }

    /** Every advised class is transformed and Byte Buddy reports no error (a bad binding fails the whole class). */
    static void weavesClean() {
        assert !log.contains("ERROR") && !log.contains("Exception") : log;
        for (Class<?> a : vh.perf.Patches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) assert log.contains("Transformed: " + p.className()) : p.className() + " not woven:\n" + log;
        }
    }
}
