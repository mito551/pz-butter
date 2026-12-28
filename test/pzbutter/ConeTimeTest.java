package pzbutter;

/** devConeTime: the mean of the draws' own stamps, read four draws later; a driver without time stamps is left alone. */
final class ConeTimeTest {
    static void run() {
        var was = GpuTimer.q;
        boolean on = ConeTime.guard.on;
        var q = new GpuTest.FakeQueries();
        try {
            GpuTimer.q = q;
            ConeTime.guard.on = true;
            q.capable = false;
            assert !ConeTime.begin();
            q.capable = true;
            for (int i = 0; i < 8; i++) {
                assert ConeTime.begin();
                q.clock += (i + 1) * 1_000_000L;
                ConeTime.end();
                q.clock += 5_000_000L;
                for (int id : ConeTime.ids) q.ready.add(id);
            }
            // draws 1 to 4 were read; the first reading was logged and starts a new minute
            assert ConeTime.n == 3 && Math.abs(ConeTime.sumMs - (2 + 3 + 4)) < 1e-6 : ConeTime.n + " " + ConeTime.sumMs;
        } finally { GpuTimer.q = was; ConeTime.guard.on = on; }
    }
}
