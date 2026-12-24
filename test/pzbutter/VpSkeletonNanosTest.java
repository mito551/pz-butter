package pzbutter;

/** VpSkeletonNanos: SkeletonPort's report timers. */
public final class VpSkeletonNanosTest {
    public static void run() throws Exception {
        assert !VpSkeletonNanos.gate.on : "held without its property";
        try { zeroWhileNothingIsShown(); }
        finally { VpSkeletonNanos.gate.on = false; VpTelemetryGate.reset(); }
        eightReadsReplaced();
        System.out.println("VpSkeletonNanosTest ok");
    }

    static void zeroWhileNothingIsShown() {
        VpTelemetryGate.reset();
        var open = new boolean[1];
        VpTelemetryGate.signal = () -> open[0];
        VpTelemetryGate.record = on -> { throw new AssertionError("the other item is off: Viewpoint's recording stays"); };
        assert VpSkeletonNanos.maybeNanos() != 0 : "off";
        VpSkeletonNanos.gate.on = true;
        VpTelemetryGate.frame();
        assert VpSkeletonNanos.maybeNanos() == 0;
        open[0] = true;
        assert VpSkeletonNanos.maybeNanos() == 0 : "the same answer until the next frame";
        VpTelemetryGate.frame();
        assert VpSkeletonNanos.maybeNanos() != 0;
    }

    static void eightReadsReplaced() throws Exception {
        if (VpJar.missing("VpSkeletonNanosTest")) return;
        try (var l = new VpJar.Loader()) {
            byte[] was = l.bytes(VpSkeletonNanos.CLS), is = l.with(VpSkeletonNanos.CLS, VpSkeletonNanos::rewrite).own.get(VpSkeletonNanos.CLS);
            for (String m : new String[] {"updating", "updated", "read", "modelsRead"})
                assert VpJar.calls(is, m, "java/lang/System", "nanoTime") == 0 && VpJar.calls(is, m, "pzbutter/VpSkeletonNanos", "maybeNanos") == 2 : m;
            assert VpJar.calls(is, null, "pzbutter/VpSkeletonNanos", "maybeNanos") == 8;
            assert VpJar.calls(is, "animated", "java/lang/System", "nanoTime") == VpJar.calls(was, "animated", "java/lang/System", "nanoTime");
            assert VpSkeletonNanos.rewrite(is, l) == null : "already rewritten";
        }
    }
}
