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

    static void run() {
        disconnectPurgesAllConnectionMapsAndPlayerData();
        doubleDisconnectAndNullAreIdempotent();
        manyCyclesLeaveNothingStronglyHeld();
        System.out.println("ServerLeakTest ok");
    }

    static void disconnectPurgesAllConnectionMapsAndPlayerData() {
        Object c1 = new Object(), c2 = new Object(), p1 = new Object(), p2 = new Object();
        Map<Object, Object> a = new HashMap<>(), b = new HashMap<>(), players = new HashMap<>();
        a.put(c1, 1); a.put(c2, 2); b.put(c1, 1); b.put(c2, 2); players.put(p1, 1); players.put(p2, 2);
        LinkedList<Nz> nz = new LinkedList<>(List.of(new Nz(c1), new Nz(c2)));
        ServerLeakFixes.purge(c1, new Object[] {p1, null}, List.of(a, b), players, nz, null, e -> ((Nz) e).connection());
        assert !a.containsKey(c1) && a.containsKey(c2) && !b.containsKey(c1) && b.containsKey(c2);
        assert nz.size() == 1 && nz.get(0).connection() == c2;
        assert !players.containsKey(p1) && players.containsKey(p2);
    }

    static void doubleDisconnectAndNullAreIdempotent() {
        Object c = new Object();
        Map<Object, Object> a = new HashMap<>(Map.of(c, 1));
        for (int i = 0; i < 2; i++) ServerLeakFixes.purge(c, null, List.of(a), null, new LinkedList<>(), null, e -> null);
        ServerLeakFixes.purge(null, null, List.of(a), null, null, null, e -> null);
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
            ServerLeakFixes.purge(c, new Object[] {p}, List.of(a), players, nz, null, e -> ((Nz) e).connection());
        }
        assert a.isEmpty() && players.isEmpty() && nz.isEmpty();
        for (int i = 0; i < 20 && refs.stream().anyMatch(r -> r.get() != null); i++) { System.gc(); try { Thread.sleep(20); } catch (InterruptedException e) { break; } }
        assert refs.stream().allMatch(r -> r.get() == null);
    }
}
