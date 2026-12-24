package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** VpTraceGuard: the text for the light trace is only built while the trace runs. */
public final class VpTraceGuardTest {
    /** Stands in for viewpoint.platform.TraceWindow. */
    public static final class Trace {
        public static boolean on;
        public static int built;
        public static String last;
        public static boolean on() { return on; }
        public static String text(int i) { built++; return "slot " + i; }
        public static void log(String s) { if (on) last = s; }
    }

    public static void run() throws Exception {
        builtOnlyWhenOn();
        installedMod();
        System.out.println("VpTraceGuardTest ok");
    }

    /** draw(int slot, boolean jump): the text's first instruction is also the target of a jump, as in LampShadows. */
    static void builtOnlyWhenOn() throws Exception {
        var v = ConstantDescs.CD_void; var i = ConstantDescs.CD_int; var s = ConstantDescs.CD_String;
        var trace = ClassDesc.ofInternalName("viewpoint/platform/TraceWindow");
        byte[] in = ClassFile.of().build(ClassDesc.ofInternalName("viewpoint/render/Sample"), c -> c.withFlags(ClassFile.ACC_PUBLIC).withMethodBody("draw", MethodTypeDesc.of(i, i, i), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cb -> {
            var from = cb.newLabel();
            cb.iload(1).ifeq(from).iinc(0, 100).labelBinding(from).iload(0).iconst_4().pop().invokestatic(ClassDesc.of(Trace.class.getName()), "text", MethodTypeDesc.of(s, i)).invokestatic(trace, "log", MethodTypeDesc.of(v, s)).iload(0).ireturn();
        }));
        var ops = new java.lang.classfile.Opcode[] {java.lang.classfile.Opcode.ILOAD_0, java.lang.classfile.Opcode.ICONST_4, java.lang.classfile.Opcode.POP};
        byte[] out = VpTraceGuard.rewrite(in, ClassLoader.getSystemClassLoader(), "viewpoint/render/Sample", "draw", ops);
        assert out != null : Miss.take("?");
        assert VpTraceGuard.rewrite(out, ClassLoader.getSystemClassLoader(), "viewpoint/render/Sample", "draw", ops) == null : "already rewritten";
        Miss.take(null);
        byte[] window = window();
        var draw = new ClassLoader(VpTraceGuardTest.class.getClassLoader()) {
            Class<?> make() { defineClass(null, window, 0, window.length); return defineClass(null, out, 0, out.length); }
        }.make().getMethod("draw", int.class, int.class);
        for (int jump = 0; jump < 2; jump++) {
            Trace.on = false; Trace.built = 0; Trace.last = null;
            assert (int) draw.invoke(null, 3, jump) == 3 + 100 * jump && Trace.built == 0 && Trace.last == null;
            Trace.on = true;
            assert (int) draw.invoke(null, 3, jump) == 3 + 100 * jump && Trace.built == 1 && Trace.last.equals("slot " + (3 + 100 * jump)) : Trace.last;
        }
        Trace.on = false;
    }

    /** viewpoint.platform.TraceWindow, every method handing over to {@link Trace}. */
    private static byte[] window() {
        var to = ClassDesc.of(Trace.class.getName());
        var s = ConstantDescs.CD_String;
        return ClassFile.of().build(ClassDesc.ofInternalName("viewpoint/platform/TraceWindow"), c -> c.withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("on", MethodTypeDesc.of(ConstantDescs.CD_boolean), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cb -> cb.invokestatic(to, "on", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ireturn())
            .withMethodBody("log", MethodTypeDesc.of(ConstantDescs.CD_void, s), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, cb -> cb.aload(0).invokestatic(to, "log", MethodTypeDesc.of(ConstantDescs.CD_void, s)).return_()));
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpTraceGuardTest")) return;
        try (var l = new VpJar.Loader().with(VpTraceGuard.CASCADE, VpTraceGuard::rewriteCascade).with(VpTraceGuard.LAMPS, VpTraceGuard::rewriteLamps)) {
            for (String c : new String[] {VpTraceGuard.CASCADE, VpTraceGuard.LAMPS}) {
                String text = java.util.Arrays.toString(ClassFile.of().parse(l.own.get(c)).methods().stream().flatMap(m -> m.code().stream()).flatMap(b -> b.elementList().stream())
                    .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction || e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction || e instanceof java.lang.classfile.instruction.NewReferenceArrayInstruction)
                    .map(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i ? i.name().stringValue() : e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction d ? d.name().stringValue() : "array").toArray());
                assert text.contains(c.equals(VpTraceGuard.CASCADE) ? "on, array, makeConcatWithConstants, log" : "on, toHexString, makeConcatWithConstants, log") : text;
            }
        }
    }
}
