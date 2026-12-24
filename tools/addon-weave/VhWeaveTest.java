package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

/**
 * The advice in VhPatches woven by the real ZombieBuddy onto the installed target jar, in a plain JVM (no game):
 * ZombieBuddy's PatchEngine on an Instrumentation from its bundled ByteBuddyAgent. Needs -Djdk.attach.allowAttachSelf=true.
 */
final class VhWeaveTest {
    static String log;

    public static void main(String[] args) throws Throwable {
        weave();
        weavesClean();
        drawSkipsAfterProof();
        drawRunsAfterVehicleDraw();
        drawOtherProgramRuns();
        drawBindingDuringCall();
        sleepWindow();
        sleepLeavesOtherCars();
        doorGenerationFiltered();
        VhState.Wedged.after(1.5);   // C-481: throws if a field of the installed mod is missing
        System.out.println("VhWeaveTest ok");
    }

    /** Loads every class the advice names, then weaves; ZombieBuddy's and Byte Buddy's output is kept for the checks. */
    static void weave() throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        for (Class<?> a : VhPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) Class.forName(p.className(), false, VhWeaveTest.class.getClassLoader());
        }
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", VhWeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
    }

    /** Every advised class is transformed and Byte Buddy reports no error (a bad binding fails the whole class). */
    static void weavesClean() {
        assert !log.contains("ERROR") && !log.contains("Exception") : log;
        for (Class<?> a : VhPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) assert log.contains("Transformed: " + p.className()) : p.className() + " not woven:\n" + log;
        }
    }

    /** Viewpoint's GlProgram as C1 and SoftBody.uniforms see it: has/set by name into a Uniforms-like value cache. */
    public static class Prog {
        public static class Vals { float[][] floats = new float[16][]; Integer[] ints = new Integer[1]; }
        final Vals values = new Vals();
        final java.util.Map<String, Integer> loc = new java.util.HashMap<>();
        int hasCalls;
        public boolean has(String n) { hasCalls++; return true; }
        public void set(String n, float f) { values.floats[loc.computeIfAbsent(n, k -> loc.size())] = new float[] {f}; }
        public void set(String n, float x, float y, float z) { values.floats[loc.computeIfAbsent(n, k -> loc.size())] = new float[] {x, y, z}; }
        public void set(String n, org.joml.Matrix4f m) { values.floats[loc.computeIfAbsent(n, k -> loc.size())] = m.get(new float[16]); }
        public void setVec3s(String n, java.nio.FloatBuffer b) { values.floats[loc.computeIfAbsent(n, k -> loc.size())] = new float[] {b.remaining()}; }
    }

    static java.lang.invoke.MethodHandle uniforms() throws Throwable {
        return java.lang.invoke.MethodHandles.lookup().findStatic(Class.forName("wt.immersive.SoftBody"), "uniforms",
                java.lang.invoke.MethodType.methodType(void.class, Object.class, Object.class, int.class));
    }

    /** Zero draws on one program: the original runs and is compared until proven, then the repeats are skipped. */
    static void drawSkipsAfterProof() throws Throwable {
        var u = uniforms();
        Prog p = new Prog();
        Object draws = new Object();
        for (int i = 0; i < 2100; i++) u.invokeExact((Object) p, draws, i & 15);
        assert VhState.DrawGate.check.proven() && VhState.DrawGate.gate.on : "proven on unchanged uniforms";
        int before = p.hasCalls;
        for (int i = 0; i < 100; i++) u.invokeExact((Object) p, draws, i & 15);
        assert p.hasCalls == before : "repeated zero draws skipped: " + (p.hasCalls - before);
    }

    /** A draw with a soft-body binding runs, and so does the next zero draw (it writes the zeros back). */
    @SuppressWarnings("unchecked")
    static void drawRunsAfterVehicleDraw() throws Throwable {
        var u = uniforms();
        Prog p = new Prog();
        Object draws = new Object();
        u.invokeExact((Object) p, draws, 0);
        u.invokeExact((Object) p, draws, 0);
        Class<?> bc = Class.forName("wt.immersive.SoftBody$Binding");
        var ctor = bc.getDeclaredConstructor(float[].class, org.joml.Vector3f.class, org.joml.Vector3f.class, org.joml.Matrix4f.class,
                org.joml.Matrix4f.class, org.joml.Matrix4f.class, org.joml.Matrix4f.class);
        ctor.setAccessible(true);
        Object binding = ctor.newInstance(new float[0], new org.joml.Vector3f(), new org.joml.Vector3f(), new org.joml.Matrix4f(),
                new org.joml.Matrix4f(), new org.joml.Matrix4f(), new org.joml.Matrix4f());
        java.lang.reflect.Field sf = Class.forName("wt.immersive.SoftBody").getDeclaredField("scenes");
        sf.setAccessible(true);
        java.util.Map<Object, java.util.Map<Integer, Object>> scenes = (java.util.Map<Object, java.util.Map<Integer, Object>>) sf.get(null);
        synchronized (Class.forName("wt.immersive.SoftBody")) { scenes.computeIfAbsent(draws, k -> new java.util.HashMap<>()).put(5, binding); }
        int h = p.hasCalls;
        u.invokeExact((Object) p, draws, 5);
        assert p.hasCalls > h : "a vehicle draw always runs";
        h = p.hasCalls;
        u.invokeExact((Object) p, draws, 0);
        assert p.hasCalls > h : "the zero draw after it runs";
        h = p.hasCalls;
        u.invokeExact((Object) p, draws, 0);
        assert p.hasCalls == h : "and the one after that is skipped again";
        synchronized (Class.forName("wt.immersive.SoftBody")) { scenes.remove(draws); }
    }

    static void drawOtherProgramRuns() throws Throwable {
        var u = uniforms();
        Prog p = new Prog(), q = new Prog();
        Object draws = new Object();
        u.invokeExact((Object) p, draws, 0);
        u.invokeExact((Object) p, draws, 0);
        int h = q.hasCalls;
        u.invokeExact((Object) q, draws, 0);
        assert q.hasCalls > h : "first draw on another program runs";
    }

    /** The scan window opens at StructuralVehicles.advance and closes at StructuralTowing.wake (and on the way out). */
    static void sleepWindow() throws Throwable {
        Class<?> sv = Class.forName("wt.immersive.StructuralVehicles");
        var adv = sv.getDeclaredMethod("advance", double.class);
        adv.setAccessible(true);
        assert VhState.OccupiedSleep.scanning == null;
        VhState.OccupiedSleep.gate.on = true;
        try { adv.invoke(null, 0.016); } finally { VhState.OccupiedSleep.gate.on = false; }
        assert VhState.OccupiedSleep.scanning == null : "closed after advance (at wake or on exit)";
        Class<?> st = Class.forName("wt.immersive.StructuralTowing");
        var wake = st.getDeclaredMethod("wake", Class.forName("[Lwt.immersive.StructuralVehicles$Rig;"), boolean[].class);
        wake.setAccessible(true);
        VhState.OccupiedSleep.scanning = Thread.currentThread();
        wake.invoke(null, java.lang.reflect.Array.newInstance(Class.forName("wt.immersive.StructuralVehicles$Rig"), 0), new boolean[0]);
        assert VhState.OccupiedSleep.scanning == null : "closed at wake";
    }

    public static class NotACar { public Object getDriver() { return "driver"; } }

    /** Inside the window, a getDriver read on anything that is not an engine-off BaseVehicle is untouched. */
    static void sleepLeavesOtherCars() throws Throwable {
        var call = Class.forName("wt.immersive.Access").getMethod("call", Object.class, String.class);
        VhState.OccupiedSleep.gate.on = true;
        VhState.OccupiedSleep.scanning = Thread.currentThread();
        try { assert "driver".equals(call.invoke(null, new NotACar(), "getDriver")); }
        finally { VhState.OccupiedSleep.scanning = null; VhState.OccupiedSleep.gate.on = false; }
    }

    /**
     * C4 end to end on the real jars: Atmospherics bumps its door generation, the vehicle mod's WeatherLink.doorGeneration
     * reads it through its own link. A far door (event from a vanilla door hook, paired with Atmospherics' own
     * nativeDoorChanged bump) leaves the read value unchanged; DoorPhysics.dirty on an entry with no square is counted near
     * (hooked) and moves it. (dirty on a real square needs a loaded world.)
     */
    static void doorGenerationFiltered() throws Throwable {
        var gen = Class.forName("wt.immersive.WeatherLink").getDeclaredMethod("doorGeneration");
        gen.setAccessible(true);
        Class<?> dp = Class.forName("wt.atmospherics.world.DoorPhysics"), ec = Class.forName("wt.atmospherics.world.DoorPhysics$Entry");
        var dirty = dp.getDeclaredMethod("dirty", ec);
        dirty.setAccessible(true);
        var bump = dp.getDeclaredMethod("nativeDoorChanged");
        java.lang.reflect.Field uf = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        Object near = uf.getType().getMethod("allocateInstance", Class.class).invoke(uf.get(null), ec);
        VhState.DoorFilter.gate.on = true;
        try {
            long g0 = (long) gen.invoke(null);
            VhState.DoorFilter.it.event(false);
            bump.invoke(null);
            assert (long) gen.invoke(null) == g0 : "a far door does not move what the vehicle mod reads";
            dirty.invoke(null, near);
            long g1 = (long) gen.invoke(null);
            assert g1 == g0 + 1 : "a door with no square moves it: " + g0 + " -> " + g1;
            bump.invoke(null);
            assert (long) gen.invoke(null) == g1 + 1 : "a bump with no door seen moves it";
        } finally { VhState.DoorFilter.gate.on = false; }
    }

    /** A Prog whose has() lets a binding appear mid-call, as the main thread's capture could between C1's check and the body's own lookup. */
    public static class RacyProg extends Prog {
        Runnable onHas;
        @Override public boolean has(String n) { if (onHas != null && n.equals("uImmersiveBodyMin")) { Runnable r = onHas; onHas = null; r.run(); } return super.has(n); }
    }

    /** The call took the binding path (non-zero) although it looked like a zero draw on entry: the next zero draw must run. */
    @SuppressWarnings("unchecked")
    static void drawBindingDuringCall() throws Throwable {
        var u = uniforms();
        RacyProg p = new RacyProg();
        Object draws = new Object();
        u.invokeExact((Object) p, draws, 0);
        u.invokeExact((Object) p, draws, 0);
        Class<?> sbc = Class.forName("wt.immersive.SoftBody"), bc = Class.forName("wt.immersive.SoftBody$Binding");
        var ctor = bc.getDeclaredConstructor(float[].class, org.joml.Vector3f.class, org.joml.Vector3f.class, org.joml.Matrix4f.class,
                org.joml.Matrix4f.class, org.joml.Matrix4f.class, org.joml.Matrix4f.class);
        ctor.setAccessible(true);
        Object binding = ctor.newInstance(new float[0], new org.joml.Vector3f(), new org.joml.Vector3f(), new org.joml.Matrix4f(),
                new org.joml.Matrix4f(), new org.joml.Matrix4f(), new org.joml.Matrix4f());
        java.lang.reflect.Field sf = sbc.getDeclaredField("scenes");
        sf.setAccessible(true);
        java.util.Map<Object, java.util.Map<Integer, Object>> scenes = (java.util.Map<Object, java.util.Map<Integer, Object>>) sf.get(null);
        // the previous call was a zero draw on p, so this one is a skip candidate... make it not a repeat: switch program first
        Prog other = new Prog();
        u.invokeExact((Object) other, draws, 0);
        p.onHas = () -> { synchronized (sbc) { scenes.computeIfAbsent(draws, k -> new java.util.HashMap<>()).put(1, binding); } };
        u.invokeExact((Object) p, draws, 1);   // zero on entry, binding path in the body
        synchronized (sbc) { scenes.remove(draws); }
        int h = p.hasCalls;
        u.invokeExact((Object) p, draws, 1);
        assert p.hasCalls > h : "after a call that wrote the deformation uniforms, the next zero draw must run";
    }
}
