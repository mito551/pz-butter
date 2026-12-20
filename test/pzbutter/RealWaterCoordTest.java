package pzbutter;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * Tests for Real Water compatibility fixes:
 * - Conflict 1: glPopAttrib invalidates GlShadow, texParamCache, NoSync.state, and rewrites third-party mod classes.
 * - Conflict 2: RealWaterCoord adds ACC_SYNCHRONIZED to RwWorld.ashore/stand and RwDepth.small.
 * - Conflict 3: HordeBatch.immediate routes Real Water submerged/wet characters to DrawImmediate.
 * - ModCompat blind spot: detects Rewrites.ALL overlaps, pzbutter.horde overlaps, and jar-wide glPopAttrib calls.
 */
final class RealWaterCoordTest {
    private RealWaterCoordTest() {}

    /** Stub standing in for com.realwater.RwBody. */
    public static final class FakeRwBody {
        private static final ConcurrentHashMap<Object, float[]> lowered = new ConcurrentHashMap<>();
    }

    /** Stub standing in for com.realwater.RwWet. */
    public static final class FakeRwWet {
        private static final ConcurrentHashMap<Object, float[]> shown = new ConcurrentHashMap<>();
    }

    static void run() throws Exception {
        glPopInvalidatesAllCaches();
        glPopRewritesThirdPartyMod();
        realWaterSyncRewrite();
        hordeBatchRealWaterBypass();
        modCompatDetectsBlindSpots();
        System.out.println("[RealWaterCoordTest] ok");
    }

    private static void glPopInvalidatesAllCaches() {
        boolean glWas = GlCounts.guard.on, tcWas = GlShadow.tcGuard.on;
        Thread prevRender = PresentLog.renderThread;
        try {
            PresentLog.renderThread = Thread.currentThread();
            GlCounts.guard.on = true;
            GlShadow.tcGuard.on = true;
            GlShadow.resetForTest();
            GlShadow.tcClearAll();
            NoSync.resetForTest();
            NoSync.guard.on = true;
            NoSync.stateGuard.on = true;

            // Feed all three shadowed GL caches
            GlShadow.viewport(0, 0, 320, 320);
            GlShadow.activeTexture(0x84C0 + 15);
            GlShadow.tcActive(0x84C0 + 15);
            GlShadow.tcBind(0x0DE1, 42);
            assert !GlShadow.onParam(0x0DE1, 0x2801, 0x2601) : "first param sends";
            assert GlShadow.onParam(0x0DE1, 0x2801, 0x2601) : "same param hits cache";
            NoSync.onViewport(0, 0, 320, 320);
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 9);
            assert NoSync.state.viewportKnown && NoSync.state.draw == 9;

            // Simulate glPopAttrib() -> GlPops.after()
            GlPops.after();
            assert !GlShadow.viewport(new int[4]) : "GlShadow viewport invalidated";
            assert GlShadow.activeTexture() == GlShadow.UNKNOWN : "GlShadow activeTexture invalidated";
            assert GlShadow.tcUnit == GlShadow.UNKNOWN : "texParamCache active unit invalidated";
            assert !GlShadow.onParam(0x0DE1, 0x2801, 0x2601) : "texParamCache misses after pop";
            assert !NoSync.state.viewportKnown && NoSync.state.draw == NoSync.StateRecord.UNKNOWN && NoSync.state.read == NoSync.StateRecord.UNKNOWN
                : "NoSync.state invalidated";

            // Post-pop bind without glActiveTexture must not pollute unit 15
            GlShadow.tcBind(0x0DE1, 77);
            assert !GlShadow.onParam(0x0DE1, 0x2801, 0x2601) : "records on unknown unit";
            assert GlShadow.onParam(0x0DE1, 0x2801, 0x2601) : "hits on unknown unit";
            GlShadow.tcActive(0x84C0 + 15);
            assert !GlShadow.onParam(0x0DE1, 0x2801, 0x2601) : "unit 15 was not polluted";
        } finally {
            GlCounts.guard.on = glWas;
            GlShadow.tcGuard.on = tcWas;
            GlShadow.resetForTest();
            GlShadow.tcClearAll();
            GlShadow.tcUnit = 33984;
            NoSync.resetForTest();
            PresentLog.renderThread = prevRender;
        }
    }

    private static void glPopRewritesThirdPartyMod() throws Exception {
        byte[] popMod = buildClassCallingPop("com/realwater/FakeLake", "glPopAttrib");
        byte[] clientPopMod = buildClassCallingPop("com/realwater/FakeSpray", "glPopClientAttrib");
        byte[] plainMod = buildPlainClass("com/realwater/FakePlain");
        assert GlPops.callsPop(popMod) && GlPops.callsPop(clientPopMod) && !GlPops.callsPop(plainMod);
        assert GlPops.modClass("com/realwater/RwLake") && !GlPops.modClass("zombie/core/Core") && !GlPops.modClass("pzbutter/GlPops");

        GlPops transformer = new GlPopsInstance().make();
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = transformer.transform(null, cl, "com/realwater/FakeLake", null, null, popMod);
        assert out != null && !GlPops.callsPop(out) && FastTransform.verifyError(out, cl) == null : "mod class rewritten and verified";
        assert transformer.transform(null, cl, "com/realwater/FakePlain", null, null, plainMod) == null : "no pop -> null";
        assert transformer.transform(null, cl, "zombie/core/Core", null, null, popMod) == null : "game classes skipped by mod transformer";
        assert transformer.transform(null, cl, "com/realwater/FakeLake", Object.class, null, popMod) == null : "retransform skipped";
    }

    /** Instantiates GlPops via reflection (private constructor) to test its ClassFileTransformer directly. */
    private static final class GlPopsInstance {
        GlPops make() throws Exception {
            var c = GlPops.class.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        }
    }

    private static void realWaterSyncRewrite() {
        byte[] rwWorld = ClassFile.of().build(ClassDesc.of("com.realwater.RwWorld"), cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            cb.withMethodBody("ashore", MethodTypeDesc.ofDescriptor("(Lzombie/characters/IsoZombie;)V"), ClassFile.ACC_STATIC, c -> c.return_());
            cb.withMethodBody("stand", MethodTypeDesc.ofDescriptor("(F)V"), ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC, c -> c.return_());
            cb.withMethodBody("other", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_STATIC, c -> c.return_());
        });
        byte[] rwDepth = ClassFile.of().build(ClassDesc.of("com.realwater.RwDepth"), cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            cb.withMethodBody("small", MethodTypeDesc.ofDescriptor("(Lzombie/iso/IsoCell;II)Z"), ClassFile.ACC_STATIC, c -> c.iconst_0().ireturn());
            cb.withMethodBody("water", MethodTypeDesc.of(ConstantDescs.CD_boolean), ClassFile.ACC_STATIC, c -> c.iconst_0().ireturn());
        });

        RealWaterCoord t = new RealWaterCoord();
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] outWorld = t.transform(null, cl, RealWaterCoord.RW_WORLD, null, null, rwWorld);
        assert outWorld != null && FastTransform.verifyError(outWorld, cl) == null : "RwWorld verifies";
        assert isSync(outWorld, "ashore") && isSync(outWorld, "stand") && !isSync(outWorld, "other") : "only ashore/stand synchronized";

        byte[] outDepth = t.transform(null, cl, RealWaterCoord.RW_DEPTH, null, null, rwDepth);
        assert outDepth != null && FastTransform.verifyError(outDepth, cl) == null : "RwDepth verifies";
        assert isSync(outDepth, "small") && !isSync(outDepth, "water") : "only small synchronized";

        assert t.transform(null, cl, RealWaterCoord.RW_WORLD, Object.class, null, rwWorld) == null : "retransform skipped";
        assert t.transform(null, cl, "com/realwater/Other", null, null, rwWorld) == null : "unrelated class skipped";
    }

    private static boolean isSync(byte[] bytes, String method) {
        ClassModel m = ClassFile.of().parse(bytes);
        for (MethodModel mm : m.methods())
            if (mm.methodName().equalsString(method)) return (mm.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0;
        throw new AssertionError("missing method " + method);
    }

    private static void hordeBatchRealWaterBypass() {
        boolean wasOn = HordeBatch.on;
        var prevDraw = HordeBatch.drawImmediate;
        var prevChar = RealWaterCoord.characterOf;
        try {
            int[] drew = {0};
            HordeBatch.drawImmediate = (s, d) -> drew[0]++;
            HordeBatch.on = true;
            HordeBatch.flushed();
            HordeBatch.OPEN.render();
            assert HordeBatch.windowOpen;

            // Absent Real Water: normal queueing
            RealWaterCoord.use("no.such.RwBody", "no.such.RwWet");
            Object slot1 = new Object(), slot2 = new Object(), chrWet = new Object(), chrDry = new Object();
            assert !RealWaterCoord.immediate(slot1);
            assert !HordeBatch.immediate(slot1, new Object()) && drew[0] == 0 : "absent -> queued";

            // Present Real Water: only lowered slots or wet characters bypass to DrawImmediate
            FakeRwBody.lowered.clear();
            FakeRwWet.shown.clear();
            RealWaterCoord.use(FakeRwBody.class.getName(), FakeRwWet.class.getName());
            RealWaterCoord.characterOf = s -> s == slot2 ? chrWet : chrDry;

            assert !HordeBatch.immediate(slot1, new Object()) && drew[0] == 0 : "dry non-lowered -> queued";

            FakeRwBody.lowered.put(slot1, new float[] {0.5f, 0f, 0f});
            assert RealWaterCoord.immediate(slot1);
            assert HordeBatch.immediate(slot1, new Object()) && drew[0] == 1 : "lowered slot -> DrawImmediate";
            FakeRwBody.lowered.clear();

            FakeRwWet.shown.put(chrWet, new float[8]);
            assert RealWaterCoord.immediate(slot2);
            assert HordeBatch.immediate(slot2, new Object()) && drew[0] == 2 : "wet character -> DrawImmediate";
            assert !HordeBatch.immediate(slot1, new Object()) && drew[0] == 2 : "dry character -> queued";

            // Real Water present but field layout changed: fail-safe to DrawImmediate
            RealWaterCoord.use(String.class.getName(), String.class.getName());
            assert RealWaterCoord.immediate(slot1);
            assert HordeBatch.immediate(slot1, new Object()) && drew[0] == 3 : "unknown version -> fail-safe DrawImmediate";
        } finally {
            FakeRwBody.lowered.clear();
            FakeRwWet.shown.clear();
            RealWaterCoord.use("com.realwater.RwBody", "com.realwater.RwWet");
            RealWaterCoord.characterOf = prevChar;
            HordeBatch.drawImmediate = prevDraw;
            HordeBatch.on = wasOn;
            HordeBatch.flushed();
        }
    }

    private static void modCompatDetectsBlindSpots() throws IOException {
        // 1. Rewrites.ALL overlap detection (both replacing and observing)
        List<ModCompat.Target> theirs = List.of(
            new ModCompat.Target("zombie.iso.IsoGridSquare", "testCollideAdjacent", true, "RealWater.jar"),
            new ModCompat.Target("zombie.iso.IsoWorld", "update", false, "RealWater.jar"),
            new ModCompat.Target("com.example.NoSuchClass", "foo", true, "RealWater.jar"));
        List<String[]> rw = ModCompat.rewriteConflicts(Rewrites.ALL, theirs);
        assert rw.size() == 2 : "expected 2 rewrite overlaps, got " + rw.size();
        List<String> lines = new ArrayList<>();
        ModCompat.reportRewrites("report", Rewrites.ALL, theirs, lines::add);
        assert lines.size() == 2 && lines.get(0).contains("IsoGridSquare.testCollideAdjacent (replaces on class rewritten by PZ Butter)")
            && lines.get(1).contains("IsoWorld.update (observes on class rewritten by PZ Butter)") : lines;
        lines.clear();
        ModCompat.reportRewrites("off", Rewrites.ALL, theirs, lines::add);
        assert lines.isEmpty() : "off emits nothing";

        // 2. pzbutter.horde @Patch overlap detection
        assert ModCompat.ours().stream().anyMatch(t -> t.where().startsWith("HordeRenderPatches.")) : "horde holders are among ours";
        List<ModCompat.Target> hordeHit = List.of(new ModCompat.Target("zombie.iso.fboRenderChunk.FBORenderShadows", "addShadow", false, "RealWater.jar"));
        lines.clear();
        ModCompat.apply("report", ModCompat.ours(), hordeHit, lines::add);
        assert lines.size() == 1 && lines.get(0).contains("HordeRenderPatches.AddShadow") : lines;

        // 3. Jar-wide glPopAttrib scan (including non-@Patch helper classes)
        Path jar = SelfTest.tmp("rw-scan-test.jar").toPath();
        byte[] helper = buildClassCallingPop("com/realwater/RwLake", "glPopAttrib");
        byte[] plain = buildPlainClass("com/realwater/RwUtil");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("com/realwater/RwLake.class")); out.write(helper); out.closeEntry();
            out.putNextEntry(new JarEntry("com/realwater/RwUtil.class")); out.write(plain); out.closeEntry();
        }
        ModCompat.JarScan scan = ModCompat.scanJarAll(jar);
        assert scan.targets().isEmpty() && scan.glPopClasses().equals(List.of("com.realwater.RwLake")) : scan;
        lines.clear();
        ModCompat.reportGlPops("report", Map.of("RealWater.jar", scan.glPopClasses()), lines::add);
        assert lines.size() == 1 && lines.get(0).contains("RealWater.jar calls glPopAttrib/glPopClientAttrib in com.realwater.RwLake") : lines;
    }

    private static byte[] buildClassCallingPop(String internalName, String popMethod) {
        return ClassFile.of().build(ClassDesc.ofInternalName(internalName), cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC);
            cb.withMethodBody("draw", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.invokestatic(ClassDesc.of("org.lwjgl.opengl.GL11"), popMethod, MethodTypeDesc.of(ConstantDescs.CD_void)).return_());
        });
    }

    private static byte[] buildPlainClass(String internalName) {
        return ClassFile.of().build(ClassDesc.ofInternalName(internalName), cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC);
            cb.withMethodBody("noop", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.return_());
        });
    }
}
