package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * Viewpoint's shadow maps write a line for its light trace each time one is drawn anew; TraceWindow.log then drops it, since the trace never runs in
 * a released version. Here the line is only put together after asking TraceWindow.on().
 * Held (off): {@code -Dpzbutter.vp.traceLogGuard=true} or {@code overrides=+vp.traceLogGuard}.
 */
final class VpTraceGuard {
    private VpTraceGuard() {}

    static final String CASCADE = "viewpoint/render/CascadeLayers", LAMPS = "viewpoint/render/LampShadows";
    private static final String TRACE = "viewpoint/platform/TraceWindow";

    /** draw(...): iload 2, iconst_4, anewarray String (the four reasons). */
    static byte[] rewriteCascade(byte[] bytes, ClassLoader loader) { return rewrite(bytes, loader, CASCADE, "draw", Opcode.ILOAD_2, Opcode.ICONST_4, Opcode.ANEWARRAY); }

    /** assign(...): the slot, the lamp's key, Long.toHexString. */
    static byte[] rewriteLamps(byte[] bytes, ClassLoader loader) { return rewrite(bytes, loader, LAMPS, "assign", Opcode.ILOAD, Opcode.LLOAD_3, Opcode.INVOKESTATIC); }

    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls, String method, Opcode... start) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null) return Miss.because("VpTraceGuard: not " + cls);
        List<Instruction> code = new ArrayList<>();
        for (var mm : m.methods()) if (mm.methodName().equalsString(method) && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof Instruction i) code.add(i);
        int log = -1, from = -1;
        for (int i = 0; i < code.size(); i++) if (code.get(i) instanceof InvokeInstruction c && c.owner().asInternalName().equals(TRACE)) {
            if (log >= 0 || !c.name().equalsString("log")) return Miss.because("VpTraceGuard: another use of TraceWindow in " + cls + "." + method);
            log = i;
        }
        for (int i = log; i >= 0 && from < 0; i--) if (matches(code, i, start)) from = i;
        if (from < 0) return Miss.because("VpTraceGuard: another shape of " + cls + "." + method);
        int at = from, end = log;
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString(method), CodeTransform.ofStateful(() -> new CodeTransform() {
            int n;
            Label over;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (!(e instanceof Instruction)) { cb.with(e); return; }
                if (n == at) cb.invokestatic(ClassDesc.ofInternalName(TRACE), "on", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifeq(over = cb.newLabel());
                cb.with(e);
                if (n++ == end) cb.labelBinding(over);
            }
        }));
    }

    private static boolean matches(List<Instruction> code, int at, Opcode[] ops) {
        for (int i = 0; i < ops.length; i++) if (at + i >= code.size() || code.get(at + i).opcode() != ops[i]) return false;
        return true;
    }
}
