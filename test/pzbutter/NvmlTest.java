package pzbutter;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

final class NvmlTest {
    private NvmlTest() {}

    static void run() throws Exception {
        layout();
        fallbackOrder();
        boostGate();
        gpuFeedFit();
    }

    static void boostGate() {
        var g = new ReflexBoost.BoostGate();
        long s = 1_000_000_000L;
        assert !g.next(5, 16.7, 0) : "light scene: no hold";
        assert g.next(14, 16.7, s) : "above 70 %: hold";
        assert g.next(10, 16.7, 2 * s) : "between 50 and 70: unchanged";
        assert g.next(5, 16.7, 3 * s) && g.next(5, 16.7, 4 * s) : "under 50 for less than 2 s: still held";
        assert !g.next(5, 16.7, 5 * s + 1) : "2 s under 50: released";
        assert g.next(-1, 16.7, 6 * s) == g.hold : "no sample keeps it";
        g.next(14, 16.7, 7 * s); g.next(5, 16.7, 8 * s); g.next(10, 16.7, 9 * s);
        assert g.next(5, 16.7, 10 * s) : "a mid sample restarts the 2 s";
    }

    static void gpuFeedFit() {
        var f = new GpuFeed.Fit();
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < 400; i++) {
            double d = 500 + r.nextInt(4000), b = r.nextInt(6);
            f.add(d, b, 0.0012 * d + 0.9 * b + 2.0);
        }
        double p = f.predict(3000, 2);
        assert Math.abs(p - (3.6 + 1.8 + 2.0)) < 0.2 : "RLS recovers a linear GPU cost: " + p;
    }

    static void layout() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(12);
            Nvml.pack(st, 1);
            assert Nvml.modeOf(st) == 1 && st.get(java.lang.foreign.ValueLayout.JAVA_INT, 0) == 0 && st.get(java.lang.foreign.ValueLayout.JAVA_INT, 8) == 0 : "{current, mode, supported}";
        }
    }

    static ReflexBoost.Mode fake(String name, Integer read, boolean ok, List<String> log) {
        return new ReflexBoost.Mode() {
            public Integer read() { log.add(name + ":read"); return read; }
            public boolean write(int m) { log.add(name + ":write" + m); return ok; }
            public String name() { return name; }
        };
    }

    static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
        for (int i = 0; i < 200 && !c.getAsBoolean(); i++) Thread.sleep(10);
    }

    /** NVML missing: the next backend is used, and the restore goes through the one that read the mode. */
    static void fallbackOrder() throws Exception {
        var saved = ReflexBoost.modes;
        boolean was = ReflexBoost.guard.on;
        try {
            List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
            ReflexBoost.modes = List.of(fake("A", null, false, log), fake("B", 0, true, log));
            ReflexBoost.guard.on = true; ReflexBoost.boosted = false;
            ReflexBoost.enterWorld();
            waitFor(() -> ReflexBoost.boosted);
            assert ReflexBoost.boosted && log.equals(List.of("A:read", "B:read", "B:write1")) : "falls through to the second: " + log;
            ReflexBoost.exitWorld();
            // restoreNow clears boosted before it writes the mode back: wait for the write too (C-166: the check raced the write)
            waitFor(() -> !ReflexBoost.boosted && !log.isEmpty() && log.get(log.size() - 1).equals("B:write0"));
            assert !ReflexBoost.boosted && log.get(log.size() - 1).equals("B:write0") : "restored through B: " + log;
            // no backend reads: the key switches itself off
            ReflexBoost.modes = List.of(fake("A", null, false, log), fake("B", null, false, log));
            ReflexBoost.guard.on = true; ReflexBoost.boosted = false;
            ReflexBoost.enterWorld();
            waitFor(() -> !ReflexBoost.guard.on);
            assert !ReflexBoost.guard.on && !ReflexBoost.boosted : "off when nothing reads";
        } finally { ReflexBoost.modes = saved; ReflexBoost.guard.on = was; ReflexBoost.boosted = false; }
    }
}
