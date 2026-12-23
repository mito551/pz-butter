package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.zed_0xff.zombie_buddy.Patch;

/** wornItemSlotGuard: WornItems.setItem looks up a body slot that no longer exists (a removed clothing mod) and fails with a null error. Such an item is not put on. */
@On(Threads.Kind.ANY)
public final class WornSlot {
    private WornSlot() {}

    public static final Guard guard = new Guard("wornItemSlotGuard");

    @Guarded("guard")
    static void init() { guard.arm(); }

    private static VarHandle group;
    private static final Set<String> said = ConcurrentHashMap.newKeySet();

    static boolean skip(boolean slotExists, boolean hasItem) { return hasItem && !slotExists; }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip(Object worn, Object slot, Object item) {
        if (group == null) group = Game.field(zombie.characters.WornItems.WornItems.class, "group", zombie.characters.WornItems.BodyLocationGroup.class);
        var g = (zombie.characters.WornItems.BodyLocationGroup) group.get((zombie.characters.WornItems.WornItems) worn);
        boolean exists = g == null || slot != null && g.getLocation((zombie.scripting.objects.ItemBodyLocation) slot) != null;
        if (!skip(exists, item != null)) return false;
        String what = ((zombie.inventory.InventoryItem) item).getFullType() + " (slot " + slot + ")";
        if (said.size() < 50 && said.add(what)) Log.say("wornItemSlotGuard: not put on, its body slot does not exist: " + what);
        return true;
    }

    @Patch(className = "zombie.characters.WornItems.WornItems", methodName = "setItem", strictMatch = true)
    @Uses({"wornItemSlotGuard"})
    public static class SetItem {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object slot, @Patch.Argument(1) Object item) { return skip(self, slot, item); }
    }
}
