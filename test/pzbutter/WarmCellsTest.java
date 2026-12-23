package pzbutter;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** serverWarmCells: which areas stay, for how long, and how many. */
public final class WarmCellsTest {
    private WarmCellsTest() {}

    public static void run() {
        String a = "a", b = "b", c = "c";
        List<String> all = List.of(a, b, c);
        Set<String> near = new HashSet<>(all);
        IdentityHashMap<String, Long> last = new IdentityHashMap<>();
        assert WarmCells.keep(last, all, near::contains, 0, 100, 2).isEmpty() : "near ones need no help";
        near.remove(a);
        assert WarmCells.keep(last, all, near::contains, 10, 100, 2).equals(List.of(a)) : "just left";
        near.remove(b);
        near.remove(c);
        assert WarmCells.keep(last, all, near::contains, 20, 100, 9).size() == 3;
        List<String> two = WarmCells.keep(last, all, near::contains, 20, 100, 2);
        assert two.size() == 2 && !two.contains(a) : "the ones left last: " + two;
        assert WarmCells.keep(last, all, near::contains, 100, 100, 9).size() == 2 : "a is over";
        assert WarmCells.keep(last, List.of(c), near::contains, 105, 100, 9).equals(List.of(c)) && !last.containsKey(b) : "an unloaded area is forgotten";
        assert WarmCells.keep(last, all, near::contains, 106, 100, 9).equals(List.of(c)) : "one that nobody was near is not kept";
    }
}
