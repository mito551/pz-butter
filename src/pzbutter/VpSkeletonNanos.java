package pzbutter;

/**
 * Viewpoint's SkeletonPort reads the clock twice in each of four methods that run per zombie or per bone read, only for a line of its report.
 * Here these eight reads answer 0 while none of its displays is open ({@link VpTelemetryGate} knows), so the sums stay 0 and nothing else changes.
 * Held (off): {@code -Dpzbutter.vp.skeletonNanos=true} or {@code overrides=+vp.skeletonNanos}.
 */
public final class VpSkeletonNanos {
    private VpSkeletonNanos() {}

    static final String CLS = "viewpoint/sim/SkeletonPort";
    public static final AddonGate gate = AddonGate.held(Addons.VP, "skeletonNanos");

    public static long maybeNanos() { return !gate.on || VpTelemetryGate.timing() ? System.nanoTime() : 0L; }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        for (String method : new String[] {"updating", "updated", "read", "modelsRead"})
            bytes = Edit.in(bytes, loader, CLS, method, Edit.at(2, Edit.call("java/lang/System", "nanoTime", null),
                (cb, e, n) -> cb.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.VpSkeletonNanos"), "maybeNanos", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_long))));
        return bytes;
    }
}
