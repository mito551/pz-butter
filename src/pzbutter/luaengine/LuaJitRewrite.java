package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * luaJit (C-172) Task 1: the class rewrite (bodies only: KahluaThread and Prototype are defined before our transformer runs, so no member can be added to them). {@link #thread} adds
 * {@code LuaJit.at(thread, frame)} call right after the instruction that reloads the code array at each covered reload
 * site of luaMainloop (the interpreter switches frames there: after a Java call, a call, a tail call, a return).
 * Everything is found by shape, never by offset; a missing shape returns null and sets {@link #note}.
 */
final class LuaJitRewrite {
    private LuaJitRewrite() {}

    static final String PROTO = "se/krka/kahlua/vm/Prototype", THREAD = "se/krka/kahlua/vm/KahluaThread";
    static volatile String note = "";

    private static final ClassDesc OBJ = ConstantDescs.CD_Object, STR = ConstantDescs.CD_String, INT = ConstantDescs.CD_int,
        DBL = ClassDesc.of("java.lang.Double"), FRAME = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame"), VM = ClassDesc.of("se.krka.kahlua.vm.KahluaThread"),
        PROTO_D = ClassDesc.of("se.krka.kahlua.vm.Prototype"), AT = ClassDesc.of("pzbutter.LuaJit");

    /** The non-public helpers the inline case bodies call (R0, javap 42.22): name, descriptor without the receiver. */
    static final String[][] BRIDGED = {
        {"getMetaOp", "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;"},
        {"getCompMetaOp", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;"},
        {"getBinMetaOp", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;"},
        {"getRegisterOrConstant", "(Lse/krka/kahlua/vm/LuaCallFrame;ILse/krka/kahlua/vm/Prototype;)Ljava/lang/Object;"},
        {"primitiveMath", "(Ljava/lang/Double;Ljava/lang/Double;I)Ljava/lang/Double;"},
        {"setLocalVarToStack", "(Lse/krka/kahlua/vm/LuaCallFrame;I)V"},
    };

    /** The reload sites of luaMainloop: the loop prologue (a Lua function entered from Java), four inside the catch-all range, and one after the handler. Hooks go into all but the last. */
    static final int RELOAD_SITES = 6;

    static byte[] thread(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(THREAD)) return pzbutter.Miss.because("LuaJitRewrite.thread: !m.thisClass().asInternalName().equals(THREAD)");
        MethodModel loop = null;
        for (MethodModel x : m.methods()) if (x.methodName().equalsString("luaMainloop") && x.methodType().equalsString("()V") && x.code().isPresent()) loop = x;
        if (loop == null) { note = "not rewritten: no luaMainloop"; return pzbutter.Miss.because("LuaJitRewrite.thread: if (loop == null) { note = \"not rewritten: no luaMainloop\";"); }
        for (CodeElement e : loop.code().get())
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction iv && iv.owner().asInternalName().equals("pzbutter/LuaJit") && iv.name().equalsString("at")) return pzbutter.Miss.because("LuaJitRewrite.thread: e instanceof java.lang.classfile.instruction.InvokeInstruction iv && iv.owner().asInternal");   // already hooked
        int sites = reloadSites(loop.code().get());
        if (sites != RELOAD_SITES) { note = "not rewritten: " + sites + " code reload sites in luaMainloop, expected " + RELOAD_SITES; return pzbutter.Miss.because("LuaJitRewrite.thread: if (sites != RELOAD_SITES) { note = \"not rewritten: \" + sites + \" code reload sites in lua"); }
        for (String[] b : BRIDGED)
            if (m.methods().stream().noneMatch(x -> x.methodName().equalsString(b[0]) && x.methodType().equalsString(b[1]))) { note = "not rewritten: helper " + b[0] + " is missing"; return pzbutter.Miss.because("LuaJitRewrite.thread: if (m.methods().stream().noneMatch(x -> x.methodName().equalsString(b[0]) && x.methodType("); }

        MethodModel target = loop;
        CodeTransform hooks = new CodeTransform() {
            boolean afterCode;
            int site;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                cb.with(e);
                if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.owner().asInternalName().equals(PROTO) && f.name().equalsString("code")) { afterCode = true; return; }
                if (e instanceof StoreInstruction s && afterCode && s.slot() == 4 && s.typeKind() == TypeKind.REFERENCE) {
                    if (site <= RELOAD_SITES - 2)
                        cb.aload(0).aload(1).invokestatic(AT, "at", MethodTypeDesc.of(ConstantDescs.CD_void, VM, FRAME));
                    site++;
                }
                if (e instanceof Instruction) afterCode = false;
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof MethodModel mm && mm == target) { cb.transformMethod(mm, MethodTransform.transformingCode(hooks)); return; }
            cb.with(e);
        };
        byte[] out = ClassFile.of().transformClass(m, body);
        LuaJit.arm();
        note = "luaMainloop hooks at " + (RELOAD_SITES - 1) + " reload sites";
        return out;
    }

    /** How many times luaMainloop reloads the code array: getfield Prototype.code straight into astore 4. */
    static int reloadSites(CodeModel code) {
        int n = 0;
        boolean afterCode = false;
        for (CodeElement e : code) {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.owner().asInternalName().equals(PROTO) && f.name().equalsString("code")) { afterCode = true; continue; }
            if (e instanceof StoreInstruction s && afterCode && s.slot() == 4 && s.typeKind() == TypeKind.REFERENCE) n++;
            if (e instanceof Instruction) afterCode = false;
        }
        return n;
    }
}
