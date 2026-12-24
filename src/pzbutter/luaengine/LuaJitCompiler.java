package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import se.krka.kahlua.vm.Prototype;

/**
 * luaJit (C-172): one Lua prototype to one JVM class (subroutine-threaded). Each inline instruction is one invokestatic of a
 * {@link LuaJitOps} method; jumps are JVM branches; every other instruction is an exit that stores its own index in the frame
 * and returns, so the game's interpreter runs it. HOT: the emitted code runs for every compiled instruction.
 */
// TODO: Variant rounds (V-038)
final class LuaJitCompiler {
    private LuaJitCompiler() {}

    static final int MAX_CODE = 7_900;
    private static final int SETLIST = 34, CLOSURE = 36, JMP = 22;
    private static final ClassDesc VM = ClassDesc.of("se.krka.kahlua.vm.KahluaThread"), FRAME = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame"),
        OPS = ClassDesc.of("pzbutter.LuaJitOps"), COMPILED = ClassDesc.of("pzbutter.LuaJitCompiled");

    /** Per opcode of this task: the LuaJitOps method's parameters after the frame/thread ("t" = thread first, then f, pc), and whether it returns a boolean. null = exit. */
    private record Spec(String name, boolean thread, String args, boolean bool) {}
    private static final Spec[] SPECS = new Spec[64];
    private static void spec(int op, String name, boolean thread, String args, boolean bool) { SPECS[op] = new Spec(name, thread, args, bool); }
    static {
        spec(0, "MOVE", false, "ab", false);       spec(1, "LOADK", false, "aX", false);       spec(2, "LOADBOOL", false, "abc", true);
        spec(3, "LOADNIL", false, "ab", false);    spec(4, "GETUPVAL", false, "ab", false);    spec(5, "GETGLOBAL", true, "aX", false);
        spec(7, "SETGLOBAL", true, "aX", false);   spec(8, "SETUPVAL", false, "ab", false);
        spec(6, "GETTABLE", true, "abc", false);   spec(9, "SETTABLE", true, "abc", false);    spec(10, "NEWTABLE", true, "a", false);
        spec(11, "SELF", true, "abc", false);      spec(20, "LEN", true, "ab", false);         spec(21, "CONCAT", true, "abc", false);
        spec(33, "TFORLOOP", true, "ac", true);    spec(34, "SETLIST", false, "abc", false);   spec(35, "CLOSE", false, "a", false);
        spec(36, "CLOSURE", false, "aX", false);   spec(37, "VARARG", false, "ab", false);
        spec(12, "ADD", true, "abc", false);       spec(13, "SUB", true, "abc", false);        spec(14, "MUL", true, "abc", false);
        spec(15, "DIV", true, "abc", false);       spec(16, "MOD", true, "abc", false);        spec(17, "POW", true, "abc", false);
        spec(18, "UNM", true, "ab", false);        spec(19, "NOT", false, "ab", false);
        spec(23, "EQ", true, "abc", true);         spec(24, "LT", true, "abc", true);          spec(25, "LE", true, "abc", true);
        spec(26, "TEST", false, "ac", true);       spec(27, "TESTSET", false, "abc", true);
        spec(28, "CALL", true, "abc", true);       spec(29, "TAILCALL", true, "ab", true);
        spec(32, "FORPREP", false, "a", false);    spec(31, "FORLOOP", false, "a", true);
    }

    private static int a(int w) { return (w >>> 6) & 255; }
    private static int b(int w) { return (w >>> 23) & 511; }
    private static int c(int w) { return (w >>> 14) & 511; }
    private static int bx(int w) { return w >>> 14; }
    private static int sbx(int w) { return (w >>> 14) - 131071; }

    /** Prepared metadata for compiling one Prototype (shared by LuaJitCompiler and LuaBundleCompiler). */
    record Prep(int[] code, boolean[] data, TreeSet<Integer> entries, int icSlots) {}

    static Prep prepare(Prototype p) {
        int[] code = p.code.clone();
        int n = code.length;
        boolean[] data = new boolean[n + 1];
        for (int i = 0; i < n; i++) {
            if (data[i]) continue;
            int w = code[i], op = w & 63;
            if (op == SETLIST && c(w) == 0 && i + 1 < n) data[i + 1] = true;
            if (op == CLOSURE) {
                int up = p.prototypes[bx(w)].numUpvalues;
                for (int j = 1; j <= up && i + j < n; j++) data[i + j] = true;
            }
        }
        TreeSet<Integer> entries = new TreeSet<>();
        entries.add(0);
        int icSites = 0;
        for (int i = 0; i < n; i++) {
            if (data[i]) continue;
            int op = code[i] & 63;
            if ((SPECS[op] == null && op != JMP) || op == 28 || op == 29) { entries.add(i + 1); entries.add(i + 2); }
            if (op == 28 || op == 33) icSites++;
        }
        entries.removeIf(e -> e >= n || data[e]);
        return new Prep(code, data, entries, icSites * 2);
    }

    /** Class bytes for the prototype, or null when the emitted run() is over MAX_CODE or the code is not what this compiler understands. */
    static byte[] compile(Prototype p, String internalName) {
        Prep prep = prepare(p);
        String key = key(p);
        final int icSlots = prep.icSlots();
        final ClassDesc self = ClassDesc.ofInternalName(internalName);
        byte[] bytes;
        try { bytes = ClassFile.of().build(self, cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
            cb.withInterfaceSymbols(COMPILED);
            cb.withField("KEY", ConstantDescs.CD_String, fb -> fb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL).with(ConstantValueAttribute.of(key)));
            if (icSlots > 0) cb.withField("ic", ConstantDescs.CD_Object.arrayType(), fb -> fb.withFlags(ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL));
            cb.withMethodBody("<init>", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC, c0 -> {
                c0.aload(0).invokespecial(ConstantDescs.CD_Object, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                if (icSlots > 0) c0.aload(0).loadConstant(icSlots).anewarray(ConstantDescs.CD_Object).putfield(self, "ic", ConstantDescs.CD_Object.arrayType());
                c0.return_();
            });
            cb.withMethodBody("run", MethodTypeDesc.of(ConstantDescs.CD_void, VM, FRAME), ClassFile.ACC_PUBLIC, c0 -> emitBody(c0, self, p, prep, 0));
        }); }
        catch (IllegalArgumentException e) {   // a function whose code does not fit a JVM method (64 KB) is declined like one over MAX_CODE, not counted as a failure
            if (e.getMessage() != null && e.getMessage().contains("Code length")) return null;
            throw e;
        }
        return codeLength(bytes) > MAX_CODE ? null : bytes;
    }

    private static int codeLength(byte[] cls) {
        for (var m : ClassFile.of().parse(cls).methods())
            if (m.methodName().equalsString("run") && m.code().isPresent()) return ((CodeAttribute) m.code().get()).codeLength();
        return Integer.MAX_VALUE;
    }

    /** Emits a single-method compiled function body; returns the next free IC slot offset. */
    static int emitBody(CodeBuilder cb, ClassDesc self, Prototype p, Prep prep, int icStart) {
        int[] code = prep.code();
        boolean[] data = prep.data();
        TreeSet<Integer> entries = prep.entries();
        int n = code.length;
        int callIdx = icStart;
        Label[] at = new Label[n + 1];
        for (int i = 0; i <= n; i++) at[i] = cb.newLabel();
        Label other = cb.newLabel();
        // run opens with a switch on f.pc over the entry labels; any other pc returns and the interpreter carries on
        cb.aload(2).getfield(FRAME, "pc", ConstantDescs.CD_int);
        List<SwitchCase> cases = new ArrayList<>();
        for (int e : entries) cases.add(SwitchCase.of(e, at[e]));
        cb.lookupswitch(other, cases);
        cb.labelBinding(other).return_();
        for (int i = 0; i < n; i++) {
            cb.labelBinding(at[i]);
            if (data[i]) continue;
            int w = code[i], op = w & 63;
            if (op == JMP) { jump(cb, i, i + 1 + sbx(w), at); continue; }
            Spec s = SPECS[op];
            if (s == null) { cb.aload(2).loadConstant(i).putfield(FRAME, "pc", ConstantDescs.CD_int).return_(); continue; }
            if (s.thread) cb.aload(1);
            cb.aload(2).loadConstant(i);
            StringBuilder desc = new StringBuilder("(");
            if (s.thread) desc.append("Lse/krka/kahlua/vm/KahluaThread;");
            desc.append("Lse/krka/kahlua/vm/LuaCallFrame;I");
            for (char k : s.args.toCharArray()) {
                cb.loadConstant(k == 'a' ? a(w) : k == 'b' ? b(w) : k == 'c' ? c(w) : bx(w));
                desc.append('I');
            }
            if (op == 28 || op == 33) {
                cb.aload(0).getfield(self, "ic", ConstantDescs.CD_Object.arrayType()).loadConstant(callIdx);
                callIdx += 2;
                desc.append("[Ljava/lang/Object;I");
            }
            desc.append(')').append(s.bool ? 'Z' : 'V');
            cb.invokestatic(OPS, s.name, MethodTypeDesc.ofDescriptor(desc.toString()));
            switch (op) {
                case 2 -> { cb.pop(); if (c(w) != 0) cb.goto_(at[i + 2]); }                       // LOADBOOL: skip when C != 0
                case 23, 24, 25, 26, 27, 33 -> cb.ifne(at[i + 2]);                                    // conditional: skip the next instruction
                case 28 -> {                                                                          // CALL: true = bail to interpreter at i
                    Label cont = cb.newLabel();
                    cb.ifeq(cont);
                    cb.aload(2).loadConstant(i).putfield(FRAME, "pc", ConstantDescs.CD_int).return_();
                    cb.labelBinding(cont);
                }
                case 29 -> {                                                                          // TAILCALL: true = self-tail-call jumped to 0; false = bail at i
                    Label bail = cb.newLabel();
                    cb.ifeq(bail);
                    jump(cb, i, 0, at);
                    cb.labelBinding(bail);
                    cb.aload(2).loadConstant(i).putfield(FRAME, "pc", ConstantDescs.CD_int).return_();
                }
                case 32 -> jump(cb, i, i + 1 + sbx(w), at);                                       // FORPREP
                case 31 -> { cb.ifeq(at[i + 1]); jump(cb, i, i + 1 + sbx(w), at); }              // FORLOOP: jump back
                case 36 -> cb.goto_(at[i + 1 + p.prototypes[bx(w)].numUpvalues]);                // CLOSURE: continue after its pseudo-words
                default -> { }
            }
        }
        cb.labelBinding(at[n]);
        cb.aload(2).loadConstant(n).putfield(FRAME, "pc", ConstantDescs.CD_int).return_();
        return callIdx;
    }

    /**
     * Emits one slice {@code [start, end)} of a method-split huge function (used by {@link LuaBundleCompiler}).
     * Returns {@code 1} (continue in dispatcher at {@code f.pc}) when control crosses out of {@code [start, end)},
     * or {@code 0} when the function exits to the interpreter at {@code f.pc}.
     */
    static int emitChunk(CodeBuilder cb, ClassDesc self, Prototype p, Prep prep, int start, int end, TreeSet<Integer> chunkEntries, int icStart) {
        int[] code = prep.code();
        boolean[] data = prep.data();
        int n = code.length;
        int callIdx = icStart;
        Label[] at = new Label[end - start + 1];
        for (int i = 0; i < at.length; i++) at[i] = cb.newLabel();
        Label other = cb.newLabel();
        cb.aload(2).getfield(FRAME, "pc", ConstantDescs.CD_int);
        List<SwitchCase> cases = new ArrayList<>();
        for (int e : chunkEntries) cases.add(SwitchCase.of(e, at[e - start]));
        cb.lookupswitch(other, cases);
        cb.labelBinding(other).iconst_0().ireturn();
        for (int i = start; i < end; i++) {
            cb.labelBinding(at[i - start]);
            if (data[i]) continue;
            int w = code[i], op = w & 63;
            if (op == JMP) { chunkJump(cb, i, i + 1 + sbx(w), start, end, at); continue; }
            Spec s = SPECS[op];
            if (s == null) { cb.aload(2).loadConstant(i).putfield(FRAME, "pc", ConstantDescs.CD_int).iconst_0().ireturn(); continue; }
            if (s.thread) cb.aload(1);
            cb.aload(2).loadConstant(i);
            StringBuilder desc = new StringBuilder("(");
            if (s.thread) desc.append("Lse/krka/kahlua/vm/KahluaThread;");
            desc.append("Lse/krka/kahlua/vm/LuaCallFrame;I");
            for (char k : s.args.toCharArray()) {
                cb.loadConstant(k == 'a' ? a(w) : k == 'b' ? b(w) : k == 'c' ? c(w) : bx(w));
                desc.append('I');
            }
            if (op == 28 || op == 33) {
                cb.aload(0).getfield(self, "ic", ConstantDescs.CD_Object.arrayType()).loadConstant(callIdx);
                callIdx += 2;
                desc.append("[Ljava/lang/Object;I");
            }
            desc.append(')').append(s.bool ? 'Z' : 'V');
            cb.invokestatic(OPS, s.name, MethodTypeDesc.ofDescriptor(desc.toString()));
            switch (op) {
                case 2 -> { cb.pop(); if (c(w) != 0) chunkJump(cb, i, i + 2, start, end, at); }
                case 23, 24, 25, 26, 27, 33 -> {
                    Label fall = cb.newLabel();
                    cb.ifeq(fall);
                    chunkJump(cb, i, i + 2, start, end, at);
                    cb.labelBinding(fall);
                }
                case 28 -> {
                    Label cont = cb.newLabel();
                    cb.ifeq(cont);
                    cb.aload(2).loadConstant(i).putfield(FRAME, "pc", ConstantDescs.CD_int).iconst_0().ireturn();
                    cb.labelBinding(cont);
                }
                case 29 -> {
                    Label bail = cb.newLabel();
                    cb.ifeq(bail);
                    chunkJump(cb, i, 0, start, end, at);
                    cb.labelBinding(bail);
                    cb.aload(2).loadConstant(i).putfield(FRAME, "pc", ConstantDescs.CD_int).iconst_0().ireturn();
                }
                case 32 -> chunkJump(cb, i, i + 1 + sbx(w), start, end, at);
                case 31 -> {
                    Label next = cb.newLabel();
                    cb.ifeq(next);
                    chunkJump(cb, i, i + 1 + sbx(w), start, end, at);
                    cb.labelBinding(next);
                }
                case 36 -> chunkJump(cb, i, i + 1 + p.prototypes[bx(w)].numUpvalues, start, end, at);
                default -> { }
            }
        }
        cb.labelBinding(at[end - start]);
        cb.aload(2).loadConstant(end).putfield(FRAME, "pc", ConstantDescs.CD_int);
        if (end >= n) cb.iconst_0().ireturn();
        else cb.iconst_1().ireturn();
        return callIdx;
    }

    private static void chunkJump(CodeBuilder cb, int from, int target, int start, int end, Label[] at) {
        if (target <= from) {
            Label go = cb.newLabel();
            cb.aload(1).getfield(VM, "reset", ConstantDescs.CD_boolean).ifeq(go);
            cb.aload(2).loadConstant(target).putfield(FRAME, "pc", ConstantDescs.CD_int).iconst_0().ireturn();
            cb.labelBinding(go);
        }
        if (target >= start && target < end) cb.goto_(at[target - start]);
        else cb.aload(2).loadConstant(target).putfield(FRAME, "pc", ConstantDescs.CD_int).iconst_1().ireturn();
    }

    /** goto the label of index target; at a backward jump first honour thread.reset (f.pc = target; return). */
    private static void jump(CodeBuilder cb, int from, int target, Label[] at) {
        if (target <= from) {
            Label go = cb.newLabel();
            cb.aload(1).getfield(VM, "reset", ConstantDescs.CD_boolean).ifeq(go);
            cb.aload(2).loadConstant(target).putfield(FRAME, "pc", ConstantDescs.CD_int).return_();
            cb.labelBinding(go);
        }
        cb.goto_(at[target]);
    }

    /** The cache key: a hash of the instruction words, constants and nested prototypes' shapes. */
    static String key(Prototype p) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(("np" + p.numParams + "|up" + p.numUpvalues + "|ms" + p.maxStacksize + "|va" + p.isVararg + "|").getBytes());
            for (int w : p.code) { md.update((byte) (w >>> 24)); md.update((byte) (w >>> 16)); md.update((byte) (w >>> 8)); md.update((byte) w); }
            for (Object k : p.constants) md.update(((k == null ? "nil" : k.getClass().getName() + ":" + k) + "|").getBytes());
            for (Prototype q : p.prototypes) md.update(("p" + q.code.length + ":" + q.numUpvalues + "|").getBytes());
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String className(String key) { return "pzbutter/LuaJitL" + key.substring(0, 16); }
}
