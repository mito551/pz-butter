package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * R18S-T1: every core @Patch holder woven by the real ZombieBuddy (PatchEngine + PatchTransformer + Byte Buddy Advice) onto the installed
 * game jar, in a plain JVM of its own. Direct advice calls in SelfTest cannot see a rejected instrumentation.
 * ZombieBuddy reports a failure as a "[!]" line (and still prints "Transformed:"). A hook whose arguments fit no overload is silent: Byte
 * Buddy just matches nothing, so that case has its own rule (unbound). Needs -Djdk.attach.allowAttachSelf=true.
 */
public final class WeaveCheck {
    private WeaveCheck() {}

    /** Classes the game jar lacks: PZArrayList is newer than the jar, PlayerModels belongs to the Size Matters mod (SmTest checks it against that mod's jar). */
    static final Set<String> ABSENT = Set.of("com.viewpointmovement.core.PoseApplier", "grassiergrass.GrassTrails", "zombie.util.list.PZArrayList", "viewpoint.platform.BuildPin", "viewpoint.platform.Graphics", "viewpoint.platform.SettingsWindow", "viewpoint.IsoUpkeep", "viewpoint.platform.ImGuiFrame", "viewpoint.render.LampReadbacks", "boundaryfix.RuntimeProfile", "viewpoint.FixHooks", "viewpoint.UiBetween", "viewpoint.FrameBetween", "viewpoint.light.LightLayout", "igorgogolev.zombieheight.PlayerModels", "prv2.Settings", "vpp.Render", "vpp.Shape", "vpp.RealCollision", "vpp.Steps", "vpp.Posed", "vpp.Props", "vpp.Rides", "viewpoint.FP", "viewpoint.far.FarWorld", "viewpoint.far.ShellCache", "viewpoint.game.FixedTick", "viewpoint.game.ChunkLoads", "viewpoint.game.IsoChunkTextures", "viewpoint.game.LuaTimes", "viewpoint.game.TableReads", "viewpoint.light.Daylight", "viewpoint.light.FloorPlans", "viewpoint.light.Headlights", "viewpoint.light.Lights", "viewpoint.light.Torches", "viewpoint.models.CharacterRate", "viewpoint.packs.ArtReader", "viewpoint.packs.ModelPacks", "viewpoint.packs.PackLoads", "viewpoint.platform.LiveSettings", "viewpoint.platform.PackPath", "viewpoint.iris.UniformExpression", "viewpoint.platform.GpuParts", "viewpoint.platform.GpuTriangles", "viewpoint.platform.Profile", "viewpoint.platform.ProfilerWindow", "viewpoint.platform.ScopeHistory", "viewpoint.render.OwnerTimers", "viewpoint.platform.Shaders", "viewpoint.render.FarGpu$Shell", "viewpoint.render.FloorBaker", "viewpoint.render.FloorSlices", "viewpoint.render.IrisLibrary", "viewpoint.render.KeptShell", "viewpoint.render.ModelPass", "viewpoint.render.PackArena", "viewpoint.render.PackArt", "viewpoint.render.PackData", "viewpoint.render.PackDraws", "viewpoint.render.PackModels", "viewpoint.render.ShellArena", "viewpoint.render.TargetFit", "viewpoint.render.TargetOutline", "viewpoint.render.WallArray", "viewpoint.sim.SkeletonApply", "viewpoint.sim.SkeletonPort", "viewpoint.sim.SkeletonSlots", "viewpoint.world.Blood", "viewpoint.world.BodyCards", "viewpoint.world.ChunkBuilds", "viewpoint.world.ChunkCache", "viewpoint.world.Flames", "viewpoint.world.PackGather", "xeg.camera.XEGLook", "vptw.Reveals", "shelfcontents.Tracker", "shelfcontents.Draw", "viewpoint.render.ModelDraws", "viewpoint.render.FrameUniforms", "wt.atmospherics.Access", "wt.atmospherics.FoliageWind", "wt.atmospherics.Main", "wt.atmospherics.SnowDrifts", "wt.atmospherics.world.Access", "wt.atmospherics.world.Clouds", "wt.atmospherics.world.Renderer", "wt.atmospherics.world.SnowActors", "wt.atmospherics.world.SnowColour", "wt.atmospherics.world.SnowDrifts", "wt.atmospherics.world.SnowLighting", "wt.atmospherics.world.SnowMotion", "wt.atmospherics.world.TreeShader", "wt.atmospherics.world.DoorPhysics", "wt.immersive.Access", "wt.immersive.SoftBody", "wt.immersive.StructuralNetwork", "wt.immersive.StructuralTowing", "wt.immersive.StructuralVehicles", "wt.immersive.VehiclePanels", "wt.immersive.WeatherLink");

    public static void main(String[] args) throws Throwable {
        unboundSelfCheck();
        var f = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        f.setAccessible(true);
        f.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        ClassLoader loader = WeaveCheck.class.getClassLoader();
        List<String> bad = new ArrayList<>();
        TreeSet<String> targets = new TreeSet<>();
        int holders = 0;
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> holder : outer.getDeclaredClasses()) {
                Patch p = holder.getAnnotation(Patch.class);
                if (p == null) continue;
                Class<?> target;
                try { target = Class.forName(p.className(), false, loader); }
                catch (ClassNotFoundException e) {
                    if (!ABSENT.contains(p.className())) bad.add(name(holder) + ": no class " + p.className());
                    continue;
                }
                holders++;
                targets.add(p.className());
                String why = unbound(holder, target, p.methodName());
                if (why != null) bad.add(name(holder) + " -> " + p.className() + "." + p.methodName() + ": " + why);
            }
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", loader); ZbAccess.applyHorde(loader); }   // ZombieBuddy reads one package per call
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString();
        log.lines().filter(l -> l.contains("[!]") && ABSENT.stream().noneMatch(l::contains)).distinct().forEach(bad::add);
        for (String t : targets) if (!log.contains("Transformed: " + t + " ")) bad.add("not woven: " + t + log.lines().filter(l -> l.contains(t.substring(t.lastIndexOf('.') + 1))).limit(3).map(l -> "\n    " + l).reduce("", String::concat));
        if (!bad.isEmpty()) throw new AssertionError("weave problems (" + bad.size() + "):\n" + String.join("\n", bad));
        if (holders < 300) throw new AssertionError("only " + holders + " holders seen: ModCompat.OUTERS no longer covers the hooks");
        System.out.println("WeaveCheck ok: " + holders + " holders on " + targets.size() + " game classes");
    }

    private static String name(Class<?> holder) { return holder.getEnclosingClass().getSimpleName() + "." + holder.getSimpleName(); }

    /** Null when some target method of that name accepts every @Argument and @This of every advice method; otherwise why none does. */
    static String unbound(Class<?> holder, Class<?> target, String method) {
        List<Executable> named = new ArrayList<>();
        if (method.equals("<init>")) named.addAll(List.of(target.getDeclaredConstructors()));
        else for (Method m : target.getDeclaredMethods()) if (m.getName().equals(method)) named.add(m);
        if (named.isEmpty()) return null;   // inherited or pattern names: ZombieBuddy's own "not found" line covers these
        for (Executable e : named) if (accepts(holder, e)) return null;
        return "no overload accepts the advice arguments: " + named;
    }

    private static boolean accepts(Class<?> holder, Executable target) {
        Class<?>[] have = target.getParameterTypes();
        for (Method advice : holder.getDeclaredMethods()) {
            if (!advice.isAnnotationPresent(Patch.OnEnter.class) && !advice.isAnnotationPresent(Patch.OnExit.class)) continue;
            Annotation[][] ann = advice.getParameterAnnotations();
            Class<?>[] want = advice.getParameterTypes();
            for (int i = 0; i < want.length; i++)
                for (Annotation a : ann[i]) {
                    if (a instanceof Patch.Argument arg && (arg.value() >= have.length || !fits(want[i], have[arg.value()]))) return false;
                    if (a instanceof Patch.This && Modifier.isStatic(target.getModifiers())) return false;
                }
        }
        return true;
    }

    /** Object takes anything (Byte Buddy boxes); primitives must match; a reference may be declared as a super or sub type (dynamic typing). */
    private static boolean fits(Class<?> want, Class<?> have) {
        if (want == Object.class) return true;
        if (want.isPrimitive() || have.isPrimitive()) return want == have;
        return want.isAssignableFrom(have) || have.isAssignableFrom(want);
    }

    // fixtures for the rule itself: not annotated with @Patch, so applyPatches never weaves them
    static final class Good { @Patch.OnEnter public static void e(@Patch.Argument(0) double x) { } }
    static final class BadIndex { @Patch.OnEnter public static void e(@Patch.Argument(9) double x) { } }
    static final class BadType { @Patch.OnEnter public static void e(@Patch.Argument(0) String x) { } }
    static final class BadThis { @Patch.OnEnter public static void e(@Patch.This Object self) { } }

    private static void unboundSelfCheck() {
        Class<?> m = Math.class;   // static double abs(double) and friends
        if (unbound(Good.class, m, "abs") != null || unbound(BadIndex.class, m, "abs") == null || unbound(BadType.class, m, "sqrt") == null
            || unbound(BadThis.class, m, "abs") == null) throw new AssertionError("the unbound rule does not tell a good advice from a bad one");
    }
}
