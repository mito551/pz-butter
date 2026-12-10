package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;

/**
 * The advice in AtmPatches woven by the real ZombieBuddy onto the installed Atmospherics and Viewpoint jars, in a plain
 * JVM (no game): ZombieBuddy's PatchEngine on an Instrumentation from its bundled ByteBuddyAgent. Needs -Djdk.attach.allowAttachSelf=true.
 */
final class AtmWeaveTest {
    static String log;

    public static void main(String[] args) throws Throwable {
        weave();
        captureRecordsNothingBeforeStart();
        weavesClean();
        uniformOnceWoven();
        colourOuterOverloadRuns();
        typeCacheWoven();
        animCondReturnsResult();
        System.out.println("AtmWeaveTest ok");
    }

    /** Loads every class the advice names, then weaves; ZombieBuddy's and Byte Buddy's output is kept for the checks. */
    static void weave() throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        for (Class<?> a : AtmPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) Class.forName(p.className(), false, AtmWeaveTest.class.getClassLoader());
        }
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", AtmWeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
    }

    /** Every advised class is transformed and Byte Buddy reports no error (a bad binding fails the whole class). */
    static void weavesClean() {
        assert !log.contains("ERROR") && !log.contains("Exception") : log;
        for (Class<?> a : AtmPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) assert log.contains("Transformed: " + p.className()) : p.className() + " not woven:\n" + log;
        }
    }

    /** A program as the handlers see it: has(name) by reflection; every name asked is recorded. */
    public static class Prog {
        public final List<String> names = new ArrayList<>();
        public boolean has(String n) { names.add(n); return false; }
    }

    static MethodHandle handle(String cls, String name, MethodType t) throws Throwable {
        return MethodHandles.lookup().findStatic(Class.forName(cls), name, t);
    }

    /** P1 on a woven handler: the second bind of a program in one frame is skipped, a new frame runs it again. */
    static void uniformOnceWoven() throws Throwable {
        MethodHandle clouds = handle("wt.atmospherics.world.Clouds", "use", MethodType.methodType(void.class, Object.class));
        AtmGates.UniformOnce.gate.on = true;
        try {
            Prog p = new Prog();
            AtmGates.Frame.next();
            clouds.invokeExact((Object) p);
            assert p.names.contains("uImmersiveClouds") : p.names;
            int n = p.names.size();
            clouds.invokeExact((Object) p);
            assert p.names.size() == n : "second bind in the same frame skipped: " + p.names;
            AtmGates.Frame.next();
            clouds.invokeExact((Object) p);
            assert p.names.size() > n : "new frame uploads again";
        } finally { AtmGates.UniformOnce.gate.on = false; }
    }

    /** SnowColour.use(Object) calls use(Object, null): only the 2-argument overload is advised, so the real upload runs. */
    static void colourOuterOverloadRuns() throws Throwable {
        MethodHandle one = handle("wt.atmospherics.world.SnowColour", "use", MethodType.methodType(void.class, Object.class));
        AtmGates.UniformOnce.gate.on = true;
        try {
            Prog p = new Prog();
            AtmGates.Frame.next();
            one.invokeExact((Object) p);
            assert p.names.contains("uImmersiveCover") : "the 2-argument body ran: " + p.names;
            int n = p.names.size();
            one.invokeExact((Object) p);
            assert p.names.size() == n : "second bind skipped: " + p.names;
        } finally { AtmGates.UniformOnce.gate.on = false; }
    }

    /** P8: the original answers until proven, then the cache does; an unknown name still throws as stock. */
    static void typeCacheWoven() throws Throwable {
        MethodHandle type = handle("wt.atmospherics.world.Access", "type", MethodType.methodType(Class.class, String.class));
        for (int i = 0; i < 5001; i++) assert (Class<?>) type.invokeExact("java.lang.String") == String.class;
        assert AtmGates.TypeCache.WORLD.check.proven() : "proven after 5000 equal answers";
        assert (Class<?>) type.invokeExact("java.lang.String") == String.class : "cached answer through the return value";
        try {
            Class<?> c = (Class<?>) type.invokeExact("no.such.Type");
            assert false : "unknown name returned " + c;
        } catch (ClassNotFoundException expected) { }
        assert AtmGates.TypeCache.WORLD.gate.on;
    }

    /** P10: a non-player's answer is the third argument; after the proof the skip sets it as the return value. */
    static void animCondReturnsResult() throws Throwable {
        MethodHandle ac = handle("wt.atmospherics.world.SnowMotion", "animationCondition",
                MethodType.methodType(boolean.class, Object.class, Object.class, boolean.class));
        AtmGates.AnimCond.gate.on = true;
        try {
            Object chr = new Object();
            for (int i = 0; i < 5001; i++) {
                boolean r = (i & 1) == 0;
                assert (boolean) ac.invokeExact((Object) null, chr, r) == r;
            }
            assert AtmGates.AnimCond.check.proven();
            assert (boolean) ac.invokeExact((Object) null, chr, true);
            assert !(boolean) ac.invokeExact((Object) null, chr, false);
        } finally { AtmGates.AnimCond.gate.on = false; }
    }

    /** Before Main.start the entry reads no key, so the exit must not mark a capture as recorded. */
    static void captureRecordsNothingBeforeStart() throws Throwable {
        var field = Class.forName("wt.atmospherics.world.Renderer").getDeclaredField("capturedFrame");
        field.setAccessible(true);
        AtmGates.CaptureGate.gate.on = true;
        try {
            assert !AtmGates.CaptureGate.enter() : "not started: never skip";
            AtmGates.CaptureGate.exit();
            assert !AtmGates.CaptureGate.skip(0, 0, 0, 0, field.getLong(null)) : "nothing was recorded";
        } finally { AtmGates.CaptureGate.gate.on = false; }
    }
}
