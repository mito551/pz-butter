package pzbutter;

/** Plan 24 Stage C: body rewrites by FastTransform and the helpers they call. */
public final class FastTest {
    private FastTest() {}

    static void run() throws Exception {
        ecsRootMatchesStock();
        ecsRewritesOnlyGetECSClass();
        ignoresOtherClasses();
        unknownShapeUntouched();
        profilerMemoPerThread();
        profilerRewritesOneCall();
        profilerValidThreadCached();
        uiElementUpdateRewritesCleanly();
        sleepMemoOncePerFrame();
        sleepRewriteKeepsShape();
        lightSwitchGetsOneField();
        lightSwitchCodec();
        installRegistrarAndPreloadLog();
        puddleChunkMatchesStock();
        puddleSquareMatchesStock();
        puddleRewritesTwoCalls();
        puddleIgnoresOtherClasses();
        puddleUnknownShapeUntouched();
        puddleLabelBetweenUntouched();
        puddleOtherShapeUntouched();
    }

    static class Mid extends zombie.characters.ecs.ECSComponent {}
    static class Deep extends Mid {}

    static void ecsRootMatchesStock() {
        Class<?>[] in = { zombie.characters.component.FrameKeeperComponent.class, zombie.characters.ecs.ECSComponent.class, null, Deep.class };
        for (Class<?> c : in) {
            @SuppressWarnings({"unchecked", "rawtypes"})
            Class<?> stock = zombie.characters.ecs.ECSComponent.getECSClass((Class) c);
            assert EcsFast.root(c) == stock : c;
            assert EcsFast.root(c) == stock : c;   // second call: from the memo
        }
    }

    static void ecsRewritesOnlyGetECSClass() {
        byte[] orig = bytes("zombie/characters/ecs/ECSComponent.class");
        byte[] tr = FastTransform.ecs(orig, ClassLoader.getSystemClassLoader());
        assert tr != null;
        var a = java.lang.classfile.ClassFile.of().parse(orig); var b = java.lang.classfile.ClassFile.of().parse(tr);
        assert a.methods().size() == b.methods().size() && a.fields().size() == b.fields().size();
        String code = b.methods().stream().filter(m -> m.methodName().equalsString("getECSClass") && m.methodType().equalsString("(Ljava/lang/Class;)Ljava/lang/Class;"))
            .findFirst().orElseThrow().code().orElseThrow().toDebugString();
        assert code.contains("EcsFast") && !code.contains("getSuperclass") : code;
    }

    static void ignoresOtherClasses() {
        assert FastTransform.ecs(bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void unknownShapeUntouched() {   // the right package but another class: the name check leaves it alone
        assert FastTransform.ecs(bytes("zombie/characters/ecs/ECSEntity.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void profilerMemoPerThread() throws Exception {
        ProfilerFast.resetForTest();
        ThreadLocal<Object> tl = ThreadLocal.withInitial(Object::new);
        Object[] seen = new Object[3];
        Thread main = new Thread(() -> { seen[0] = ProfilerFast.get(tl); seen[1] = ProfilerFast.get(tl); tl.set(new Object()); seen[2] = ProfilerFast.get(tl); }, "MainThread");
        main.start(); main.join();
        assert seen[0] != null && seen[0] == seen[1] && seen[2] == seen[0];   // remembered: a later set() is not seen (the game never sets it)
        assert ProfilerFast.get(tl) != seen[0];                                 // another thread gets its own
        ProfilerFast.resetForTest();
    }

    static void profilerRewritesOneCall() {
        byte[] tr = FastTransform.profiler(bytes("zombie/GameProfiler.class"), ClassLoader.getSystemClassLoader());
        assert tr != null;
        var m = java.lang.classfile.ClassFile.of().parse(tr);
        String code = m.methods().stream()
            .filter(x -> x.methodName().equalsString("getInstance")).findFirst().orElseThrow().code().orElseThrow().toDebugString();
        assert code.contains("pzbutter/ProfilerFast") && !code.contains("INVOKEVIRTUAL") : code;
        String validCode = m.methods().stream()
            .filter(x -> x.methodName().equalsString("isValidThread")).findFirst().orElseThrow().code().orElseThrow().toDebugString();
        assert validCode.contains("pzbutter/ProfilerFast") && validCode.contains("isValidThread") : validCode;
        assert FastTransform.profiler(bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void profilerValidThreadCached() throws Exception {
        ProfilerFast.resetForTest();
        var names = new java.util.ArrayList<>(java.util.List.of("MainThread", "RenderThread"));
        boolean[] res = new boolean[3];
        Thread a = new Thread(() -> { res[0] = ProfilerFast.isValidThread(names); res[1] = ProfilerFast.isValidThread(names); }, "MainThread");
        Thread b = new Thread(() -> { res[2] = ProfilerFast.isValidThread(names); }, "OtherThread");
        a.start(); a.join(); b.start(); b.join();
        assert res[0] && res[1] && !res[2] : java.util.Arrays.toString(res);
        ProfilerFast.resetForTest();
    }

    static void uiElementUpdateRewritesCleanly() {
        byte[] orig = bytes("zombie/ui/UIElement.class");
        byte[] tr = FastTransform.uiElementUpdate(orig, ClassLoader.getSystemClassLoader());
        assert tr != null : "UIElement.update() should rewrite";
        assert FastTransform.verifyError(tr, ClassLoader.getSystemClassLoader()) == null : "rewritten UIElement verifies";
        assert FastTransform.uiElementUpdate(tr, ClassLoader.getSystemClassLoader()) == null : "already-guarded UIElement is skipped";
        assert FastTransform.uiElementUpdate(bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void sleepMemoOncePerFrame() {
        boolean onWas = FrameClock.on; long noWas = FrameClock.frameNo;
        FrameClock.on = true; FrameClock.frameNo = 500;
        assert SleepMemo.cached() == -1;
        SleepMemo.store(true);
        assert SleepMemo.cached() == 1;
        FrameClock.frameNo = 501;
        assert SleepMemo.cached() == -1;          // a new frame asks again
        SleepMemo.store(false);
        assert SleepMemo.cached() == 0;
        FrameClock.on = false;
        assert SleepMemo.cached() == -1;          // no frame clock: always stock
        FrameClock.on = onWas; FrameClock.frameNo = noWas;
    }

    static void sleepRewriteKeepsShape() {
        byte[] orig = bytes("zombie/characters/IsoPlayer.class");
        byte[] tr = FastTransform.sleep(orig, ClassLoader.getSystemClassLoader());
        assert tr != null;
        var a = java.lang.classfile.ClassFile.of().parse(orig); var b = java.lang.classfile.ClassFile.of().parse(tr);
        assert a.methods().size() == b.methods().size() && a.fields().size() == b.fields().size();
        String code = b.methods().stream().filter(m -> m.methodName().equalsString("allPlayersAsleep")).findFirst().orElseThrow().code().orElseThrow().toDebugString();
        assert code.contains("SleepMemo") && code.contains("cached") && code.contains("store") : code;
    }

    static void lightSwitchGetsOneField() {
        byte[] orig = bytes("zombie/iso/objects/IsoLightSwitch.class");
        byte[] tr = FastTransform.lightSwitch(orig, ClassLoader.getSystemClassLoader());
        assert tr != null;
        var a = java.lang.classfile.ClassFile.of().parse(orig); var b = java.lang.classfile.ClassFile.of().parse(tr);
        assert b.fields().size() == a.fields().size() + 1 && a.methods().size() == b.methods().size();
        assert b.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$elec") && f.fieldType().equalsString("J"));
        assert FastTransform.lightSwitch(tr, ClassLoader.getSystemClassLoader()) == null;   // already has the field
        assert FastTransform.lightSwitch(bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void lightSwitchCodec() {
        assert LightChecks.decodeAnswer(LightChecks.encode(100, true)) && !LightChecks.decodeAnswer(LightChecks.encode(100, false));
        assert LightChecks.decodeFrame(LightChecks.encode(100, true)) == 100 && LightChecks.encode(0, false) != 0;
    }

    static void installRegistrarAndPreloadLog() throws Exception {
        // 1. Null Registrar must never throw (replaces the 3 unguarded inst.addTransformer NPEs in Preload).
        SelfTest.load("enabled=true\nwake=true\ntexCompress=true\n");
        Runnable noop = FastTransform.install((FastTransform.Registrar) null, java.util.Set.of());
        noop.run();

        // 2. Fake Registrar: registers exactly one ClassFileTransformer, rejects already-loaded addsFields targets,
        //    and retransforms already-loaded body-only targets through one seam.
        SelfTest.load("enabled=true\nwake=true\nlightSwitchCheckMs=50\n");
        java.util.List<java.lang.instrument.ClassFileTransformer> added = new java.util.ArrayList<>();
        java.util.List<Class<?>> retransformed = new java.util.ArrayList<>();
        FastTransform.Registrar reg = new FastTransform.Registrar() {
            @Override public void addTransformer(java.lang.instrument.ClassFileTransformer t, boolean canRetransform) {
                assert canRetransform : "single premain transformer must be retransform-capable";
                added.add(t);
            }
            @Override public Class<?>[] allLoadedClasses() { return new Class<?>[] { zombie.iso.WorldStreamer.class }; }
            @Override public void retransform(Class<?> c) { retransformed.add(c); }
        };
        java.util.Set<String> loaded = java.util.Set.of("zombie.iso.objects.IsoLightSwitch", "zombie.iso.WorldStreamer");
        Runnable finish = FastTransform.install(reg, loaded);
        assert added.size() == 1 : "all single-class rewrites share one transformer: " + added.size();
        finish.run();
        assert !FastTransform.active("lightSwitchCheckMs")
            && FastTransform.reason("lightSwitchCheckMs").contains("loaded before premain")
            : FastTransform.reason("lightSwitchCheckMs");
        assert retransformed.contains(zombie.iso.WorldStreamer.class) : retransformed;

        // 3. Single LogSink handle in Preload.note preserves every line (no TRUNCATE_EXISTING between writes).
        java.io.File logFile = SelfTest.tmp("preload-single.log");
        logFile.delete();
        try (LogSink sink = new LogSink(logFile, 1 << 20)) {
            Preload.note(sink, "first premain line");
            Preload.note(sink, "second premain line");
            Preload.note(sink, "third premain line");
        }
        String text = java.nio.file.Files.readString(logFile.toPath());
        assert text.contains("first premain line") && text.contains("second premain line") && text.contains("third premain line") : text;
        SelfTest.load("enabled=true\n");
    }

    // Plan 27 Task 1: the same floats as the game's own helper
    static void puddleChunkMatchesStock() {
        java.util.SplittableRandom r = new java.util.SplittableRandom(27);
        for (int i = 0; i < 20_000; i++) {
            int a = r.nextInt(-3000, 3000), b = r.nextInt(-3000, 3000);
            int c = i % 2 == 0 ? a + r.nextInt(-30, 31) : r.nextInt(-3000, 3000), d = i % 2 == 0 ? b + r.nextInt(-30, 31) : r.nextInt(-3000, 3000);
            int level = r.nextInt(-32, 32);
            float stock = zombie.iso.IsoDepthHelper.getChunkDepthData(a, b, c, d, level).depthStart;
            assert Float.floatToRawIntBits(PuddleDepth.chunk(a, b, c, d, level)) == Float.floatToRawIntBits(stock) : a + " " + b + " " + c + " " + d + " " + level;
        }
        assert PuddleDepth.chunk(10, 20, 11, 19, 0) == 0.23093668f;
    }

    static void puddleSquareMatchesStock() {
        java.util.SplittableRandom r = new java.util.SplittableRandom(2727);
        for (int i = 0; i < 20_000; i++) {
            int camX = r.nextInt(-24000, 24000), camY = r.nextInt(-24000, 24000);
            float x = camX + (float) r.nextDouble(-120, 120), y = camY + (float) r.nextDouble(-120, 120);
            float z = i % 3 == 0 ? r.nextInt(-32, 32) : (float) r.nextDouble(-32, 32);
            float stock = zombie.iso.IsoDepthHelper.getSquareDepthData(camX, camY, x, y, z).depthStart;
            assert Float.floatToRawIntBits(PuddleDepth.square(camX, camY, x, y, z)) == Float.floatToRawIntBits(stock) : camX + " " + camY + " " + x + " " + y + " " + z;
        }
    }

    // Plan 27 Task 2
    static final String PUDDLE_RD = "zombie/iso/IsoPuddles$RenderData";

    static void puddleRewritesTwoCalls() {
        byte[] orig = bytes(PUDDLE_RD + ".class");
        byte[] tr = FastTransform.puddle(orig, ClassLoader.getSystemClassLoader());
        assert tr != null;
        var a = java.lang.classfile.ClassFile.of().parse(orig); var b = java.lang.classfile.ClassFile.of().parse(tr);
        assert a.methods().size() == b.methods().size() && a.fields().size() == b.fields().size();
        java.util.List<String> calls = invokes(b);
        assert calls.contains("pzbutter/PuddleDepth.square(IIFFF)F") && calls.contains("pzbutter/PuddleDepth.chunk(IIIII)F") : calls;
        assert calls.stream().noneMatch(x -> x.startsWith("zombie/iso/IsoDepthHelper.")) : calls;
        assert a.methods().size() == b.methods().size() && instructionCount(a) - instructionCount(b) == 2 : "two instructions fewer, nothing else";
    }

    /** The invokestatic calls addSquare makes, as owner.name+descriptor. */
    static java.util.List<String> invokes(java.lang.classfile.ClassModel m) {
        return m.methods().stream().filter(x -> x.methodName().equalsString("addSquare")).findFirst().orElseThrow()
            .code().orElseThrow().elementList().stream()
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction)
            .map(e -> { var i = (java.lang.classfile.instruction.InvokeInstruction) e; return i.owner().asInternalName() + "." + i.name().stringValue() + i.type().stringValue(); })
            .toList();
    }

    static long instructionCount(java.lang.classfile.ClassModel m) {
        return m.methods().stream().filter(x -> x.methodName().equalsString("addSquare")).findFirst().orElseThrow()
            .code().orElseThrow().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).count();
    }

    static void puddleIgnoresOtherClasses() {
        assert FastTransform.puddle(bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
        assert FastTransform.puddle(bytes("zombie/iso/IsoPuddles.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void puddleUnknownShapeUntouched() {   // already rewritten: the two calls are gone
        byte[] once = FastTransform.puddle(bytes(PUDDLE_RD + ".class"), ClassLoader.getSystemClassLoader());
        assert FastTransform.puddle(once, ClassLoader.getSystemClassLoader()) == null;
    }

    /** A Label inside the three bytes the rewrite deletes would take a branch target with it. */
    static void puddleLabelBetweenUntouched() {
        assert FastTransform.puddle(labelledPuddle(), ClassLoader.getSystemClassLoader()) == null
                : "a label in the deleted bytes refuses the rewrite";
    }

    /** The call not followed by a depthStart read is some other use of the helper: leave the class stock. */
    static void puddleOtherShapeUntouched() {
        var cf = java.lang.classfile.ClassFile.of();
        var puddle = java.lang.constant.ClassDesc.of("zombie.iso.IsoPuddles$RenderData");
        var helper = java.lang.constant.ClassDesc.of("zombie.iso.IsoDepthHelper");
        var results = java.lang.constant.ClassDesc.of("zombie.iso.IsoDepthHelper$Results");
        var geom = java.lang.constant.ClassDesc.of("zombie.iso.IsoPuddlesGeometry");
        var tiles = java.lang.constant.ClassDesc.of("zombie.tileDepth.TileSeamManager$Tiles");
        var i = java.lang.constant.ConstantDescs.CD_int;
        var f = java.lang.constant.ConstantDescs.CD_float;
        var sq = java.lang.constant.MethodTypeDesc.of(results, i, i, f, f, f);
        var ch = java.lang.constant.MethodTypeDesc.of(results, i, i, i, i, i);
        var body = java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void, i, geom, tiles);
        byte[] built = cf.build(puddle, cb -> cb.withMethod("addSquare", body, java.lang.classfile.ClassFile.ACC_PUBLIC,
            mb -> mb.withCode(cob -> {
                cob.iconst_0().iconst_0().fconst_0().fconst_0().fconst_0();
                cob.invokestatic(helper, "getSquareDepthData", sq);
                cob.pop();                          // the results are thrown away, not read for depthStart
                cob.iconst_0().iconst_0().iconst_0().iconst_0().iconst_0();
                cob.invokestatic(helper, "getChunkDepthData", ch);
                cob.pop();
                cob.return_();
            })));
        assert FastTransform.puddle(built, ClassLoader.getSystemClassLoader()) == null : "an unknown shape stays stock";
    }

    static byte[] labelledPuddle() {
        var cf = java.lang.classfile.ClassFile.of();
        var puddle = java.lang.constant.ClassDesc.of("zombie.iso.IsoPuddles$RenderData");
        var helper = java.lang.constant.ClassDesc.of("zombie.iso.IsoDepthHelper");
        var results = java.lang.constant.ClassDesc.of("zombie.iso.IsoDepthHelper$Results");
        var geom = java.lang.constant.ClassDesc.of("zombie.iso.IsoPuddlesGeometry");
        var tiles = java.lang.constant.ClassDesc.of("zombie.tileDepth.TileSeamManager$Tiles");
        var i = java.lang.constant.ConstantDescs.CD_int;
        var f = java.lang.constant.ConstantDescs.CD_float;
        var sq = java.lang.constant.MethodTypeDesc.of(results, i, i, f, f, f);
        var ch = java.lang.constant.MethodTypeDesc.of(results, i, i, i, i, i);
        var body = java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void, i, geom, tiles);
        return cf.build(puddle, cb -> cb.withMethod("addSquare", body, java.lang.classfile.ClassFile.ACC_PUBLIC,
            mb -> mb.withCode(cob -> {
                var tryStart = cob.newLabel();
                var tryEnd = cob.newLabel();
                var handler = cob.newLabel();
                cob.iconst_0().iconst_0().fconst_0().fconst_0().fconst_0();
                cob.invokestatic(helper, "getSquareDepthData", sq);
                // the writer keeps a label the exception table names, and this one sits exactly in the three bytes
                // the rewrite deletes: a try-region start is a place the rewrite must not swallow
                cob.exceptionCatch(tryStart, tryEnd, handler, java.lang.constant.ConstantDescs.CD_Throwable);
                cob.labelBinding(tryStart);
                cob.getfield(results, "depthStart", f);
                cob.pop();
                cob.labelBinding(tryEnd);
                cob.iconst_0().iconst_0().iconst_0().iconst_0().iconst_0();
                cob.invokestatic(helper, "getChunkDepthData", ch);
                cob.getfield(results, "depthStart", f);
                cob.pop();
                cob.return_();
                cob.labelBinding(handler);
                cob.pop();
                cob.return_();
            })));
    }

    public static byte[] bytes(String res) {
        try (var in = ClassLoader.getSystemResourceAsStream(res)) { return in.readAllBytes(); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }
}
