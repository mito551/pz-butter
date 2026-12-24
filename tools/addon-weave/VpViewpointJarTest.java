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
    static String[] UNITS = {"pzbutter.VpFboRelease", "pzbutter.VpPacing", "pzbutter.VpOutlines", "pzbutter.VpPackChoice", "pzbutter.VpDds", "pzbutter.VpPackPump", "pzbutter.VpPoolCaps", "pzbutter.VpShellPack", "pzbutter.VpDynRes", "pzbutter.VpGpuCull", "pzbutter.VpModelCache", "pzbutter.VpFloorBc", "pzbutter.VpTelemetryGate", "pzbutter.VpIrisExprFast"};

    public static void main(String[] args) throws Throwable {
        knobsBind();
        weave();
        units();
        telemetry();
        shaders();
        System.out.println("ViewpointJarTest ok");
    }

    /** Nothing shown: the woven timer calls return at once. There is no OpenGL here, so one that ran would throw. */
    static void telemetry() throws Throwable {
        ClassLoader l = VpViewpointJarTest.class.getClassLoader();
        Class<?> parts = Class.forName("viewpoint.platform.GpuParts", true, l), triangles = Class.forName("viewpoint.platform.GpuTriangles", true, l),
            owners = Class.forName("viewpoint.render.OwnerTimers", true, l), lua = Class.forName("viewpoint.game.LuaTimes", true, l);
        VpTelemetryGate.gate.on = true;
        VpTelemetryGate.frame();
        assert VpTelemetryGate.gate.on && VpTelemetryGate.skipGpu() : "Viewpoint's displays are found, and closed";
        VpTelemetryGate.gpuFrameEnded();
        for (Class<?> c : new Class<?>[] {parts, triangles}) {
            call(c, "begin", 0);
            call(c, "end", c == parts ? new Object[] {0} : new Object[0]);
            call(c, "frameEnded");
        }
        assert (int) call(owners, "begin", 1, 0) == -1;
        call(owners, "end", -1);
        call(owners, "hook", 1, 5L);
        assert !(boolean) AddonGate.staticField(owners, "hooked", boolean.class).get();
        call(owners, "frameEnded");
        call(lua, "triggering", "OnTick");
        assert (int) AddonGate.staticField(lua, "eventDepth", int.class).get() == 0;
        VpTelemetryGate.asked();
        call(lua, "triggering", "OnTick");
        assert (int) AddonGate.staticField(lua, "eventDepth", int.class).get() == 1;
        call(lua, "triggered");
        assert (int) AddonGate.staticField(lua, "eventDepth", int.class).get() == 0;
        VpTelemetryGate.gate.on = false;
        VpTelemetryGate.frame();
    }

    /** Viewpoint's own reading, whole programs with everything they include: files of the mod and of a pack come through the hook, once each. */
    static void shaders() throws Throwable {
        ClassLoader l = VpViewpointJarTest.class.getClassLoader();
        Class<?> shaders = Class.forName("viewpoint.platform.Shaders", true, l), packs = Class.forName("viewpoint.platform.ShaderPacks", true, l);
        Object active = call(packs, "atDefaults", call(packs, "builtIn", "default"), 0);
        for (var f : VpShaderFast.FILES.values()) f.gate().on = true;
        for (String[] want : new String[][] {{"gtao.frag", "shaderGtaoFast"}, {"light.frag", "shaderLightFast"}, {"light.frag", "shaderLampShadowFast"}, {"cloud.frag", "shaderCloudsFast"}}) {
            Object source = call(shaders, "load", want[0], active);
            var text = source.getClass().getDeclaredField("text");
            text.setAccessible(true);
            assert ((String) text.get(source)).split("// PZ Butter: vp." + want[1], -1).length == 2 : want[0] + " " + want[1];
        }
        for (var f : VpShaderFast.FILES.values()) f.gate().on = false;
    }

    private static Object call(Class<?> c, String name, Object... args) throws Exception {
        for (Method m : c.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == args.length) { m.setAccessible(true); return m.invoke(null, args); }
        throw new NoSuchMethodException(c + "." + name);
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
