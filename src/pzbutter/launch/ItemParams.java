package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E13 itemParamSwitch (split from BootFast and BootRewrites, C-442). */
public final class ItemParams {
    private ItemParams() {}

    /**
     * The dispatch table of Item.DoParam: simple test constants (in chain order) and the constants of the tests that are not simple (a "||" or
     * another condition: their bodies are reached some other way). A key that is plain ASCII and matches a simple test first, and matches no
     * complex test, maps to that test's index; anything else is -1 (the stock chain runs).
     */
    static final class ParamTable {
        final java.util.HashMap<String, Integer> first = new java.util.HashMap<>();
        final java.util.HashSet<String> complex = new java.util.HashSet<>();
        ParamTable(java.util.List<String> simple, java.util.Collection<String> complexConstants) {
            for (int i = 0; i < simple.size(); i++) if (ascii(simple.get(i))) first.putIfAbsent(simple.get(i).toLowerCase(java.util.Locale.ROOT), i);
            for (String c : complexConstants) complex.add(c.toLowerCase(java.util.Locale.ROOT));
            for (String c : simple) if (!ascii(c)) complex.add(c.toLowerCase(java.util.Locale.ROOT));
        }
        int index(String key) {
            if (key == null || !ascii(key)) return -1;
            String k = key.toLowerCase(java.util.Locale.ROOT);
            if (complex.contains(k)) return -1;
            Integer i = first.get(k);
            return i == null ? -1 : i;
        }
    }

    static boolean ascii(String s) { for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) return false; return true; }

    static volatile ParamTable paramTable;

    /** Item.DoParam's chain constants, read once from the class's own bytecode (the rewrite passes them as one string, \u0001 separated; \u0002 between the groups). */
    public static void paramInit(String simple, String complex) {
        paramTable = new ParamTable(simple.isEmpty() ? java.util.List.of() : java.util.List.of(simple.split("\u0001")), complex.isEmpty() ? java.util.List.of() : java.util.List.of(complex.split("\u0001")));
    }

    static String[] paramKeys() { ParamTable t = paramTable; return t == null ? new String[0] : t.first.keySet().toArray(new String[0]); }

    /** The branch to jump to for this key (an index into the simple tests), or -1. */
    public static int paramIndex(String key) {
        ParamTable t = paramTable;
        return t == null ? -1 : t.index(key);
    }

    static final String ITEM = "zombie/scripting/objects/Item";

    /** A "simple" test of DoParam's chain: {aload_1, String.trim, ldc "X", equalsIgnoreCase, ifeq}. Returns the constant or null. */
    static String simpleTest(java.util.List<java.lang.classfile.CodeElement> els, int i) {
        java.util.List<java.lang.classfile.CodeElement> w = new java.util.ArrayList<>();
        if (els.get(i) instanceof java.lang.classfile.PseudoInstruction) return null;
        for (int j = i; j < els.size() && w.size() < 5; j++) {
            if (els.get(j) instanceof java.lang.classfile.PseudoInstruction) continue;
            w.add(els.get(j));
        }
        if (w.size() < 5) return null;
        if (!(w.get(0) instanceof java.lang.classfile.instruction.LoadInstruction l && l.slot() == 1 && l.typeKind() == java.lang.classfile.TypeKind.REFERENCE)) return null;
        if (!(w.get(1) instanceof java.lang.classfile.instruction.InvokeInstruction t && t.name().equalsString("trim") && t.owner().asInternalName().equals("java/lang/String"))) return null;
        if (!(w.get(2) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof String s)) return null;
        if (!(w.get(3) instanceof java.lang.classfile.instruction.InvokeInstruction q && q.name().equalsString("equalsIgnoreCase"))) return null;
        if (!(w.get(4) instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ)) return null;
        return s;
    }

    /**
     * E13 itemParamSwitch: Item.DoParam(name, value), after its attribute lookup, jumps straight to the branch of the first test that matches
     * (ItemParams.paramIndex) instead of running ~360 equalsIgnoreCase tests; the bodies and tests are unchanged, a key that no simple test names
     * (or that a complex test might take first) runs the stock chain from its first test.
     */
    static byte[] itemParam(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ITEM)) return pzbutter.Miss.because("ItemParams.itemParam: !m.thisClass().asInternalName().equals(ITEM)");
        var method = m.methods().stream().filter(x -> x.methodName().equalsString("DoParam") && x.methodType().equalsString("(Ljava/lang/String;Ljava/lang/String;)V") && x.code().isPresent()).findFirst().orElse(null);
        if (method == null) return pzbutter.Miss.because("ItemParams.itemParam: method == null");
        java.util.List<java.lang.classfile.CodeElement> els = method.code().get().elementList();
        java.util.List<String> simple = new java.util.ArrayList<>();
        java.util.List<Integer> simpleAt = new java.util.ArrayList<>();
        for (int i = 0; i < els.size(); i++) {
            String s = simpleTest(els, i);
            if (s != null) { simple.add(s); simpleAt.add(i); }
        }
        if (simple.size() < 50) return pzbutter.Miss.because("ItemParams.itemParam: simple.size() < 50");   // not the chain we know
        // constants of equalsIgnoreCase calls that are not part of a simple test
        java.util.Set<Integer> simpleConstIdx = new java.util.HashSet<>();
        for (int at : simpleAt) { int seen = 0; for (int j = at; j < els.size() && seen < 3; j++) { if (els.get(j) instanceof java.lang.classfile.PseudoInstruction) continue; seen++; if (seen == 3) simpleConstIdx.add(j); } }
        java.util.List<String> complex = new java.util.ArrayList<>();
        for (int j = 0; j + 1 < els.size(); j++) {
            if (els.get(j) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof String s && !simpleConstIdx.contains(j)) {
                int k = j + 1;
                while (k < els.size() && els.get(k) instanceof java.lang.classfile.PseudoInstruction) k++;
                if (k < els.size() && els.get(k) instanceof java.lang.classfile.instruction.InvokeInstruction q && q.name().stringValue().startsWith("equals")) complex.add(s);
            }
        }
        // element index of the first simple test: the dispatch goes right before it
        int first = simpleAt.get(0);
        ClassDesc bf = ClassDesc.of("pzbutter.ItemParams");
        int n = simple.size();
        int[] state = {0, 0};   // element counter, tests bound
        java.lang.classfile.Label[] body = new java.lang.classfile.Label[n];
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                int idx = state[0]++;
                if (idx == first) {
                    java.lang.classfile.Label chain = cb.newLabel();
                    for (int i = 0; i < n; i++) body[i] = cb.newLabel();
                    cb.aload(1).invokevirtual(ClassDesc.of("java.lang.String"), "trim", MethodTypeDesc.of(ConstantDescs.CD_String))
                      .invokestatic(bf, "paramIndex", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_String));
                    var cases = new java.util.ArrayList<java.lang.classfile.instruction.SwitchCase>();
                    for (int i = 0; i < n; i++) cases.add(java.lang.classfile.instruction.SwitchCase.of(i, body[i]));
                    cb.lookupswitch(chain, cases);
                    cb.labelBinding(chain);
                }
                cb.with(e);
                // after the ifeq of the i-th simple test the body starts: bind its entry label here
                if (state[1] < n && simpleAt.get(state[1]) <= idx && e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ) {
                    cb.labelBinding(body[state[1]]);
                    state[1]++;
                }
            }
        };
        String simpleJoined = String.join("\u0001", simple), complexJoined = String.join("\u0001", complex);
        ClassTransform t = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.methodName().equalsString("DoParam") && mm.methodType().equalsString("(Ljava/lang/String;Ljava/lang/String;)V") && mm.code().isPresent()) {
                cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(ct));
                return;
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, t);
        if (state[1] != n) return pzbutter.Miss.because("ItemParams.itemParam: state[1] != n");
        ItemParams.paramInit(simpleJoined, complexJoined);   // the table comes from this class's own bytecode, in the JVM the game runs in
        return out;
    }

    /** The simple-test names the last itemParam rewrite read (test use). */
    static String[] lastSimpleKeys() { return ItemParams.paramKeys(); }
}
