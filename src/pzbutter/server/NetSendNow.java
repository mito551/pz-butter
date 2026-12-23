package pzbutter;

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
        return Edit.in(classFile, loader, CLS, "endPacket()V", Edit.at(1, Edit.constant(1),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.NetSendNow"), "priority", MethodTypeDesc.ofDescriptor("()I"))));
    }
}
