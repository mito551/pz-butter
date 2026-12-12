package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** Unit tests for HostMemGovernor: /proc/meminfo & PSI parsing, hysteresis, and dynamic cap/trim actions. */
final class HostMemGovernorTest {
    private HostMemGovernorTest() {}

    static void run() {
        String mem = """
            MemTotal:       16384000 kB
            MemFree:          512000 kB
            MemAvailable:    1024000 kB
            SwapTotal:      16777216 kB
            SwapFree:        4194304 kB
            """;
        String psi = """
            some avg10=4.25 avg60=1.50 avg300=0.80 total=123456
            full avg10=0.10 avg60=0.05 avg300=0.01 total=1000
            """;
        HostMemGovernor.Sample s = HostMemGovernor.parse(mem, psi);
        assert s.memAvailMb() == 1000L && s.memTotalMb() == 16000L && s.swapUsedMb() == 12288L : s;
        assert Math.abs(s.psiAvg10() - 4.25) < 0.001 : s;

        // Hysteresis transitions
        assert HostMemGovernor.assess(HostMemGovernor.Level.NORMAL, 3000, 0.0) == HostMemGovernor.Level.NORMAL;
        assert HostMemGovernor.assess(HostMemGovernor.Level.NORMAL, 1200, 0.0) == HostMemGovernor.Level.TIGHT;
        assert HostMemGovernor.assess(HostMemGovernor.Level.TIGHT, 1800, 0.0) == HostMemGovernor.Level.TIGHT : "hysteresis holds until 2048 MiB";
        assert HostMemGovernor.assess(HostMemGovernor.Level.TIGHT, 2200, 0.0) == HostMemGovernor.Level.NORMAL;
        assert HostMemGovernor.assess(HostMemGovernor.Level.NORMAL, 4000, 3.0) == HostMemGovernor.Level.TIGHT : "PSI triggers TIGHT";
        assert HostMemGovernor.assess(HostMemGovernor.Level.TIGHT, 600, 0.0) == HostMemGovernor.Level.CRITICAL;
        assert HostMemGovernor.assess(HostMemGovernor.Level.NORMAL, 4000, 12.0) == HostMemGovernor.Level.CRITICAL : "high PSI triggers CRITICAL";

        // Action application: sets FileKnobs dynamic cap and notifies listeners without throwing
        List<HostMemGovernor.Level> seen = new ArrayList<>();
        HostMemGovernor.clearListenersForTest();
        HostMemGovernor.addListener(seen::add);
        try {
            HostMemGovernor.init();
            HostMemGovernor.apply(new HostMemGovernor.Sample(1100, 16384, 8000, 2.5));
            assert HostMemGovernor.level() == HostMemGovernor.Level.TIGHT;
            assert FileKnobs.dynamicCapMb == 128 : FileKnobs.dynamicCapMb;

            HostMemGovernor.apply(new HostMemGovernor.Sample(500, 16384, 12000, 12.0));
            assert HostMemGovernor.level() == HostMemGovernor.Level.CRITICAL;
            assert FileKnobs.dynamicCapMb == 64 : FileKnobs.dynamicCapMb;

            HostMemGovernor.apply(new HostMemGovernor.Sample(3000, 16384, 1000, 0.1));
            assert HostMemGovernor.level() == HostMemGovernor.Level.NORMAL;
            assert FileKnobs.dynamicCapMb == 0 : FileKnobs.dynamicCapMb;
            assert seen.equals(List.of(HostMemGovernor.Level.TIGHT, HostMemGovernor.Level.CRITICAL, HostMemGovernor.Level.NORMAL)) : seen;
        } finally {
            HostMemGovernor.clearListenersForTest();
            FileKnobs.setDynamicCapMb(0);
        }
    }
}
