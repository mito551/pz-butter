package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.lang.ref.WeakReference;

/** serverDisconnectLeakFix: oracle (target gone from every table, others kept) and probe (100 cycles end at size 0, nothing strongly held). */
public final class ServerLeakTest {
    record Nz(Object connection) {}

    static void run() throws Exception {
        disconnectPurgesAllConnectionMapsAndPlayerData();
        doubleDisconnectAndNullAreIdempotent();
        manyCyclesLeaveNothingStronglyHeld();
        workerExitEndsDeflater();
        sendLargeAreaRewriteRemovesGlobalPoolClear();
        System.out.println("ServerLeakTest ok");
    }

    static void disconnectPurgesAllConnectionMapsAndPlayerData() {
        Object c1 = new Object(), c2 = new Object(), p1 = new Object(), p2 = new Object();
        Map<Object, Object> a = new HashMap<>(), b = new HashMap<>(), players = new HashMap<>();
        a.put(c1, 1); a.put(c2, 2); b.put(c1, 1); b.put(c2, 2); players.put(p1, 1); players.put(p2, 2);
        LinkedList<Nz> nz = new LinkedList<>(List.of(new Nz(c1), new Nz(c2)));
        ServerLeakFixes.purge(c1, List.of(a, b), nz, null, e -> ((Nz) e).connection());
        ServerLeakFixes.purgePlayer(p1, players);
        assert !a.containsKey(c1) && a.containsKey(c2) && !b.containsKey(c1) && b.containsKey(c2);
        assert nz.size() == 1 && nz.get(0).connection() == c2;
        assert !players.containsKey(p1) && players.containsKey(p2);
    }

    static void doubleDisconnectAndNullAreIdempotent() {
        Object c = new Object();
        Map<Object, Object> a = new HashMap<>(Map.of(c, 1));
        for (int i = 0; i < 2; i++) ServerLeakFixes.purge(c, List.of(a), new LinkedList<>(), null, e -> null);
        ServerLeakFixes.purge(null, List.of(a), null, null, e -> null);
        ServerLeakFixes.purgePlayer(null, a);
        ServerLeakFixes.purgePlayer(c, null);
        assert a.isEmpty();
    }

    static void manyCyclesLeaveNothingStronglyHeld() {
        Map<Object, Object> a = new HashMap<>(), players = new HashMap<>();
        LinkedList<Nz> nz = new LinkedList<>();
        List<WeakReference<Object>> refs = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            Object c = new Object(), p = new Object();
            refs.add(new WeakReference<>(c)); refs.add(new WeakReference<>(p));
            a.put(c, 1); players.put(p, 1); nz.add(new Nz(c));
            ServerLeakFixes.purge(c, List.of(a), nz, null, e -> ((Nz) e).connection());
            ServerLeakFixes.purgePlayer(p, players);
        }
        assert a.isEmpty() && players.isEmpty() && nz.isEmpty();
        for (int i = 0; i < 20 && refs.stream().anyMatch(r -> r.get() != null); i++) { System.gc(); try { Thread.sleep(20); } catch (InterruptedException e) { break; } }
        assert refs.stream().allMatch(r -> r.get() == null);
    }

    static final class Worker { final java.util.zip.Deflater compressor = new java.util.zip.Deflater(); }

    static void workerExitEndsDeflater() {
        boolean was = ServerLeakFixes.guard.on;
        try {
            Worker w = new Worker();
            ServerLeakFixes.guard.on = false;
            ServerLeakFixes.endWorkerDeflater(w);
            w.compressor.deflate(new byte[8]);      // key off: stock, the deflater is still open
            ServerLeakFixes.guard.on = true;
            ServerLeakFixes.endWorkerDeflater(w);
            boolean threw = false;
            try { w.compressor.deflate(new byte[8]); } catch (IllegalStateException e) { threw = true; }   // JDK 25: "Deflater has been closed"
            assert threw;
            int fails = ServerLeakFixes.guard.failures();
            ServerLeakFixes.endWorkerDeflater(w);   // twice: no throw
            assert ServerLeakFixes.guard.failures() == fails : "a second end() is not a failure";
        } finally { ServerLeakFixes.guard.on = was; }
    }

    static void sendLargeAreaRewriteRemovesGlobalPoolClear() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(ServerLeakFixes.WORKER + ".class")) { in = s.readAllBytes(); }
        byte[] out = ServerLeakFixes.stripFreeBuffersClear(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        var m = java.lang.classfile.ClassFile.of().parse(out);
        for (var mm : m.methods()) if (mm.methodName().equalsString("sendLargeArea"))
            for (var e : mm.code().get().elementList())
                assert !(e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("clear") && i.owner().asInternalName().equals("java/util/concurrent/ConcurrentLinkedQueue")) : "pool still cleared";
        assert java.lang.classfile.ClassFile.of().verify(out).isEmpty() : java.lang.classfile.ClassFile.of().verify(out);
        var q = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        for (int i = 0; i < 40; i++) q.add(i);
        ServerLeakFixes.trimPool(q);
        assert q.size() == ServerLeakFixes.POOL_KEEP : q.size();
        assert ServerLeakFixes.stripFreeBuffersClear(out, ClassLoader.getSystemClassLoader()) == null;   // already stripped
        assert ServerLeakFixes.stripFreeBuffersClear(in, ClassLoader.getSystemClassLoader()) != null;
    }
}
