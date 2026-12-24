package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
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
        List<Instruction> code = VpSteps.code(m, method);
        int log = VpSteps.find(code, 0, Edit.call(TRACE, "log", null)), from = -1;
        if (code.stream().filter(e -> e instanceof InvokeInstruction c && c.owner().asInternalName().equals(TRACE)).count() != 1 || log < 0) return Miss.because("VpTraceGuard: another use of TraceWindow in " + cls + "." + method);
        for (int i = VpSteps.find(code, 0, start); i >= 0 && i < log; i = VpSteps.find(code, i + 1, start)) from = i;   // the last one before the call
        if (from < 0) return Miss.because("VpTraceGuard: another shape of " + cls + "." + method);
        int at = from;
        return VpSteps.apply(m, loader, method, () -> new VpSteps.Step() {
            Label over;
            @Override public boolean keep(java.lang.classfile.CodeBuilder cb, int n) {
                if (n == at) cb.invokestatic(ClassDesc.ofInternalName(TRACE), "on", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifeq(over = cb.newLabel());
                if (n == log + 1) cb.labelBinding(over);
                return true;
            }
        });
    }
}
