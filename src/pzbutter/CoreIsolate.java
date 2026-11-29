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
 * coreIsolateClamp replaces the masks with utilization clamps (sched_setattr: game and render threads at least 80 % utilization, background
 * threads at most 30 %), which the scheduler honours on any CPU with or without SMT; coreIsolateL3 keeps the reserved cores inside one L3 cache
 * domain (a multi-CCD CPU). The pure cores (classify, topology, masks, the sched_attr bytes) are tested offline; the rest is the scan and the
 * syscalls. Never throws.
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
    record Core(int rank, List<Integer> cpus, String l3) {}

    /**
     * Cores from the CPU folders under sysRoot (devices/system/cpu): the thread-sibling lists group logical CPUs into cores; a core's rank is
     * its highest cpuinfo_max_freq (then the lowest index, so the same cores win on every start). Best-ranked first.
     */
    static List<Core> cores(Path cpuDir) {
        Map<String, List<Integer>> byCore = new HashMap<>();
        Map<String, Long> freq = new HashMap<>();
        Map<String, String> l3 = new HashMap<>();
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
                try { l3.putIfAbsent(sib, Files.readString(p.resolve("cache/index3/shared_cpu_list")).trim()); } catch (Exception e) { l3.putIfAbsent(sib, ""); }
            }
        } catch (Exception e) { return List.of(); }
        List<Map.Entry<String, List<Integer>>> es = new ArrayList<>(byCore.entrySet());
        es.sort((a, b) -> {
            int c = Long.compare(freq.get(b.getKey()), freq.get(a.getKey()));
            return c != 0 ? c : Integer.compare(a.getValue().get(0), b.getValue().get(0));
        });
        List<Core> out = new ArrayList<>();
        for (int i = 0; i < es.size(); i++) out.add(new Core(i, es.get(i).getValue(), l3.getOrDefault(es.get(i).getKey(), "")));
        return out;
    }

    /** The two masks: critical = the first logical CPU of each reserved core; background = all CPUs but every logical CPU of those cores. Null: not worth doing. */
    static BitSet[] masks(List<Core> cores, int reserve) { return masks(cores, reserve, false); }

    /** sameL3: the reserved cores come from the best core's L3 domain only (fewer if the domain has fewer; the rest of the CPU is the background's). */
    static BitSet[] masks(List<Core> cores, int reserve, boolean sameL3) {
        if (sameL3 && !cores.isEmpty()) {
            String dom = cores.get(0).l3();
            int inDomain = 0;
            for (Core c : cores) if (c.l3().equals(dom)) inDomain++;
            if (!dom.isEmpty()) reserve = Math.min(reserve, inDomain);
            List<Core> ordered = new ArrayList<>();                         // the domain's cores first, in rank order, then the others
            for (Core c : cores) if (c.l3().equals(dom)) ordered.add(c);
            for (Core c : cores) if (!c.l3().equals(dom)) ordered.add(c);
            cores = ordered;
        }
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
            if (Settings.flag("coreIsolateClamp")) {
                MethodHandle sys = syscallHandle();
                long nr = setattrNumber(System.getProperty("os.arch", ""));
                if (sys == null || nr < 0) { guard.on = false; Log.say("coreIsolate off: sched_setattr is not available here"); return; }
                Log.say("coreIsolate: utilization clamps, game and render at least " + CLAMP_MIN + "/1024, other threads at most " + CLAMP_MAX + "/1024");
                start(Path.of("/proc/self/task"), null, (tid, kind, mask) -> setClamp(sys, nr, tid, kind));
                return;
            }
            BitSet[] m = masks(cores, Settings.num("coreIsolateCores", 2, 1, 8), Settings.flag("coreIsolateL3"));
            if (m == null) { guard.on = false; Log.say("coreIsolate off: no SMT, or no core left over (" + cores.size() + " cores)"); return; }
            MethodHandle set = setAffinityHandle();
            if (set == null) { guard.on = false; Log.say("coreIsolate off: sched_setaffinity not found"); return; }
            Log.say("coreIsolate: game and render on " + Cores.format(m[0]) + ", other threads on " + Cores.format(m[1]));
            start(Path.of("/proc/self/task"), m, (tid, kind, mask) -> setAffinity(set, tid, mask));
        } catch (Throwable t) { guard.on = false; Log.say("coreIsolate off: " + t); }
    }

    /** mask: the affinity for the class, or null in clamp mode (the setter then sets the class's utilization clamp). */
    interface Setter { boolean set(int tid, Kind kind, BitSet mask); }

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
                if (setter.set(tid, k, m == null ? null : k == Kind.CRITICAL ? m[0] : m[1])) n++;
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

    // ---- utilization clamps ----

    static final int CLAMP_MIN = 819, CLAMP_MAX = 307;   // 80 % and 30 % of 1024

    /** The syscall number of sched_setattr on this architecture, or -1. */
    static long setattrNumber(String arch) {
        return switch (arch) { case "amd64", "x86_64" -> 314; case "aarch64", "arm64" -> 274; default -> -1; };
    }

    /**
     * struct sched_attr (56 bytes, little endian): size, policy, flags(u64), nice, priority, runtime, deadline, period, util_min, util_max.
     * The policy and its parameters are kept (SCHED_FLAG_KEEP_ALL); only the clamps named by a non-negative value are set.
     */
    static byte[] schedAttr(int utilMin, int utilMax) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(56).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        long flags = 0x08 | 0x10;                         // KEEP_POLICY | KEEP_PARAMS
        if (utilMin >= 0) flags |= 0x20;                  // UTIL_CLAMP_MIN
        if (utilMax >= 0) flags |= 0x40;                  // UTIL_CLAMP_MAX
        b.putInt(0, 56).putInt(4, 0).putLong(8, flags);
        b.putInt(48, Math.max(0, utilMin)).putInt(52, Math.max(0, utilMax));
        return b.array();
    }

    private static MethodHandle syscallHandle() {
        var f = Linker.nativeLinker().defaultLookup().find("syscall");
        return f.isEmpty() ? null : Linker.nativeLinker().downcallHandle(f.get(),
            FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_INT, ADDRESS, JAVA_INT), Linker.Option.firstVariadicArg(1));
    }

    private static boolean setClamp(MethodHandle sys, long nr, int tid, Kind kind) {
        byte[] attr = kind == Kind.CRITICAL ? schedAttr(CLAMP_MIN, -1) : schedAttr(-1, CLAMP_MAX);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment seg = a.allocate(56);
            MemorySegment.copy(attr, 0, seg, java.lang.foreign.ValueLayout.JAVA_BYTE, 0, 56);
            return (long) sys.invokeExact(nr, tid, seg, 0) == 0;
        } catch (Throwable t) { return false; }
    }
}
