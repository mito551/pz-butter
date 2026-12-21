package pzbutter;

/** statIdleGate: the decision (readers, clients and a stale sweep always run; an idle server skips for 30 s) and guard off. */
public final class StatIdleGateTest {
    static void run() {
        long t = 1_000_000L;
        assert !StatIdleGate.idle(true, false, false, t, Long.MIN_VALUE) : "first call runs";
        assert StatIdleGate.idle(true, false, false, t + 1000, t) : "idle server skips";
        assert !StatIdleGate.idle(true, false, false, t + StatIdleGate.IDLE_PERIOD_MS, t) : "a sweep every 30 s";
        assert !StatIdleGate.idle(true, true, false, t + 1000, t) : "prometheus reads";
        assert !StatIdleGate.idle(true, false, true, t + 1000, t) : "a subscribed admin reads";
        assert !StatIdleGate.idle(false, false, false, t + 1000, t) : "a client runs stock";
        boolean was = StatIdleGate.guard.on;
        StatIdleGate.guard.on = false;
        try { assert !StatIdleGate.skip(null, 0L) : "guard off: never skip"; } finally { StatIdleGate.guard.on = was; }
        System.out.println("StatIdleGateTest ok");
    }
}
