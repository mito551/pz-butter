package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.util.List;

/**
 * mpZeroDebugPing (audit N-10, the delay half): a multiplayer client holds every received packet for 5 ms before it processes it
 * (GameClient.update: {@code data.time + 5L <= now}, the leftover of a debug ping), so each packet waits for the next frame after
 * 5 ms. With the key on the hold is 0 ms: a packet is processed in the frame after it arrived. Packets are still processed in the
 * order they arrived. (The O(P^2) list removal in the same loop moves a few dozen references and is left as it is.)
 */
@On(Threads.Kind.ANY)
public final class ZeroDebugPing {
    private ZeroDebugPing() {}

    static final String CLS = "zombie/network/GameClient";

    private static boolean five(CodeElement e) { return e instanceof ConstantInstruction c && c.constantValue() instanceof Long l && l == 5L; }

    /** Null unless GameClient.update has exactly one {@code ldc2_w 5; ladd}, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("ZeroDebugPing.rewrite: m == null");
        int found = 0, at = -1;
        String desc = null;
        for (var mm : m.methods()) {
            if (!mm.methodName().equalsString("update") || mm.code().isEmpty()) continue;
            List<CodeElement> els = mm.code().get().elementList();
            for (int i = 0; i + 1 < els.size(); i++)
                if (five(els.get(i)) && els.get(i + 1) instanceof OperatorInstruction o && o.opcode() == java.lang.classfile.Opcode.LADD) { found++; at = i; desc = mm.methodType().stringValue(); }
        }
        if (found != 1) return pzbutter.Miss.because("ZeroDebugPing.rewrite: found != 1");
        final int target = at;
        final String want = desc;   // the index is only valid in the method it was counted in (an update overload would get it too)
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("update") && x.methodType().equalsString(want), new CodeTransform() {
            int n;
            @Override public void atStart(CodeBuilder cb) { n = 0; }
            @Override public void accept(CodeBuilder cb, CodeElement e) { if (n++ == target) cb.lconst_0(); else cb.with(e); }
        });
    }
}
