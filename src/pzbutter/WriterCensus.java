package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * devWriterCensus (C-191): the dynamic half of the instance-field audit. {@code census-writers.txt} names the methods (class|method, every
 * overload) that write the 240 entity-update fields the static walk could not clear ({@code InstanceChains}). With the key on, each of
 * them counts a hit at entry, split into hits on a frame worker thread and hits elsewhere. A writer no worker ever reaches in a long S6
 * run with {@code entityUpdateParallel} on is {@code writer-unreached} with that run as the evidence; a writer a worker reaches is a race
 * to fix with a lock or a per-worker copy. Diagnostic only: hooks never throw, nothing changes but the counts, and the table is written
 * to {@code Zomboid/pzbutter/writer-census.txt} every 30 s and at exit.
 */
public final class WriterCensus {
    private WriterCensus() {}

    static final String SELF = "pzbutter/WriterCensus";
    /** Class (internal name) to the names of its writer methods. */
    static final Map<String, Set<String>> LIST = load();
    private static final Map<String, LongAdder> WORKER = new ConcurrentHashMap<>(), OTHER = new ConcurrentHashMap<>();
    private static volatile boolean started;

    /**
     * Listed writers a worker may enter without a race, with the reason (checked against the game's code and our rewrites; R-213, 2026-12-08:
     * the census counts entries, not writes). A worker hit on any other listed writer is a race to fix.
     */
    static final Map<String, String> GUARDED = Map.of(
        "IsoMovingObject.ensureOnTile", "a hazard call ends the batch task before the cell-list removal (PostRewrites), the rest are the zombie's own fields",
        "PathfindNative.cancelRequest", "synchronized by the request lock (PipeRewrites.NATIVE_REQUESTS)",
        "NetworkZombieSimulator.addExtraUpdate", "returns at once outside multiplayer, writes nothing");

    private static Map<String, Set<String>> load() {
        Map<String, Set<String>> m = new TreeMap<>();
        try (var in = WriterCensus.class.getResourceAsStream("/pzbutter/census-writers.txt")) {
            if (in == null) return m;
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                int bar = line.indexOf('|');
                if (bar > 0) m.computeIfAbsent(line.substring(0, bar), k -> new java.util.TreeSet<>()).add(line.substring(bar + 1).trim());
            }
        } catch (java.io.IOException e) { /* an empty list: nothing is hooked */ }
        return m;
    }

    /** At a writer's entry. */
    public static void hit(String who) {
        try {
            String n = Thread.currentThread().getName();
            (n.startsWith("PZButter-frame-") ? WORKER : OTHER).computeIfAbsent(who, k -> new LongAdder()).increment();
            if (!started) start();
        } catch (Throwable t) { /* hooks never throw */ }
    }

    private static synchronized void start() {
        if (started) return;
        started = true;
        Runtime.getRuntime().addShutdownHook(new Thread(WriterCensus::dump, "pzb-writer-census-exit"));
        Thread t = new Thread(() -> {
            while (true) {
                try { Thread.sleep(30_000); } catch (InterruptedException e) { return; }
                dump();
            }
        }, "pzb-writer-census");
        t.setDaemon(true);
        t.start();
    }

    static String table() {
        int total = 0;
        for (Set<String> s : LIST.values()) total += s.size();
        StringBuilder sb = new StringBuilder();
        TreeMap<String, long[]> rows = new TreeMap<>();
        WORKER.forEach((k, v) -> rows.computeIfAbsent(k, x -> new long[2])[0] = v.sum());
        OTHER.forEach((k, v) -> rows.computeIfAbsent(k, x -> new long[2])[1] = v.sum());
        int byWorker = 0, races = 0;
        for (var en : rows.entrySet()) if (en.getValue()[0] > 0) { byWorker++; if (!GUARDED.containsKey(en.getKey())) races++; }
        sb.append("writers listed ").append(total).append(", reached by a frame worker ").append(byWorker).append(" (").append(races).append(" unguarded = races), reached only elsewhere ")
            .append(rows.size() - byWorker).append(", never reached ").append(Math.max(0, total - rows.size())).append('\n');
        sb.append("# writer | worker hits | other hits (an unguarded worker hit is a race to fix; none in a long run = writer-unreached; guarded: reason)\n");
        rows.forEach((k, r) -> {
            sb.append(k).append(" | ").append(r[0]).append(" | ").append(r[1]);
            if (r[0] > 0 && GUARDED.containsKey(k)) sb.append(" | guarded: ").append(GUARDED.get(k));
            sb.append('\n');
        });
        return sb.toString();
    }

    static void dump() {
        try {
            java.nio.file.Files.writeString(Dirs.out("writer-census.txt").toPath(), table());
        } catch (Throwable t) { /* diagnostic only */ }
    }

    /** Class-load rewrite: every method named in the list gets a hit call at its start; null when the class has none of them. */
    static byte[] rewrite(byte[] cf, ClassLoader loader) {
        var model = ClassFile.of().parse(cf);
        String cls = model.thisClass().asInternalName();
        Set<String> names = LIST.get(cls);
        if (names == null) return pzbutter.Miss.because("WriterCensus.rewrite: names == null");
        int[] done = new int[1];
        byte[] out = FastTransform.classFile(loader).transformClass(model, (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent() && names.contains(mm.methodName().stringValue())) {
                String who = cls.substring(cls.lastIndexOf('/') + 1) + "." + mm.methodName().stringValue();
                cb.transformMethod(mm, (mb, el) -> {
                    if (!(el instanceof CodeModel code)) { mb.with(el); return; }
                    done[0]++;
                    mb.transformCode(code, new CodeTransform() {
                        @Override public void atStart(CodeBuilder b) { b.ldc(who).invokestatic(java.lang.constant.ClassDesc.ofInternalName(SELF), "hit", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String)); }
                        @Override public void accept(CodeBuilder b, CodeElement ce) { b.with(ce); }
                    });
                });
                return;
            }
            cb.with(e);
        });
        return done[0] > 0 ? out : null;
    }
}
