package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * Against the installed Viewpoint jar in a plain JVM: every hook woven by the real ZombieBuddy, every quality knob and pool reachable, and
 * a knob moved and restored on the real setting objects. Needs -Djdk.attach.allowAttachSelf=true.
 */
final class VpViewpointJarTest {
    /** vp.perf unit classes with a bind(); every bind resolves its members against the installed jar. */
    static String[] UNITS = {"pzbutter.VpFboRelease", "pzbutter.VpPacing", "pzbutter.VpOutlines", "pzbutter.VpPackChoice", "pzbutter.VpDds", "pzbutter.VpPackPump", "pzbutter.VpPoolCaps", "pzbutter.VpShellPack", "pzbutter.VpDynRes", "pzbutter.VpGpuCull", "pzbutter.VpModelCache", "pzbutter.VpFloorBc"};

    public static void main(String[] args) throws Throwable {
        knobsBind();
        weave();
        units();
        System.out.println("ViewpointJarTest ok");
    }

    static void units() throws ReflectiveOperationException {
        for (String u : UNITS) {
            java.lang.reflect.Method m = Class.forName(u).getMethod("bind");
            m.setAccessible(true);   // unit classes are package-private on purpose
            m.invoke(null);
        }
    }

    static void weave() throws Throwable {
        var f = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        f.setAccessible(true);
        f.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        for (Class<?> a : VpPatches.class.getDeclaredClasses()) {
            Patch p = a.getAnnotation(Patch.class);
            if (p != null) Class.forName(p.className(), false, VpViewpointJarTest.class.getClassLoader());
        }
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", VpViewpointJarTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString();
        assert !log.contains("[!]") : log;
        for (Class<?> a : VpPatches.class.getDeclaredClasses()) {
            Patch p = a.getAnnotation(Patch.class);
            if (p != null) assert log.contains("Transformed: " + p.className() + " ") : p.className() + " not woven";
        }
    }

    static void knobsBind() throws Throwable {
        Class<?> number = Class.forName("viewpoint.platform.LiveSettings$Number");
        Class<?> live = Class.forName("pzbutter.VpQuality$Live");
        Constructor<?> make = live.getDeclaredConstructor(Object.class);
        make.setAccessible(true);
        java.io.File journal = java.io.File.createTempFile("pzb-vp", ".properties");
        journal.delete();
        VpKnobs knobs = new VpKnobs(journal);
        java.util.List<VpKnobs.Num> nums = new java.util.ArrayList<>();
        for (VpKnobs.Spec s : VpKnobs.SPECS) {
            Object setting = AddonGate.staticField(Class.forName(s.cls()), s.field(), number).get();
            VpKnobs.Num n = (VpKnobs.Num) make.newInstance(setting);
            assert n.min() < n.max() && n.get() >= n.min() && n.get() <= n.max() : s + " " + n.get() + " in " + n.min() + ".." + n.max();
            knobs.bind(s, n);
            nums.add(n);
        }
        float[] stock = new float[nums.size()];
        for (int i = 0; i < stock.length; i++) stock[i] = nums.get(i).get();
        knobs.tier(5);
        int moved = 0;
        for (int i = 0; i < stock.length; i++) if (nums.get(i).get() < stock[i]) moved++;
        assert moved >= 8 : "tier 5 lowers the real settings: " + moved;
        knobs.restore();
        for (int i = 0; i < stock.length; i++) assert nums.get(i).get() == stock[i] : VpKnobs.SPECS[i] + " " + stock[i] + " -> " + nums.get(i).get();
        Method pools = Class.forName("pzbutter.VpQuality").getDeclaredMethod("pools");
        pools.setAccessible(true);
        assert ((Object[]) pools.invoke(null)).length == 5;
    }
}
