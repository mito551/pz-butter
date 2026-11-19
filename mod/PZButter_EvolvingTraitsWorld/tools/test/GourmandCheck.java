import etw.perf.Gourmand;
import java.util.List;

/**
 * ETW-4 filter check: only Food that is marked, heating or cookable is a candidate.
 * Run: java -ea -cp tools/java/out:<game>/projectzomboid.jar tools/test/GourmandCheck.java
 */
public class GourmandCheck {
    static final class Item {
        final String name;
        final boolean food, marked, heating, cookable;
        Item(String n, boolean f, boolean m, boolean h, boolean c) { name = n; food = f; marked = m; heating = h; cookable = c; }
    }

    public static void main(String[] args) {
        Item[] items = {
            new Item("marked-food", true, true, false, false),   // in: marked
            new Item("heating-food", true, false, true, false),  // in: heating
            new Item("cookable-food", true, false, false, true),  // in: cookable
            new Item("boring-food", true, false, false, false),   // out: nothing matters
            new Item("hot-weapon", false, false, true, true),    // out: not Food
            new Item("marked-drink", false, true, false, false),  // out: not Food
            new Item("all-food", true, true, true, true),        // in: once, not twice
        };
        List<Object> got = Gourmand.filter(new Gourmand.Items() {
            public int count() { return items.length; }
            public Object at(int i) { return items[i]; }
            public boolean isFood(Object it) { return ((Item) it).food; }
            public boolean isMarked(Object it) { return ((Item) it).marked; }
            public boolean isHeating(Object it) { return ((Item) it).heating; }
            public boolean isCookable(Object it) { return ((Item) it).cookable; }
        });
        assert got.size() == 4 : "expected 4 candidates, got " + got.size();
        assert ((Item) got.get(0)).name.equals("marked-food")
            && ((Item) got.get(1)).name.equals("heating-food")
            && ((Item) got.get(2)).name.equals("cookable-food")
            && ((Item) got.get(3)).name.equals("all-food") : "order and content";
        System.out.println("ok");
    }
}
