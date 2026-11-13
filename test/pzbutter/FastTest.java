package pzbutter;

/** Plan 24 Stage C: body rewrites by FastTransform and the helpers they call. */
final class FastTest {
    private FastTest() {}

    static void run() throws Exception {
        ecsRootMatchesStock();
        ecsRewritesOnlyGetECSClass();
        ignoresOtherClasses();
        unknownShapeUntouched();
        profilerMemoPerThread();
        profilerRewritesOneCall();
        sleepMemoOncePerFrame();
        sleepRewriteKeepsShape();
        lightSwitchGetsOneField();
        lightSwitchCodec();
        lightSwitchRetransformKeepsField();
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
        String code = java.lang.classfile.ClassFile.of().parse(tr).methods().stream()
            .filter(m -> m.methodName().equalsString("getInstance")).findFirst().orElseThrow().code().orElseThrow().toDebugString();
        assert code.contains("pzbutter/ProfilerFast") && !code.contains("INVOKEVIRTUAL") : code;
        assert FastTransform.profiler(bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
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

    static class HasField { public transient long pzb$elec; }

    // a retransform must re-add the field the live class already has (the JVM rejects a schema change), and add none otherwise
    static void lightSwitchRetransformKeepsField() {
        assert FastTransform.addsSwitchField(null);
        assert FastTransform.addsSwitchField(HasField.class);
        assert !FastTransform.addsSwitchField(Object.class);
    }

    static byte[] bytes(String res) {
        try (var in = ClassLoader.getSystemResourceAsStream(res)) { return in.readAllBytes(); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }
}
