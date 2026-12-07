package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LocalVariable;
import java.lang.classfile.instruction.LocalVariableType;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * luaSuperOps (Plan 34 L-JIT step 2): the 14 most frequent adjacent instruction pairs of the Lua interpreter run as one step.
 * A fused pair at words i, i+1 changes only the low 6 bits of word i to 38 + k; word i+1 is never changed, so a jump to i+1 runs the
 * plain second instruction. The rewritten {@code KahluaThread.luaMainloop} gets one case per pair: the game's own body of the first
 * instruction (copied), the stock checks that sit between two instructions (reset, debug, luaLoadPrefilter's tracer, and for a head
 * that moves pc, pc unchanged), the stock fetch, and a jump to the game's own body of the second instruction. Anything unusual
 * leaves through the stock loop head, so errors, error lines and frame changes are the game's.
 */
public final class LuaSuperOps {
    private LuaSuperOps() {}

    static final Guard guard = new Guard("luaSuperOps", LuaSuperOps::unfuseAll);

    static final String THREAD = "se/krka/kahlua/vm/KahluaThread";
    /** HotSpot does not compile a method over 8,000 bytes; the whole chain stays under this. */
    static final int LIMIT = 7_900;
    static final int BASE = 38;

    static final String[] NAMES = {"GETTABLE_TEST", "TEST_JMP", "MOVE_MOVE", "EQ_JMP", "GETTABLE_GETTABLE", "GETTABLE_SELF", "MOVE_CALL",
        "GETTABLE_EQ", "SELF_CALL", "GETGLOBAL_GETTABLE", "SELF_MOVE", "SELF_TAILCALL", "GETTABLE_MOVE", "TFORLOOP_JMP"};
    /** The Kahlua opcodes: MOVE 0, GETGLOBAL 5, GETTABLE 6, SELF 11, JMP 22, EQ 23, TEST 26, CALL 28, TAILCALL 29, SETLIST 34, CLOSURE 36. */
    static final int[] FIRST_OP = {6, 26, 0, 23, 6, 6, 0, 6, 11, 5, 11, 11, 6, 33};
    static final int[] SECOND_OP = {26, 22, 0, 22, 6, 11, 28, 23, 28, 6, 0, 29, 0, 22};
    static final int N = NAMES.length;
    public static final int ALL = (1 << N) - 1;
    private static final int SETLIST = 34, CLOSURE = 36;

    /** [first * 64 + second] = row + 1, 0 for a pair that is not fused. */
    private static final byte[] PAIR = new byte[64 * 64];
    static {
        for (int k = 0; k < N; k++) PAIR[FIRST_OP[k] * 64 + SECOND_OP[k]] = (byte) (k + 1);
    }

    /** The instruction word a fused head stands for. */
    static int orig(int word) {
        int op = word & 63;
        return op < BASE ? word : (word & ~63) | FIRST_OP[op - BASE];
    }

    /** The opcode an interpreter step that starts with op stands for (op itself below 38). */
    public static int first(int op) { return op < BASE ? op : FIRST_OP[op - BASE]; }

    // ---- state ----

    /** The rows the rewritten interpreter holds a case for (the size limit can drop some). Set by {@link #rewrite}. */
    static volatile int emitted;
    static volatile String rewriteNote = "";
    /** The rows asked for by luaSuperOpsPairs, parsed once. */
    private static volatile int wanted = -1;
    private static volatile int state;   // 0 unknown, 1 on, 2 off
    private static final Map<Prototype, Boolean> FUSED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Object LOCK = new Object();
    static final long[] fusedPairs = new long[N];
    static long prototypes, dataSkipped, unfused;
    private static boolean summarised;
    static String selfCheckResult = "not run";

    /** Test hook: forget what a run left behind. */
    static void reset() {
        state = 0; wanted = -1; emitted = 0; summarised = false; selfCheckResult = "not run";
        Arrays.fill(fusedPairs, 0); prototypes = dataSkipped = unfused = 0;
        FUSED.clear();
    }

    static int mask(String text) {
        if (text == null || text.isBlank() || text.trim().equalsIgnoreCase("all")) return ALL;
        int m = 0;
        for (String part : text.split(",")) {
            String name = part.trim();
            if (name.isEmpty()) continue;
            int k = Arrays.asList(NAMES).indexOf(name.toUpperCase());
            if (k < 0) Log.say("luaSuperOpsPairs: unknown pair " + name + " ignored");
            else m |= 1 << k;
        }
        return m;
    }

    // ---- fuser ----

    // TODO: Variant rounds (V-024)
    /** Compiled code of a chunk, load time, on the loading thread: fuses the prototype and the ones inside it. Hooks never throw. */
    static void fuseTree(Prototype p) {
        if (p == null) return;
        int s = state;
        if (s == 0) s = ready();
        if (s != 1 || !guard.on) return;
        fuse(p, wanted & emitted);
    }

    /** First call: is the interpreter rewritten, is the census off, does the boot self-check agree. */
    private static int ready() {
        synchronized (LOCK) {
            if (state != 0) return state;
            int r = 1;
            if (!FastTransform.applied.contains("luaSuperOps|" + THREAD)) {
                Log.say("luaSuperOps off (interpreter not rewritten: " + FastTransform.status.get("luaSuperOps") + ")");
                r = 2;
            } else if (Settings.flag("devLuaOpCensus")) {
                Log.say("luaSuperOps off (devLuaOpCensus counts raw pairs)");
                r = 2;
            } else {
                wanted = mask(Settings.text("luaSuperOpsPairs"));
                if (!selfCheck(wanted & emitted)) r = 2;
            }
            state = r;
            if (r == 2) guard.off();
            return r;
        }
    }

    /** Fuses p and its inner prototypes with the rows in mask; a prototype already seen is left as it is. */
    public static void fuse(Prototype p, int mask) {
        if (p == null || p.code == null || FUSED.putIfAbsent(p, Boolean.TRUE) != null) return;
        prototypes++;
        int[] code = p.code;
        int n = code.length;
        boolean[] data = new boolean[n];
        for (int i = 0; i < n; i++) {
            int op = code[i] & 63;
            if (op == CLOSURE) {
                int up = p.prototypes != null && (code[i] >>> 14) < p.prototypes.length ? p.prototypes[code[i] >>> 14].numUpvalues : 0;
                for (int j = 1; j <= up && i + j < n; j++) data[i + j] = true;
            } else if (op == SETLIST && ((code[i] >>> 14) & 511) == 0 && i + 1 < n) data[i + 1] = true;
        }
        int[] c = code.clone();
        int heads = 0;
        for (int i = 0; i + 1 < n; ) {
            int a = code[i] & 63, b = code[i + 1] & 63;
            int k = a >= BASE || b >= BASE ? 0 : PAIR[a * 64 + b];
            if (k != 0 && (data[i] || data[i + 1])) { dataSkipped++; k = 0; }
            if (k == 0 || (mask & (1 << (k - 1))) == 0) { i++; continue; }
            c[i] = (c[i] & ~63) | (BASE + k - 1);
            fusedPairs[k - 1]++;
            heads++;
            i += 2;
        }
        boolean same = true;
        for (int j = 0; j < n; j++) if (orig(c[j]) != code[j]) { same = false; break; }
        if (!same) unfused++;
        else if (heads > 0) p.code = c;   // one store: the prototype is not reachable by another thread yet
        if (p.prototypes != null) for (Prototype q : p.prototypes) fuse(q, mask);
    }

    /** The trip action: every fused head goes back to its plain word, in place (a frame inside a fused step finishes it correctly). */
    static void unfuseAll() {
        Prototype[] all;
        synchronized (FUSED) { all = FUSED.keySet().toArray(new Prototype[0]); }
        for (Prototype p : all) {
            int[] c = p.code;
            if (c != null) for (int i = 0; i < c.length; i++) c[i] = orig(c[i]);
        }
    }

    // ---- the boot self-check ----

    private static final String[] CHECKS = {
        "local r = '' local t = {a = 1, n = false, b = {c = 2}} t.f = function(self, x) return x end t.b.f = t.f\n"
        + "if t.a then r = r .. '1' end if t.n then r = r .. '2' end if not t.a then r = r .. '3' end\n"
        + "local flag, nf = true, false if flag then r = r .. 'F' end if nf then r = r .. 'N' end\n"
        + "local x = 5 local c = t.b.c r = r .. c\n"
        + "r = r .. t.b:f(x) r = r .. t:f(6) r = r .. t:f(x)\n"
        + "local function g(o) return o:f(7) end r = r .. g(t)\n"
        + "t.g = function(self) return 8 end r = r .. t:g() local function g2(o) return o:g() end r = r .. g2(t)\n"
        + "local function h0() return 9 end r = r .. h0()\n"
        + "local p, q = x, x if p == q then r = r .. 'e' end if p == 6 then r = r .. 'z' end\n"
        + "if t.a == 1 then r = r .. 'g' end if t.a == 2 then r = r .. 'h' end\n"
        + "local u, w = t.a, x r = r .. u .. w\n"
        + "K = {k = 4} r = r .. K.k\n"
        + "local function iter(s, i) if i < 3 then return i + 1 end end for i in iter, nil, 0 do r = r .. i end\n"
        + "for i in iter, nil, 5 do r = r .. 'never' end\n"
        + "local f2 = function(...) return ... end local a1, a2 = f2(t.a, x) r = r .. a1 .. a2\n"
        + "return r",
        "local t = nil\nif t.x then return 1 end\nreturn 2",
        "local t = {a = {}}\nreturn t.a.b.c",
    };

    private static String run(Prototype p) {
        se.krka.kahlua.j2se.J2SEPlatform platform = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        se.krka.kahlua.vm.KahluaTable env = platform.newTable();
        se.krka.kahlua.vm.KahluaThread th = new se.krka.kahlua.vm.KahluaThread(platform, env);
        th.debugOwnerThread = Thread.currentThread();
        return Arrays.deepToString(th.pcall(new LuaClosure(p, env), new Object[0]));
    }

    private static Prototype compile(String src) throws java.io.IOException {
        java.io.Reader r = new java.io.StringReader(src);
        return org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, "selfcheck", "selfcheck");
    }

    /** Runs the check chunks unfused and fused with the rows in mask; they must agree to the character, errors and lines included. */
    static boolean selfCheck(int mask) {
        try {
            for (int i = 0; i < CHECKS.length; i++) {
                Prototype plain = compile(CHECKS[i]), fused = compile(CHECKS[i]);
                fuse(fused, mask);
                FUSED.remove(fused);   // the check copy is not part of the registry
                String a = run(plain), b = run(fused);
                if (!a.equals(b)) {
                    Log.say("luaSuperOps off: self-check " + i + " differs:\n  plain " + a + "\n  fused " + b);
                    selfCheckResult = "differs in check " + i;
                    return false;
                }
                if (i == 0 && a.contains("false")) { Log.say("luaSuperOps off: self-check chunk failed: " + a); selfCheckResult = "chunk failed"; return false; }
            }
            Arrays.fill(fusedPairs, 0); prototypes = dataSkipped = unfused = 0;   // the check's own counts are not the game's
            selfCheckResult = "ok";
            return true;
        } catch (Throwable t) {
            Log.say("luaSuperOps off: self-check threw " + t);
            selfCheckResult = "threw " + t;
            return false;
        }
    }

    /** One line, once, at world start. */
    public static void printSummaryOnce() {
        if (summarised || state != 1) return;
        summarised = true;
        try { summary(); } catch (Throwable t) { /* log line only */ }
    }

    private static void summary() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < N; k++) if (fusedPairs[k] > 0) sb.append(sb.length() == 0 ? "" : ", ").append(NAMES[k]).append(' ').append(fusedPairs[k]);
        long total = 0;
        for (long v : fusedPairs) total += v;
        Log.say("luaSuperOps: " + prototypes + " prototypes, " + total + " pairs fused (" + sb + "), " + dataSkipped + " data words skipped, "
            + unfused + " prototypes left unfused, self-check " + selfCheckResult + (rewriteNote.isEmpty() ? "" : "; " + rewriteNote));
    }

    // ---- the interpreter rewrite ----

    private static final ClassDesc FRAME = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame"), VM = ClassDesc.of("se.krka.kahlua.vm.KahluaThread"),
        CORE = ClassDesc.of("zombie.core.Core"), GATE = ClassDesc.of("pzbutter.LuaLoadGate");

    /** What the analysis found in the stock method. */
    private static final class Plan {
        List<CodeElement> els;
        int sw;                       // index of the opcode switch
        Label lcont;                  // the switch's default: the stock loop continue
        Label[] caseLabel = new Label[BASE];
        int frameSlot, opcodeSlot;    // callFrame; the local that holds op & 63
        List<CodeElement> fetch;      // the ten elements of the stock instruction fetch
        Map<Label, Integer> at = new HashMap<>();
        Head[] heads = new Head[BASE];   // by opcode, filled on demand
        boolean[] reads = new boolean[BASE];
        int ok;                       // rows whose head and second body are usable
        StringBuilder notes = new StringBuilder();
    }

    private static final class Head {
        int from, to;                 // elements [from, to): the body without its label and without the trailing goto Lcont
        boolean pcMoves, readsOpcode;
    }

    // TODO: Variant rounds (V-024)
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(THREAD)) return null;
        MethodModel mm = null;
        for (MethodModel x : m.methods()) if (x.methodName().equalsString("luaMainloop") && x.methodType().equalsString("()V")) mm = x;
        if (mm == null || mm.code().isEmpty()) return null;
        Plan plan = analyse(mm.code().get());
        if (plan == null) return null;
        guard.arm();   // the rewrite runs only when the key is on
        int mask = plan.ok;
        if (mask == 0) { rewriteNote = "no pair usable: " + plan.notes; return null; }
        // the size limit: EQ_JMP (the biggest copy) goes first, then the rows from the bottom of the table
        List<Integer> order = new ArrayList<>(List.of(3));
        for (int k = N - 1; k >= 0; k--) if (k != 3) order.add(k);
        for (int next = 0; ; ) {
            byte[] out = build(m, plan, mask, loader);
            int len = codeLength(out);
            if (len <= LIMIT) {
                emitted = mask;
                lastLength = len;
                rewriteNote = "luaMainloop " + len + " bytes, " + Integer.bitCount(mask) + " of " + N + " pairs" + (plan.notes.length() > 0 ? ", " + plan.notes : "");
                return out;
            }
            int drop = -1;
            while (next < order.size() && drop < 0) { int k = order.get(next++); if ((mask & (1 << k)) != 0) drop = k; }
            if (drop < 0) return null;
            plan.notes.append(plan.notes.length() > 0 ? ", " : "").append("dropped ").append(NAMES[drop]).append(" (size ").append(len).append(')');
            mask &= ~(1 << drop);
            if (mask == 0) return null;
        }
    }

    /** The size of the last rewritten luaMainloop (a test reads it). */
    static volatile int lastLength;

    private static int codeLength(byte[] cls) {
        for (MethodModel x : ClassFile.of().parse(cls).methods())
            if (x.methodName().equalsString("luaMainloop") && x.methodType().equalsString("()V") && x.code().isPresent()) return ((java.lang.classfile.attribute.CodeAttribute) x.code().get()).codeLength();
        return Integer.MAX_VALUE;
    }

    private static boolean isField(CodeElement e, Opcode op, String name) {
        return e instanceof FieldInstruction f && f.opcode() == op && f.name().equalsString(name) && f.owner().asInternalName().equals("se/krka/kahlua/vm/LuaCallFrame");
    }

    private static Plan no(String why) { rewriteNote = "not rewritten: " + why; return null; }

    private static Plan analyse(CodeModel code) {
        Plan p = new Plan();
        p.els = code.elementList();
        List<CodeElement> els = p.els;
        p.sw = -1;
        for (int i = 0; i < els.size(); i++) {
            if (els.get(i) instanceof TableSwitchInstruction t && t.lowValue() == 0 && t.highValue() == BASE - 1) {
                if (p.sw >= 0) return no("two 0..37 switches");
                p.sw = i;
                p.lcont = t.defaultTarget();
                for (SwitchCase c : t.cases()) p.caseLabel[c.caseValue()] = c.target();
            }
            if (els.get(i) instanceof LabelTarget l) p.at.put(l.label(), i);
        }
        if (p.sw < 0) return no("no 0..37 switch");
        for (Label l : p.caseLabel) if (l == null || !p.at.containsKey(l)) return no("a case label is not bound in the method");
        if (!p.at.containsKey(p.lcont)) return no("the default label is not bound");
        // the stock fetch: op = opcodes[callFrame.pc++]; opcode = op & 63
        List<Integer> ix = new ArrayList<>();
        for (int i = 0; i < els.size(); i++) if (els.get(i) instanceof Instruction) ix.add(i);
        int found = 0;
        for (int w = 0; w + 14 <= ix.size(); w++) {
            CodeElement[] a = new CodeElement[14];
            for (int j = 0; j < 14; j++) a[j] = els.get(ix.get(w + j));
            if (!(a[0] instanceof LoadInstruction l0 && l0.typeKind() == TypeKind.REFERENCE)) continue;
            if (!(a[1] instanceof LoadInstruction l1 && l1.typeKind() == TypeKind.REFERENCE)) continue;
            if (!(a[2] instanceof StackInstruction s2 && s2.opcode() == Opcode.DUP)) continue;
            if (!isField(a[3], Opcode.GETFIELD, "pc")) continue;
            if (!(a[4] instanceof StackInstruction s4 && s4.opcode() == Opcode.DUP_X1)) continue;
            if (!(a[5] instanceof ConstantInstruction c5 && c5.opcode() == Opcode.ICONST_1)) continue;
            if (!(a[6] instanceof OperatorInstruction o6 && o6.opcode() == Opcode.IADD)) continue;
            if (!isField(a[7], Opcode.PUTFIELD, "pc")) continue;
            if (!(a[8] instanceof ArrayLoadInstruction al && al.opcode() == Opcode.IALOAD)) continue;
            if (!(a[9] instanceof StoreInstruction s9 && s9.typeKind() == TypeKind.INT)) continue;
            if (!(a[10] instanceof LoadInstruction l10 && l10.typeKind() == TypeKind.INT && l10.slot() == ((StoreInstruction) a[9]).slot())) continue;
            if (!(a[11] instanceof ConstantInstruction c11 && Integer.valueOf(63).equals(c11.constantValue()))) continue;
            if (!(a[12] instanceof OperatorInstruction o12 && o12.opcode() == Opcode.IAND)) continue;
            if (!(a[13] instanceof StoreInstruction s13 && s13.typeKind() == TypeKind.INT)) continue;
            if (ix.get(w + 13) > p.sw) continue;   // the same shape later on (CLOSURE's upvalue words) is not the loop head's fetch
            found++;
            p.frameSlot = ((LoadInstruction) a[1]).slot();
            p.opcodeSlot = ((StoreInstruction) a[13]).slot();
            p.fetch = new ArrayList<>(Arrays.asList(a).subList(0, 10));
        }
        if (found != 1) return no("the instruction fetch was found " + found + " times");
        for (int op = 0; op < BASE; op++) {
            int[] s = slice(p, op);
            for (int i = s[0]; i < s[1]; i++)
                if (p.els.get(i) instanceof LoadInstruction l && l.typeKind() == TypeKind.INT && l.slot() == p.opcodeSlot) p.reads[op] = true;
        }
        for (int k = 0; k < N; k++) {
            String why = check(p, FIRST_OP[k]);
            if (why == null) p.ok |= 1 << k;
            else p.notes.append(p.notes.length() > 0 ? ", " : "").append("failed: head shape ").append(NAMES[k]).append(" (").append(why).append(')');
        }
        return p;
    }

    /** The elements of the body of opcode op: from after its label up to the next case label (or the stock loop continue). */
    private static int[] slice(Plan p, int op) {
        int start = p.at.get(p.caseLabel[op]), end = p.at.get(p.lcont);
        for (Label l : p.caseLabel) { int q = p.at.get(l); if (q > start && q < end) end = q; }
        if (end <= start) end = p.els.size();
        return new int[]{start + 1, end};
    }

    /** Reads the head body of op into plan.heads: null when it can be copied (H1-H3), else the reason it cannot. */
    private static String check(Plan p, int op) {
        int[] s = slice(p, op);
        Head h = p.heads[op];
        if (h == null) {
            h = new Head();
            h.from = s[0]; h.to = s[1];
            p.heads[op] = h;
            Set<Label> inner = new HashSet<>();
            for (int i = s[0]; i < s[1]; i++) if (p.els.get(i) instanceof LabelTarget l) inner.add(l.label());
            for (int i = s[0]; i < s[1]; i++) {
                CodeElement e = p.els.get(i);
                if (isField(e, Opcode.PUTFIELD, "pc")) h.pcMoves = true;
            }
            h.readsOpcode = p.reads[op];
            String why = null;
            for (int i = s[0]; i < s[1] && why == null; i++) {
                CodeElement e = p.els.get(i);
                if (e instanceof StoreInstruction st && st.slot() >= 1 && st.slot() <= 5) why = "H1 store to local " + st.slot();
                else if (e instanceof IncrementInstruction in && in.slot() >= 1 && in.slot() <= 5) why = "H1 increment of local " + in.slot();
                else if (e instanceof BranchInstruction b && b.target() != p.lcont && !inner.contains(b.target())) why = "H2 branch out";
                else if (e instanceof TableSwitchInstruction || e instanceof java.lang.classfile.instruction.LookupSwitchInstruction) why = "H2 switch";
                else if (e instanceof java.lang.classfile.instruction.ReturnInstruction) why = "H2 return";
                else if (e instanceof java.lang.classfile.instruction.ExceptionCatch) why = "H2 exception range";
            }
            if (why == null) {
                int last = -1;
                for (int i = s[1] - 1; i >= s[0]; i--) if (p.els.get(i) instanceof Instruction) { last = i; break; }
                if (last < 0 || !(p.els.get(last) instanceof BranchInstruction b && b.opcode() == Opcode.GOTO && b.target() == p.lcont)) why = "H2 does not end in goto Lcont";
                else h.to = last;   // the trailing goto Lcont is not copied: the block falls into its own checks
            }
            if (why != null) { h.to = -1; h.pcMoves = false; return why; }
            return null;
        }
        return h.to < 0 ? "unusable body" : null;
    }

    private static byte[] build(ClassModel m, Plan p, int mask, ClassLoader loader) {
        boolean pc = false;
        for (int k = 0; k < N; k++) if ((mask & (1 << k)) != 0 && p.heads[FIRST_OP[k]].pcMoves) pc = true;
        boolean needPc = pc;
        CodeTransform ct = new CodeTransform() {
            int i, pcSlot = -1;
            @Override public void atStart(CodeBuilder cb) {
                i = 0;
                pcSlot = needPc ? cb.allocateLocal(TypeKind.INT) : -1;
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (i++ != p.sw) { cb.with(e); return; }
                Label[] sup = new Label[N];
                List<SwitchCase> cases = new ArrayList<>();
                for (int v = 0; v < BASE; v++) cases.add(SwitchCase.of(v, p.caseLabel[v]));
                for (int k = 0; k < N; k++) {
                    if ((mask & (1 << k)) != 0) sup[k] = cb.newLabel();
                    cases.add(SwitchCase.of(BASE + k, sup[k] != null ? sup[k] : p.lcont));
                }
                cb.tableswitch(0, BASE + N - 1, p.lcont, cases);
                for (int k = 0; k < N; k++) if (sup[k] != null) emit(cb, p, k, sup[k], pcSlot);
            }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("luaMainloop") && mm.methodType().equalsString("()V"), ct));
    }

    private static void emit(CodeBuilder cb, Plan p, int k, Label at, int pcSlot) {
        Head h = p.heads[FIRST_OP[k]];
        int second = SECOND_OP[k];
        cb.labelBinding(at);
        if (h.readsOpcode) cb.bipush(FIRST_OP[k]).istore(p.opcodeSlot);
        if (h.pcMoves) cb.aload(p.frameSlot).getfield(FRAME, "pc", ConstantDescs.CD_int).istore(pcSlot);
        Label next = cb.newLabel();
        Map<Label, Label> map = new HashMap<>();
        for (int i = h.from; i < h.to; i++) {
            CodeElement e = p.els.get(i);
            if (e instanceof LabelTarget l) cb.labelBinding(map.computeIfAbsent(l.label(), x -> cb.newLabel()));
            else if (e instanceof BranchInstruction b) cb.branch(b.opcode(), b.target() == p.lcont ? next : map.computeIfAbsent(b.target(), x -> cb.newLabel()));
            else if (e instanceof LineNumber || e instanceof LocalVariable || e instanceof LocalVariableType) continue;
            else cb.with(e);
        }
        cb.labelBinding(next);
        cb.aload(0).getfield(VM, "reset", ConstantDescs.CD_boolean).ifne(p.lcont);
        cb.getstatic(CORE, "debug", ConstantDescs.CD_boolean).ifne(p.lcont);
        cb.getstatic(GATE, "tracing", ConstantDescs.CD_boolean).ifne(p.lcont);
        if (h.pcMoves) cb.aload(p.frameSlot).getfield(FRAME, "pc", ConstantDescs.CD_int).iload(pcSlot).if_icmpne(p.lcont);
        for (CodeElement e : p.fetch) cb.with(e);
        if (p.reads[second]) cb.bipush(second).istore(p.opcodeSlot);
        cb.goto_(p.caseLabel[second]);
    }
}
