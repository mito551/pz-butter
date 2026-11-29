package pzbutter;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * coreIsolate (Plan 33 H1, inspired by PZO's coreIsolate): on a Linux CPU with SMT, N physical cores are kept for the game and render
 * threads. Those threads run on one logical CPU of each reserved core; every other thread (GC and VM threads, mod and loader workers) is
 * kept off both logical CPUs of the reserved cores, so no background thread shares a reserved core's caches or execution ports.
 * A daemon thread rescans /proc/self/task twice a second and sets the affinity of each new thread once, by its class.
 * Pure cores (classify, topology, masks) are tested offline; the rest is the scan and the sched_setaffinity call. Never throws.
 */
final class CoreIsolate {
    private CoreIsolate() {}

    static final Guard guard = new Guard("coreIsolate");
    enum Kind { CRITICAL, PAUSE, BACKGROUND }

    /** Thread name (the kernel's 15-character comm, or the Java name) to its class. */
    static Kind classify(String name) {
        String n = name == null ? "" : name.trim();
        if (n.equals("main") || n.startsWith("MainThread") || n.startsWith("RenderThread") || n.startsWith("LightingThread")
                || n.startsWith("PZButter-frame-")) return Kind.CRITICAL;
        if (n.equals("VM Thread") || n.startsWith("GC Thread") || n.startsWith("G1 ") || n.startsWith("VM Periodic")) return Kind.PAUSE;
        return Kind.BACKGROUND;
    }

    /** The logical CPUs of one physical core, lowest index first. */
    record Core(int rank, List<Integer> cpus) {}

    /**
     * Cores from the CPU folders under sysRoot (devices/system/cpu): the thread-sibling lists group logical CPUs into cores; a core's rank is
     * its highest cpuinfo_max_freq (then the lowest index, so the same cores win on every start). Best-ranked first.
     */
    static List<Core> cores(Path cpuDir) {
        Map<String, List<Integer>> byCore = new HashMap<>();
        Map<String, Long> freq = new HashMap<>();
        try (var s = Files.list(cpuDir)) {
            for (Path p : (Iterable<Path>) s.filter(x -> x.getFileName().toString().matches("cpu\\d+")).sorted()::iterator) {
                int idx = Integer.parseInt(p.getFileName().toString().substring(3));
                String sib;
                try { sib = Files.readString(p.resolve("topology/thread_siblings_list")).trim(); }
                catch (Exception e) { continue; }
                byCore.computeIfAbsent(sib, k -> new ArrayList<>()).add(idx);
                long f = 0;
                try { f = Long.parseLong(Files.readString(p.resolve("cpufreq/cpuinfo_max_freq")).trim()); } catch (Exception e) { /* no cpufreq: equal */ }
                freq.merge(sib, f, Math::max);
            }
        } catch (Exception e) { return List.of(); }
        List<Map.Entry<String, List<Integer>>> es = new ArrayList<>(byCore.entrySet());
        es.sort((a, b) -> {
            int c = Long.compare(freq.get(b.getKey()), freq.get(a.getKey()));
            return c != 0 ? c : Integer.compare(a.getValue().get(0), b.getValue().get(0));
        });
        List<Core> out = new ArrayList<>();
        for (int i = 0; i < es.size(); i++) out.add(new Core(i, es.get(i).getValue()));
        return out;
    }

    /** The two masks: critical = the first logical CPU of each reserved core; background = all CPUs but every logical CPU of those cores. Null: not worth doing. */
    static BitSet[] masks(List<Core> cores, int reserve) {
        if (reserve < 1 || cores.size() <= reserve) return null;           // no core left for the rest
        boolean smt = false;
        for (Core c : cores) if (c.cpus().size() > 1) smt = true;
        if (!smt) return null;                                             // without SMT there is no sibling to keep clear
        BitSet crit = new BitSet(), rest = new BitSet(), reserved = new BitSet();
        for (int i = 0; i < cores.size(); i++) {
            Core c = cores.get(i);
            if (i < reserve) { crit.set(c.cpus().get(0)); for (int x : c.cpus()) reserved.set(x); }
            else for (int x : c.cpus()) rest.set(x);
        }
        return new BitSet[] { crit, rest };
    }

    // ---- the scan ----

    private static volatile boolean started;

    static void init() {
        guard.arm();
        if (!guard.on) return;
        String os = System.getProperty("os.name", "").toLowerCase();
        if (!os.contains("linux")) { guard.on = false; Log.say("coreIsolate off: not Linux"); return; }
        try {
            List<Core> cores = cores(Path.of("/sys/devices/system/cpu"));
            BitSet[] m = masks(cores, Settings.num("coreIsolateCores", 2, 1, 8));
            if (m == null) { guard.on = false; Log.say("coreIsolate off: no SMT, or no core left over (" + cores.size() + " cores)"); return; }
            MethodHandle set = setAffinityHandle();
            if (set == null) { guard.on = false; Log.say("coreIsolate off: sched_setaffinity not found"); return; }
            Log.say("coreIsolate: game and render on " + Cores.format(m[0]) + ", other threads on " + Cores.format(m[1]));
            start(Path.of("/proc/self/task"), m, (tid, mask) -> setAffinity(set, tid, mask));
        } catch (Throwable t) { guard.on = false; Log.say("coreIsolate off: " + t); }
    }

    interface Setter { boolean set(int tid, BitSet mask); }

    /** One pass: every thread not seen before gets its mask (critical, or the rest; the pause class and failures are left alone). Returns the number set. */
    static int scan(Path tasks, BitSet[] m, java.util.Set<Integer> done, Setter setter) {
        int n = 0;
        try (var s = Files.list(tasks)) {
            for (Path t : (Iterable<Path>) s::iterator) {
                int tid;
                try { tid = Integer.parseInt(t.getFileName().toString()); } catch (NumberFormatException e) { continue; }
                if (done.contains(tid)) continue;
                String name;
                try { name = Files.readString(t.resolve("comm")).trim(); } catch (Exception e) { continue; }   // the thread ended
                done.add(tid);
                Kind k = classify(name);
                if (k == Kind.PAUSE) continue;
                if (setter.set(tid, k == Kind.CRITICAL ? m[0] : m[1])) n++;
            }
        } catch (Exception e) { /* /proc unreadable: nothing this pass */ }
        return n;
    }

    private static void start(Path tasks, BitSet[] m, Setter setter) {
        if (started) return;
        started = true;
        java.util.Set<Integer> done = new java.util.HashSet<>();
        Thread t = new Thread(() -> {
            try {
                while (guard.on) { scan(tasks, m, done, setter); Thread.sleep(500); }
            } catch (Throwable e) { guard.on = false; Log.say("coreIsolate off: " + e); }
        }, "PZButter-coreIsolate");
        t.setDaemon(true);
        t.start();
    }

    private static MethodHandle setAffinityHandle() {
        var libc = Linker.nativeLinker().defaultLookup().find("sched_setaffinity");
        return libc.isEmpty() ? null : Linker.nativeLinker().downcallHandle(libc.get(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS));
    }

    private static boolean setAffinity(MethodHandle h, int tid, BitSet cpus) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment mask = a.allocate(128);
            for (int c = cpus.nextSetBit(0); c >= 0 && c < 1024; c = cpus.nextSetBit(c + 1))
                mask.setAtIndex(JAVA_LONG, c >>> 6, mask.getAtIndex(JAVA_LONG, c >>> 6) | (1L << (c & 63)));
            return (int) h.invokeExact(tid, 128L, mask) == 0;
        } catch (Throwable t) { return false; }
    }
}
