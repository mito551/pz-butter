package vp.perf;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

public class PacingTest {
    public static void main(String[] args) {
        T.near(Pacing.budgetMs(1000 / 60.0, 0, false), 10.333, 0.01, "0.62 of a 60 fps frame");
        T.near(Pacing.budgetMs(1000 / 60.0, 0, true), 8.0, 0.01, "stutter: 0.48");
        T.near(Pacing.budgetMs(1000 / 60.0, 1, false), 8.0, 0.01, "throttle 1: 0.48");
        T.near(Pacing.budgetMs(1000 / 60.0, 2, false), 6.0, 0.01, "throttle 2: 0.36");
        T.near(Pacing.budgetMs(50, 0, false), 12, 1e-9, "floor 30 fps, clamp 12");
        T.near(Pacing.budgetMs(1000 / 240.0, 2, true), 3.5, 1e-9, "clamp 3.5");
        T.check(Pacing.buildBudgetNs(4_000_000, 1.2, 5, false, 0) == 0, "1.2 ms left or less: nothing");
        T.check(Pacing.buildBudgetNs(4_000_000, 1.2, 5, false, Pacing.STARVE_TICKS) == 500_000, "starved: at least 0.5 ms");
        T.check(Pacing.buildBudgetNs(9_000_000, 9, 5, false, 0) == 6_000_000, "2/3 of what is left");
        T.check(Pacing.buildBudgetNs(9_000_000, 9, 2, true, 0) == 3_500_000, "flag and arg <= 2: at most 3.5 ms");
        T.check(Pacing.buildBudgetNs(1_000_000, 9, 5, false, 0) == 1_000_000, "never above Viewpoint's own");
        T.check(Pacing.buildBudgetNs(9_000_000, 1.5, 5, false, 0) == 1_000_000, "floor 0.5 ms; 2/3 of 1.5 = 1 ms");
        T.check(Pacing.installsAllowed(1.5, false) == 1 && Pacing.installsAllowed(4.6, false) == 6 && Pacing.installsAllowed(4.6, true) == 2 && Pacing.installsAllowed(3, false) == 2, "installs per call");
        Pacing.Tick t = new Pacing.Tick();
        T.check(t.enter(0) && !t.enter(1_999_999) && t.enter(2_000_001), "a tick starts more than 2 ms after the last");
        Deque<Integer> q = new ConcurrentLinkedDeque<>(List.of(1, 2, 3, 4, 5));
        ArrayDeque<Integer> held = new ArrayDeque<>();
        Pacing.hold(q, 2, held);
        T.check(List.copyOf(q).equals(List.of(1, 2)) && List.copyOf(held).equals(List.of(3, 4, 5)), "allowed items stay");
        q.poll(); q.poll(); q.add(6);   // two installed, one cooked meanwhile
        Pacing.putBack(q, held);
        T.check(List.copyOf(q).equals(List.of(3, 4, 5, 6)), "FIFO: held items stay ahead of items cooked meanwhile");
        System.out.println("PacingTest ok");
    }
}
