package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.TreeSet;

/**
 * Against the installed Viewpoint jar: every held rewrite switched on, in the game's order. The rewrites run as each class is first defined, ZombieBuddy
 * weaves its hooks over them, and the JVM links the result (a retransform makes it check every method).
 */
final class VpHeldRewritesJarTest {
    static final String[] IDS = {"telemetryGate", "skeletonNanos", "relativePathsFast", "traceLogGuard", "chunkWalkFast", "drawListFast", "namesInOrder", "floorPlansDirty", "lightsFast", "bloodFast", "entitiesFast", "meshesFast",
        "glProgramFast", "modelPassFast", "glStateShadow", "irisExprFast", "shaderGtaoFast", "shaderLightFast", "shaderLampShadowFast", "shaderCloudsFast"};

    public static void main(String[] args) throws Throwable {
        for (String id : IDS) System.setProperty("pzbutter.vp." + id, "true");   // before the first class of ours loads
        var settings = java.io.File.createTempFile("pzb-vp", ".properties");
        settings.deleteOnExit();
        java.nio.file.Files.writeString(settings.toPath(), "vpServerExtraFrames=true\nvpDriveAhead=true\nvpFarDrivePace=true\nvpBudgetHysteresis=true\n");   // options, off by default
        Settings.load(settings);   // the rest as by default: modViewpoint is on
        assert Settings.enabled && Settings.flag("modViewpoint") && Settings.flag("vpServerExtraFrames");
        var inst = net.bytebuddy.agent.ByteBuddyAgent.install();
        var instrumentation = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        instrumentation.setAccessible(true);
        instrumentation.set(null, inst);
        ClassLoader l = VpHeldRewritesJarTest.class.getClassLoader();
        var want = new TreeSet<String>();
        var rules = new TreeSet<String>();
        for (var r : Rewrites.ALL) if (r.cls().startsWith("viewpoint/")) { want.add(r.cls()); rules.add(r.key() + "|" + r.cls()); }
        assert want.size() >= 20 && GlPops.MORE && VpGlShadow.gate.on : want;
        inst.addTransformer(new FastTransform(), true);
        for (String c : want) Class.forName(c.replace('/', '.'), false, l);
        for (String r : rules) assert FastTransform.applied.contains(r) : r + " was left as it is: " + FastTransform.status;
        PrintStream out = System.out, err = System.err;
        var buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", l); }
        finally { System.setOut(out); System.setErr(err); }
        assert !buf.toString().contains("[!]") : buf;
        for (String c : want) inst.retransformClasses(Class.forName(c.replace('/', '.'), false, l));   // links: a VerifyError would come here
        System.out.println("VpHeldRewritesJarTest ok: " + want.size() + " classes");
    }
}
