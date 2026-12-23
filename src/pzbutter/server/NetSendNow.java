package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/** netSendNow: a client's normal packets wait for the next network tick (priority 1). They go out at once (priority 0), still reliable and in order. */
@On(Threads.Kind.ANY)
public final class NetSendNow {
    private NetSendNow() {}

    public static final Guard guard = new Guard("netSendNow");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/core/raknet/UdpConnection";

    /** Public: the rewritten class calls it. */
    public static int priority() { return guard.on && zombie.network.GameClient.client ? 0 : 1; }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("NetSendNow.rewrite: not UdpConnection");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof ConstantInstruction c && Integer.valueOf(1).equals(c.constantValue())) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.NetSendNow"), "priority", MethodTypeDesc.ofDescriptor("()I"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("endPacket") && x.methodType().equalsString("()V"), ct);
        return hits[0] == 1 ? out : Miss.because("NetSendNow.rewrite: expected 1 priority, found " + hits[0]);
    }
}
