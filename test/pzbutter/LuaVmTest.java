package pzbutter;

final class LuaVmTest {
    static void run() {
        stringFastNoPoolUse();
    }

    private static java.util.List<String> calls(byte[] cls, String method) {
        var m = java.lang.classfile.ClassFile.of().parse(cls);
        return m.methods().stream().filter(x -> x.methodName().equalsString(method)).findFirst().orElseThrow().code().orElseThrow().elementList().stream()
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction || e instanceof java.lang.classfile.instruction.NewObjectInstruction)
            .map(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i ? i.owner().asInternalName() + "." + i.name().stringValue() : "new " + ((java.lang.classfile.instruction.NewObjectInstruction) e).className().asInternalName())
            .toList();
    }

    static void stringFastNoPoolUse() {
        byte[] orig = FastTest.bytes(LuaRewrites.ALLOCS + ".class");
        byte[] tr = LuaRewrites.stringFast(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr) : "fails the verifier";
        String pc = "se/krka/kahlua/stdlib/StringLib$StringPointer";
        assert calls(orig, "allocStringPointer").stream().anyMatch(c -> c.equals("zombie/popman/ObjectPool.alloc")) : "stock takes from the pool";
        var after = calls(tr, "allocStringPointer");
        assert after.equals(java.util.List.of("new " + pc, pc + ".<init>")) : "fresh object, no pool, no list: " + after;
        assert calls(tr, "allocMatchState").equals(calls(orig, "allocMatchState")) : "match states stay pooled";
        assert calls(tr, "release").equals(calls(orig, "release")) : "release untouched";
        assert LuaRewrites.stringFast(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }
}
