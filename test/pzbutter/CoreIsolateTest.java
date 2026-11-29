package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;

final class CoreIsolateTest {
    private CoreIsolateTest() {}

    static void run() throws Exception {
        classes();
        topologyAndMasks();
        scanSetsEachThreadOnce();
        l3Domains();
        clampBytes();
    }

    static void classes() {
        assert CoreIsolate.classify("main") == CoreIsolate.Kind.CRITICAL;
        assert CoreIsolate.classify("RenderThread") == CoreIsolate.Kind.CRITICAL;
        assert CoreIsolate.classify("PZButter-frame-3") == CoreIsolate.Kind.CRITICAL;
        assert CoreIsolate.classify("GC Thread#2") == CoreIsolate.Kind.PAUSE;
        assert CoreIsolate.classify("VM Thread") == CoreIsolate.Kind.PAUSE;
        assert CoreIsolate.classify("ChunkSaveWorker") == CoreIsolate.Kind.BACKGROUND;
        assert CoreIsolate.classify(null) == CoreIsolate.Kind.BACKGROUND;
    }

    /** A fixture of 4 cores x 2 threads; core with siblings 2,3 has the highest frequency, then 6,7, then 0,1 and 4,5 (index order). */
    static Path fixture(Path root, int cpus, int[][] sib, long[] freq) throws Exception {
        for (int c = 0; c < cpus; c++) {
            Path d = Files.createDirectories(root.resolve("cpu" + c + "/topology"));
            Files.writeString(d.resolve("thread_siblings_list"), sib[c / 2][0] + "," + sib[c / 2][1] + "\n");
            if (freq != null) {
                Files.createDirectories(root.resolve("cpu" + c + "/cpufreq"));
                Files.writeString(root.resolve("cpu" + c + "/cpufreq/cpuinfo_max_freq"), freq[c / 2] + "\n");
            }
        }
        return root;
    }

    static void topologyAndMasks() throws Exception {
        Path root = Files.createTempDirectory("coreiso");
        fixture(root, 8, new int[][] { {0, 1}, {2, 3}, {4, 5}, {6, 7} }, new long[] { 4000, 4700, 4000, 4500 });
        List<CoreIsolate.Core> cores = CoreIsolate.cores(root);
        assert cores.size() == 4 : "four cores";
        assert cores.get(0).cpus().equals(List.of(2, 3)) && cores.get(1).cpus().equals(List.of(6, 7)) : "fastest first";
        assert cores.get(2).cpus().equals(List.of(0, 1)) && cores.get(3).cpus().equals(List.of(4, 5)) : "ties by index";
        BitSet[] m = CoreIsolate.masks(cores, 2);
        assert m[0].equals(bits(2, 6)) : "critical: one logical CPU of each reserved core, " + m[0];
        assert m[1].equals(bits(0, 1, 4, 5)) : "the rest: never a reserved core's CPU, " + m[1];
        assert CoreIsolate.masks(cores, 4) == null : "no core left for the rest";
        assert CoreIsolate.masks(cores, 0) == null;
        Path single = Files.createTempDirectory("coreiso1");
        for (int c = 0; c < 4; c++) { Files.createDirectories(single.resolve("cpu" + c + "/topology")); Files.writeString(single.resolve("cpu" + c + "/topology/thread_siblings_list"), c + "\n"); }
        assert CoreIsolate.masks(CoreIsolate.cores(single), 1) == null : "no SMT: nothing to keep clear";
    }

    static BitSet bits(int... xs) { BitSet b = new BitSet(); for (int x : xs) b.set(x); return b; }

    static void scanSetsEachThreadOnce() throws Exception {
        Path tasks = Files.createTempDirectory("coreisotasks");
        String[][] threads = { {"101", "main"}, {"102", "GC Thread#0"}, {"103", "ChunkSaveWorker"}, {"104", "RenderThread"} };
        for (String[] t : threads) { Path d = Files.createDirectories(tasks.resolve(t[0])); Files.writeString(d.resolve("comm"), t[1] + "\n"); }
        BitSet crit = bits(2, 6), rest = bits(0, 1, 4, 5);
        java.util.Map<Integer, BitSet> set = new java.util.TreeMap<>();
        java.util.Set<Integer> done = new java.util.HashSet<>();
        int n = CoreIsolate.scan(tasks, new BitSet[] { crit, rest }, done, (tid, kind, mask) -> { set.put(tid, mask); return true; });
        assert n == 3 && set.size() == 3 : "game, render and the worker; the GC thread is left alone: " + set;
        assert set.get(101) == crit && set.get(104) == crit && set.get(103) == rest : "masks by class";
        assert CoreIsolate.scan(tasks, new BitSet[] { crit, rest }, done, (tid, kind, mask) -> { set.put(tid + 1000, mask); return true; }) == 0 : "a thread already seen is not set again";
        Files.createDirectories(tasks.resolve("105")); Files.writeString(tasks.resolve("105/comm"), "late\n");
        assert CoreIsolate.scan(tasks, new BitSet[] { crit, rest }, done, (tid, kind, mask) -> true) == 1 : "a new thread is picked up";
    }

    /** Two L3 domains of two cores each; the fastest core is in the second one. */
    static void l3Domains() throws Exception {
        Path root = Files.createTempDirectory("coreisol3");
        int[][] sib = { {0, 1}, {2, 3}, {4, 5}, {6, 7} };
        fixture(root, 8, sib, new long[] { 4000, 4000, 4700, 4500 });
        for (int c = 0; c < 8; c++) {
            Path d = Files.createDirectories(root.resolve("cpu" + c + "/cache/index3"));
            Files.writeString(d.resolve("shared_cpu_list"), c < 4 ? "0-3\n" : "4-7\n");
        }
        List<CoreIsolate.Core> cores = CoreIsolate.cores(root);
        assert cores.get(0).cpus().equals(List.of(4, 5)) && cores.get(0).l3().equals("4-7") : "best core, its domain";
        BitSet[] free = CoreIsolate.masks(cores, 3);
        assert free[0].equals(bits(4, 6, 0)) : "without the rule the third core comes from the other domain: " + free[0];
        BitSet[] same = CoreIsolate.masks(cores, 3, true);
        assert same[0].equals(bits(4, 6)) : "with it, only the best domain's two cores: " + same[0];
        assert same[1].equals(bits(0, 1, 2, 3)) : "the other domain is the background's: " + same[1];
    }

    static void clampBytes() {
        byte[] b = CoreIsolate.schedAttr(819, -1);
        var bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assert b.length == 56 && bb.getInt(0) == 56 && bb.getInt(4) == 0 : "size and policy";
        assert bb.getLong(8) == (0x08 | 0x10 | 0x20) : "keep the policy, set the minimum only";
        assert bb.getInt(48) == 819 && bb.getInt(52) == 0;
        bb = java.nio.ByteBuffer.wrap(CoreIsolate.schedAttr(-1, 307)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assert bb.getLong(8) == (0x08 | 0x10 | 0x40) && bb.getInt(52) == 307 : "the maximum only";
        assert CoreIsolate.setattrNumber("amd64") == 314 && CoreIsolate.setattrNumber("aarch64") == 274 && CoreIsolate.setattrNumber("riscv64") == -1;
    }
}
