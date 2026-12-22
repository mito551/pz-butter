package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.stream.IntStream;

import se.krka.kahlua.vm.LuaCallFrame;

/**
 * devLuaOpCensus (Plan 34 L-JIT step 1): counts the Lua instructions the interpreter runs, and the pairs a superinstruction
 * could fuse: the second ran right after the first and sits right after it in the same function.
 * ponytail: plain static counters; Lua on worker threads can lose a few counts, which does not change which pairs lead.
 */
public final class LuaOpCensus {
    private LuaOpCensus() {}

    private static final String[] OPS = ("MOVE LOADK LOADBOOL LOADNIL GETUPVAL GETGLOBAL GETTABLE SETGLOBAL SETUPVAL SETTABLE NEWTABLE "
        + "SELF ADD SUB MUL DIV MOD POW UNM NOT LEN CONCAT JMP EQ LT LE TEST TESTSET CALL TAILCALL RETURN FORLOOP FORPREP TFORLOOP "
        + "SETLIST CLOSE CLOSURE VARARG").split(" ");
    private static final int N = OPS.length;
    /** The report is also written every 2^26 instructions: a killed session still leaves one. */
    private static final long WRITE_EVERY = (1L << 26) - 1;

    private static final long[] SINGLE = new long[N], PAIR = new long[N * N];
    private static long total;
    private static Object lastFrame, lastClosure;
    private static int lastPc, lastOp;
    private static boolean hooked;

    /** Woven before the opcode switch of KahluaThread.luaMainloop; frame.pc already points past this instruction. */
    public static void op(int op, LuaCallFrame frame) {
        if (op < 0 || op >= N) return;
        SINGLE[op]++;
        int pc = frame.pc;
        Object closure = frame.closure;
        if (frame == lastFrame && closure == lastClosure && pc == lastPc + 1) PAIR[lastOp * N + op]++;
        lastFrame = frame; lastClosure = closure; lastPc = pc; lastOp = op;
        if ((++total & WRITE_EVERY) == 0) write();
    }

    static void reset() {
        Arrays.fill(SINGLE, 0); Arrays.fill(PAIR, 0);
        total = 0; lastFrame = lastClosure = null;
    }

    /** "NAME[ NAME]<tab>count<tab>percent of all instructions run", pairs first, most frequent first. */
    static String report() {
        long all = Math.max(1, total);
        StringBuilder sb = new StringBuilder("instructions\t").append(total).append('\n');
        rows(sb, PAIR, i -> OPS[i / N] + " " + OPS[i % N], all);
        rows(sb, SINGLE, i -> OPS[i], all);
        return sb.toString();
    }

    private static void rows(StringBuilder sb, long[] counts, java.util.function.IntFunction<String> name, long all) {
        IntStream.range(0, counts.length).filter(i -> counts[i] > 0).boxed().sorted((a, b) -> Long.compare(counts[b], counts[a]))
            .forEach(i -> sb.append(name.apply(i)).append('\t').append(counts[i]).append('\t')
                .append(String.format(java.util.Locale.ROOT, "%.2f%%", 100.0 * counts[i] / all)).append('\n'));
    }

    private static void write() {
        try { java.nio.file.Files.writeString(Dirs.out("luaops.txt").toPath(), report()); }
        catch (Throwable t) { Log.say("devLuaOpCensus: not written: " + t); }
    }

    private static synchronized void writeAtExit() {
        if (hooked) return;
        hooked = true;
        Threads.onExit(LuaOpCensus::write, "PZButter luaops");
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("se/krka/kahlua/vm/KahluaThread")) return pzbutter.Miss.because("LuaOpCensus.rewrite: !m.thisClass().asInternalName().equals(\"se/krka/kahlua/vm/KahluaThread\")");
        int[] sites = new int[1];
        CodeTransform ct = new CodeTransform() {
            int slot = -1, frameSlot = -1;   // frameSlot: the local the instruction fetch reads pc from
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof LoadInstruction l && l.typeKind() == java.lang.classfile.TypeKind.REFERENCE) slot = l.slot();
                else if (sites[0] == 0 && e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("pc")) frameSlot = slot;
                if (e instanceof TableSwitchInstruction t && t.highValue() - t.lowValue() == N - 1 && frameSlot >= 0) {
                    sites[0]++;
                    cb.dup().aload(frameSlot).invokestatic(ClassDesc.of("pzbutter.LuaOpCensus"), "op",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame")));
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("luaMainloop") && mm.methodType().equalsString("()V"), ct));
        if (sites[0] != 1) return pzbutter.Miss.because("LuaOpCensus.rewrite: sites[0] != 1");
        writeAtExit();
        return out;
    }
}
