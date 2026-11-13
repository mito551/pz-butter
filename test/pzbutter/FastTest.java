package pzbutter;

/** Plan 24 Stage C: body rewrites by FastTransform and the helpers they call. */
final class FastTest {
    private FastTest() {}

    static void run() throws Exception {
        ecsRootMatchesStock();
        ecsRewritesOnlyGetECSClass();
        ignoresOtherClasses();
        unknownShapeUntouched();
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

    static byte[] bytes(String res) {
        try (var in = ClassLoader.getSystemResourceAsStream(res)) { return in.readAllBytes(); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }
}
