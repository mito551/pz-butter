package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;

/**
 * scriptHeaderFast (audit B-01): the script loader cuts every script block with token.split("[{}]") to read the header in front
 * of the first brace, and a pattern that is not one plain character is compiled by String.split on every call (tens of thousands
 * of blocks). Those calls become {@link #braceSplit}: the same array, made with indexOf.
 */
public final class ScriptTokenHeader {
    private ScriptTokenHeader() {}

    static final String[] CLASSES = {"zombie/scripting/ScriptManager", "zombie/scripting/ScriptBucket", "zombie/scripting/ScriptBucket$Template",
        "zombie/scripting/objects/ScriptModule", "zombie/scripting/objects/UniqueRecipe", "zombie/scripting/objects/Fixing", "zombie/scripting/objects/EvolvedRecipe"};
    static final String PATTERN = "[{}]";

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("scriptHeaderFast");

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
        return out.subList(0, size).toArray(new String[0]);
    }

    private static boolean isPattern(CodeElement e) { return e instanceof ConstantInstruction.LoadConstantInstruction c && PATTERN.equals(c.constantValue()); }

    private static boolean isSplit(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/String") && i.name().equalsString("split")
            && i.type().equalsString("(Ljava/lang/String;)[Ljava/lang/String;");
    }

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
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String);
        return Rewrites.apply(m, loader, null, new CodeTransform() {
            CodeElement held;   // a pattern constant waiting to see whether split follows it
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (held != null) {
                    CodeElement h = held; held = null;
                    if (isSplit(e)) { cb.invokestatic(me, "braceSplit", t); return; }
                    cb.with(h);
                }
                if (isPattern(e)) { held = e; return; }
                cb.with(e);
            }
            @Override public void atEnd(CodeBuilder cb) { if (held != null) { cb.with(held); held = null; } }
        });
    }
}
