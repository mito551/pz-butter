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
    }

    static void layout() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(12);
            Nvml.pack(st, 1);
            assert Nvml.modeOf(st) == 1 && st.get(java.lang.foreign.ValueLayout.JAVA_INT, 0) == 0 && st.get(java.lang.foreign.ValueLayout.JAVA_INT, 8) == 0 : "{current, mode, supported}";
        }
    }

    static Reflex.Mode fake(String name, Integer read, boolean ok, List<String> log) {
        return new Reflex.Mode() {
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
        var saved = Reflex.modes;
        boolean was = Reflex.boostGuard.on;
        try {
            List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
            Reflex.modes = List.of(fake("A", null, false, log), fake("B", 0, true, log));
            Reflex.boostGuard.on = true; Reflex.boosted = false;
            Reflex.enterWorld();
            waitFor(() -> Reflex.boosted);
            assert Reflex.boosted && log.equals(List.of("A:read", "B:read", "B:write1")) : "falls through to the second: " + log;
            Reflex.exitWorld();
            waitFor(() -> !Reflex.boosted);
            assert !Reflex.boosted && log.get(log.size() - 1).equals("B:write0") : "restored through B: " + log;
            // no backend reads: the key switches itself off
            Reflex.modes = List.of(fake("A", null, false, log), fake("B", null, false, log));
            Reflex.boostGuard.on = true; Reflex.boosted = false;
            Reflex.enterWorld();
            waitFor(() -> !Reflex.boostGuard.on);
            assert !Reflex.boostGuard.on && !Reflex.boosted : "off when nothing reads";
        } finally { Reflex.modes = saved; Reflex.boostGuard.on = was; Reflex.boosted = false; }
    }
}
