package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;

/**
 * scriptHeaderFast (audit B-01): the script loader cuts every script block with token.split("[{}]") to read the header in front
 * of the first brace, and a pattern that is not one plain character is compiled by String.split on every call (tens of thousands
 * of blocks). Call sites that immediately index {@code [0]} become {@link #firstBeforeBrace} (stops at the first brace, zero
 * ArrayList / String[] / full-body scan); other call sites become {@link #braceSplit}.
 */
public final class ScriptTokenHeader {
    private ScriptTokenHeader() {}

    static final String[] CLASSES = {"zombie/scripting/ScriptManager", "zombie/scripting/ScriptBucket", "zombie/scripting/ScriptBucket$Template",
        "zombie/scripting/objects/ScriptModule", "zombie/scripting/objects/UniqueRecipe", "zombie/scripting/objects/Fixing", "zombie/scripting/objects/EvolvedRecipe"};
    static final String PATTERN = "[{}]";

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("scriptHeaderFast");

    /**
     * Exact equivalent of {@code s.split("[{}]")[0]}: stops at the first brace (zero full-body scan, zero ArrayList/String[]).
     * For a string consisting solely of braces (where split returns empty array), delegates to braceSplit()[0] to preserve AIOOBE.
     */
    public static String firstBeforeBrace(String s) {
        WORK.increment();
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '{' || c == '}') {
                if (i > 0) return s.substring(0, i);
                // Leading brace: non-empty only if some non-brace character exists later; else split("[{}]") is empty -> AIOOBE.
                for (int j = i + 1; j < n; j++) {
                    char d = s.charAt(j);
                    if (d != '{' && d != '}') return "";
                }
                return braceSplit(s)[0];
            }
        }
        return s;
    }

    /** Exactly s.split("[{}]"): pieces between braces, trailing empty pieces dropped, the whole string when it has no brace. */
    public static String[] braceSplit(String s) {
        WORK.increment();
        int n = s.length(), first = -1;
        for (int i = 0; i < n; i++) { char c = s.charAt(i); if (c == '{' || c == '}') { first = i; break; } }
        if (first < 0) return new String[] {s};
        ArrayList<String> out = new ArrayList<>();
        int from = 0;
        for (int i = first; i < n; i++) {
            char c = s.charAt(i);
            if (c == '{' || c == '}') { out.add(s.substring(from, i)); from = i + 1; }
        }
        out.add(s.substring(from));
        int size = out.size();
        while (size > 0 && out.get(size - 1).isEmpty()) size--;
        String[] res = new String[size];
        for (int i = 0; i < size; i++) res[i] = out.get(i);
        return res;
    }

    private static boolean isPattern(CodeElement e) { return e instanceof ConstantInstruction.LoadConstantInstruction c && PATTERN.equals(c.constantValue()); }

    private static boolean isSplit(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/String") && i.name().equalsString("split")
            && i.type().equalsString("(Ljava/lang/String;)[Ljava/lang/String;");
    }

    private static boolean isZero(CodeElement e) { return e instanceof ConstantInstruction c && Integer.valueOf(0).equals(c.constantValue()); }

    private static boolean isAaload(CodeElement e) { return e instanceof ArrayLoadInstruction a && a.opcode() == Opcode.AALOAD; }

    /** How many "[{}]" constants are followed at once by String.split: exactly the places the transform swaps. */
    static int pairs(ClassModel m) {
        int n = 0;
        for (var mm : m.methods()) if (mm.code().isPresent()) {
            CodeElement prev = null;
            for (CodeElement e : mm.code().get().elementList()) { if (prev != null && isPattern(prev) && isSplit(e)) n++; prev = e; }
        }
        return n;
    }

    /** Null when the class has no split("[{}]") call (changed game, or already rewritten). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null || pairs(m) == 0) return pzbutter.Miss.because("ScriptTokenHeader.rewrite: m == null || pairs(m) == 0");
        ClassDesc me = ClassDesc.of("pzbutter.ScriptTokenHeader");
        MethodTypeDesc tArr = MethodTypeDesc.of(ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String);
        MethodTypeDesc tFirst = MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String);
        return Rewrites.apply(m, loader, null, new CodeTransform() {
            // state: 0=idle, 1=saw "[{}]", 2=saw split("[{}]"), 3=saw split("[{}]")+iconst_0
            int state;
            CodeElement heldPattern, heldZero;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (state == 3) {
                    state = 0;
                    if (isAaload(e)) { heldZero = null; cb.invokestatic(me, "firstBeforeBrace", tFirst); return; }
                    cb.invokestatic(me, "braceSplit", tArr);
                    cb.with(heldZero); heldZero = null;
                    // fall through to process e
                } else if (state == 2) {
                    if (isZero(e)) { heldZero = e; state = 3; return; }
                    state = 0;
                    cb.invokestatic(me, "braceSplit", tArr);
                    // fall through to process e
                } else if (state == 1) {
                    CodeElement h = heldPattern; heldPattern = null; state = 0;
                    if (isSplit(e)) { state = 2; return; }
                    cb.with(h);
                    // fall through to process e
                }
                if (isPattern(e)) { heldPattern = e; state = 1; return; }
                cb.with(e);
            }
            @Override public void atEnd(CodeBuilder cb) {
                if (state == 1) { cb.with(heldPattern); heldPattern = null; }
                else if (state == 2) { cb.invokestatic(me, "braceSplit", tArr); }
                else if (state == 3) { cb.invokestatic(me, "braceSplit", tArr); cb.with(heldZero); heldZero = null; }
                state = 0;
            }
        });
    }
}
