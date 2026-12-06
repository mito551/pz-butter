package pzbutter;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

final class VpPacingTest {
    public static void main(String[] args) {
        VpT.near(VpPacing.budgetMs(1000 / 60.0, 0, false), 10.333, 0.01, "0.62 of a 60 fps frame");
        VpT.near(VpPacing.budgetMs(1000 / 60.0, 0, true), 8.0, 0.01, "stutter: 0.48");
        VpT.near(VpPacing.budgetMs(1000 / 60.0, 1, false), 8.0, 0.01, "throttle 1: 0.48");
        VpT.near(VpPacing.budgetMs(1000 / 60.0, 2, false), 6.0, 0.01, "throttle 2: 0.36");
        VpT.near(VpPacing.budgetMs(50, 0, false), 12, 1e-9, "floor 30 fps, clamp 12");
        VpT.near(VpPacing.budgetMs(1000 / 240.0, 2, true), 3.5, 1e-9, "clamp 3.5");
        VpT.check(VpPacing.buildBudgetNs(4_000_000, 1.2, 5, false, 0) == 0, "1.2 ms left or less: nothing");
        VpT.check(VpPacing.buildBudgetNs(4_000_000, 1.2, 5, false, VpPacing.STARVE_TICKS) == 500_000, "starved: at least 0.5 ms");
        VpT.check(VpPacing.buildBudgetNs(9_000_000, 9, 5, false, 0) == 6_000_000, "2/3 of what is left");
        VpT.check(VpPacing.buildBudgetNs(9_000_000, 9, 2, true, 0) == 3_500_000, "flag and arg <= 2: at most 3.5 ms");
        VpT.check(VpPacing.buildBudgetNs(1_000_000, 9, 5, false, 0) == 1_000_000, "never above Viewpoint's own");
        VpT.check(VpPacing.buildBudgetNs(9_000_000, 1.5, 5, false, 0) == 1_000_000, "floor 0.5 ms; 2/3 of 1.5 = 1 ms");
        VpT.check(VpPacing.installsAllowed(1.5, false) == 1 && VpPacing.installsAllowed(4.6, false) == 6 && VpPacing.installsAllowed(4.6, true) == 2 && VpPacing.installsAllowed(3, false) == 2, "installs per call");
        VpPacing.Tick t = new VpPacing.Tick();
        VpT.check(t.enter(0) && !t.enter(1_999_999) && t.enter(2_000_001), "a tick starts more than 2 ms after the last");
        Deque<Integer> q = new ConcurrentLinkedDeque<>(List.of(1, 2, 3, 4, 5));
        ArrayDeque<Integer> held = new ArrayDeque<>();
        VpPacing.hold(q, 2, held);
        VpT.check(List.copyOf(q).equals(List.of(1, 2)) && List.copyOf(held).equals(List.of(3, 4, 5)), "allowed items stay");
        q.poll(); q.poll(); q.add(6);   // two installed, one cooked meanwhile
        VpPacing.putBack(q, held);
        VpT.check(List.copyOf(q).equals(List.of(3, 4, 5, 6)), "FIFO: held items stay ahead of items cooked meanwhile");
        System.out.println("PacingTest ok");
    }
}
