package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;

/** luaJit (C-172) Task 1: the Prototype fields, the KahluaThread bridges and the re-entry hooks. */
final class LuaJitTest {
    private LuaJitTest() {}

    static void run() throws Exception {
        rewritesApply();
        System.out.println("ok luaJit");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static void rewritesApply() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] proto = FastTest.bytes(LuaJitRewrite.PROTO + ".class");
        byte[] p = LuaJitRewrite.prototype(proto, l);
        check(p != null && FastTransform.verifyError(p, l) == null, "Prototype verifies with the fields");
        ClassModel pm = ClassFile.of().parse(p);
        check(pm.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$jit") && f.fieldType().equalsString("Ljava/lang/Object;")), "pzb$jit");
        check(pm.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$calls") && f.fieldType().equalsString("I")), "pzb$calls");
        check(LuaJitRewrite.prototype(p, l) == null, "a second pass over its own output changes nothing");

        byte[] stock = FastTest.bytes(LuaJitRewrite.THREAD + ".class");
        byte[] chain = LuaSuperOps.rewrite(LuaErrorThrottle.rewriteThread(LuaLoadGate.rewriteThread(stock, l), l), l);
        byte[] vm = LuaJitRewrite.thread(chain, l);
        check(vm != null, "thread rewrite: " + LuaJitRewrite.note);
        check(FastTransform.verifyError(vm, l) == null, "the interpreter verifies with the bridges and hooks: " + FastTransform.verifyError(vm, l));
        ClassModel vmm = ClassFile.of().parse(vm);
        for (String[] b : LuaJitRewrite.BRIDGED)
            check(vmm.methods().stream().anyMatch(x -> x.methodName().equalsString("pzb$" + b[0])), "bridge " + b[0]);
        int hooks = 0, size = 0;
        for (MethodModel x : vmm.methods()) {
            if (!x.methodName().equalsString("luaMainloop") || x.code().isEmpty()) continue;
            size = ((java.lang.classfile.attribute.CodeAttribute) x.code().get()).codeLength();
            for (var e : x.code().get())
                if (e instanceof InvokeInstruction ii && ii.owner().asInternalName().equals("pzbutter/LuaJit") && ii.name().equalsString("at")) hooks++;
        }
        check(hooks == LuaJitRewrite.RELOAD_SITES - 2, "one hook per covered reload site: " + hooks);
        check(size <= 7_900, "luaMainloop stays within the JIT size limit: " + size);
        System.out.println("luaJit: " + LuaJitRewrite.note + "; luaMainloop " + size + " bytes with the whole chain");
    }
}
