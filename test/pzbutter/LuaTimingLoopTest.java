package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** luaTiming with pz-luajit walks an event's handlers as Event.trigger does, also while they change the list. */
final class LuaTimingLoopTest {
    static void run() {
        List<String> seen = new ArrayList<>();
        ArrayList<String> list = new ArrayList<>(List.of("a", "b", "c"));
        LuaTiming.each(list, seen::add);
        assert seen.equals(List.of("a", "b", "c")) : seen;
        seen.clear();
        LuaTiming.each(list, x -> { seen.add(x); if (x.equals("a")) list.remove("a"); });
        assert seen.equals(List.of("a", "b", "c")) : "a handler that removes itself: " + seen;
        seen.clear();
        LuaTiming.each(list, x -> { seen.add(x); if (x.equals("b") && list.size() < 3) list.add("d"); });
        assert seen.equals(List.of("b", "c", "d")) : "a handler added meanwhile runs: " + seen;
        assert LuaTiming.dispatch(null, null, null) == null : "without luaTiming or pz-luajit the event goes its usual way";
    }
}
