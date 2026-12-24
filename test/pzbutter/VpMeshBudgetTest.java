package pzbutter;

import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentLinkedQueue;

/** ZF 12.1: the queue shaping keeps order, hands out by budget, and gives everything back when switched off. */
final class VpMeshBudgetTest {
    static void run() {
        var q = new ConcurrentLinkedQueue<Object>();
        var held = new ArrayDeque<Object>();
        for (int i = 0; i < 100; i++) q.add(i);
        // 1 ms per install, 100 waiting: the 5 ms budget lets 5 through
        int n = VpMeshBudget.shape(q, held, 1_000_000, false);
        check(n == 5 && q.size() == 5 && held.size() == 95, "5 of 100: " + n);
        check((int) q.poll() == 0 && (int) q.poll() == 1, "oldest first");
        q.clear();
        // 20 waiting: the 3 ms budget lets 3 through; the ones held come before new arrivals
        held.clear(); for (int i = 0; i < 20; i++) held.add(i);
        q.add(99);
        n = VpMeshBudget.shape(q, held, 1_000_000, false);
        check(n == 3 && (int) q.poll() == 0 && (int) q.poll() == 1 && (int) q.poll() == 2 && q.isEmpty() && held.size() == 18 && (int) held.peekLast() == 99, "held first, newcomers behind");
        // a slow install still lets one through; a fast one lets everything through
        held.clear(); q.clear(); for (int i = 0; i < 4; i++) q.add(i);
        check(VpMeshBudget.shape(q, held, 50_000_000, false) == 1 && held.size() == 3, "at least one");
        q.clear(); held.clear(); for (int i = 0; i < 4; i++) q.add(i);
        check(VpMeshBudget.shape(q, held, 100, false) == 4 && held.isEmpty() && q.size() == 4, "all fit");
        // switched off: all back
        q.clear(); held.clear(); for (int i = 0; i < 30; i++) held.add(i);
        check(VpMeshBudget.shape(q, held, 1_000_000, true) == 30 && held.isEmpty() && (int) q.peek() == 0, "all back");
        q.clear();
        check(VpMeshBudget.shape(q, held, 1_000_000, false) == 0 && q.isEmpty() && held.isEmpty(), "nothing waits: nothing handed back, nothing thrown");
        check(VpMeshBudget.line(0, 0, 0, 0) == null, "nothing installed: no line");
        check("mesh drain jobs=12 deferred_frames=3 max_ms=4.5 max_pending=50".equals(VpMeshBudget.line(12, 3, 4_500_000, 50)), "the line");
        System.out.println("ok vpMeshBudget");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
