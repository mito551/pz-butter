package etw.perf;

import java.util.ArrayList;
import java.util.List;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.iso.IsoCell;
import zombie.inventory.InventoryItem;

/**
 * ETW-4 (plan 16): the Gourmand minute walk over getCell():getProcessItems() pays instanceof +
 * getModData() for every item, but only Food that is heating, cookable or already marked can
 * matter. This helper returns exactly those, as a list with the same size()/get(i) shape the
 * Lua loop already uses; the Lua per-item body is unchanged and re-tests everything, so the
 * result is identical. Never throws: on error returns null and the Lua side walks the full list.
 */
public final class Gourmand {
    private Gourmand() {}

    /** The per-item questions, so the filter is testable without the game. */
    public interface Items {
        int count();
        Object at(int i);
        boolean isFood(Object item);
        boolean isMarked(Object item);
        boolean isHeating(Object item);
        boolean isCookable(Object item);
    }

    public static List<Object> filter(Items src) {
        ArrayList<Object> out = new ArrayList<>();
        int n = src.count();
        for (int i = 0; i < n; i++) {
            Object it = src.at(i);
            if (it == null || !src.isFood(it)) continue;
            if (src.isMarked(it) || src.isHeating(it) || src.isCookable(it)) out.add(it);
        }
        return out;
    }

    private static final class ProcessItems implements Items {
        private final List<InventoryItem> items;
        ProcessItems(List<InventoryItem> items) { this.items = items; }
        public int count() { return items == null ? 0 : items.size(); }
        public Object at(int i) { return items.get(i); }
        public boolean isFood(Object it) { return it instanceof zombie.inventory.types.Food; }
        public boolean isMarked(Object it) {
            KahluaTable data = ((InventoryItem) it).getModData();
            return data != null && data.rawget("ETWGourmand") != null;
        }
        public boolean isHeating(Object it) {
            zombie.inventory.ItemContainer c = ((InventoryItem) it).getContainer();
            return c != null && c.getTemprature() > 1;
        }
        public boolean isCookable(Object it) { return ((InventoryItem) it).isIsCookable(); }
    }

    @LuaMethod(name = "etwGourmandCandidates", global = true)
    public static List<InventoryItem> candidates(Object cell) {
        try {
            if (!(cell instanceof IsoCell)) return null;
            List<InventoryItem> items = ((IsoCell) cell).getProcessItems();
            if (items == null) return new ArrayList<>(0);
            List<Object> kept = filter(new ProcessItems(items));
            ArrayList<InventoryItem> out = new ArrayList<>(kept.size());
            for (Object o : kept) out.add((InventoryItem) o);
            return out;
        } catch (Throwable t) {
            return null; // -> the Lua side walks the full list
        }
    }
}
