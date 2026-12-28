package pzbutter;

/** corpseNoRagdoll: the class verifies, and canRagdoll looks at the corpse before anything else. */
final class CorpseRagdollTest {
    static void run() throws Exception {
        byte[] b = CorpseRagdoll.rewrite(FastTest.bytes(CorpseRagdoll.CHARACTER + ".class"), CorpseRagdollTest.class.getClassLoader());
        ZombieMemoTest.verified(b);
        var code = VpSteps.code(java.lang.classfile.ClassFile.of().parse(b), "canRagdoll");
        assert code.get(1) instanceof java.lang.classfile.instruction.FieldInstruction f && f.name().equalsString("diedBody") : code.get(1);
        // the corpse copies the pose in its constructor, before the character's field is set
        String[] order = java.lang.classfile.ClassFile.of().parse(b).methods().stream().filter(m -> m.methodName().equalsString("becomeCorpse")).findFirst().orElseThrow()
            .code().orElseThrow().elementStream().filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("<init>")
                || e instanceof java.lang.classfile.instruction.FieldInstruction p && p.opcode() == java.lang.classfile.Opcode.PUTFIELD)
            .map(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction ? "made" : "noted").toArray(String[]::new);
        assert java.util.Arrays.equals(order, new String[] {"made", "noted"}) : java.util.Arrays.toString(order);
    }
}
