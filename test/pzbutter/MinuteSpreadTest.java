package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** luaMinuteSpread: order, budget, and what runs early. */
public final class MinuteSpreadTest {
    private MinuteSpreadTest() {}

    public static void run() {
        boolean was = MinuteSpread.guard.on;
        try {
            MinuteSpread.guard.on = true;
            assert MinuteSpread.spreads("EveryOneMinute") && MinuteSpread.spreads("EveryTenMinutes") && !MinuteSpread.spreads("OnTick") : "only the two";
            List<String> log = new ArrayList<>();
            long[] now = {0};
            MinuteSpread.reset();
            for (String n : List.of("a", "b", "c", "d")) MinuteSpread.add("EveryOneMinute", () -> { log.add(n); now[0] += 1_000_000; });   // 1 ms each
            MinuteSpread.frameEnd(1_500_000, () -> now[0]);
            assert log.equals(List.of("a", "b")) : "two fit 1.5 ms: " + log;
            MinuteSpread.frameEnd(0, () -> now[0]);
            assert log.equals(List.of("a", "b", "c")) : "at least one a frame: " + log;
            MinuteSpread.add("EveryTenMinutes", () -> log.add("ten"));
            MinuteSpread.runAll("EveryOneMinute");
            assert log.equals(List.of("a", "b", "c", "d")) && MinuteSpread.waiting() == 1 : "the event comes again: only its own rest runs: " + log;
            MinuteSpread.add("EveryOneMinute", () -> { throw new IllegalStateException("handler"); });
            MinuteSpread.add("EveryOneMinute", () -> log.add("after"));
            MinuteSpread.runAll(null);
            assert log.equals(List.of("a", "b", "c", "d", "ten", "after")) && MinuteSpread.waiting() == 0 : "a save runs all, an error stops nobody: " + log;
        } finally { MinuteSpread.reset(); MinuteSpread.guard.rearm(); MinuteSpread.guard.on = was; }
    }
}
