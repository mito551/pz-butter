package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.Collection;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * processItemsFast (audit S-01): IsoCell.ProcessRemoveItems runs twice a frame and calls removeAll on the item lists even
 * when nothing was queued for removal, which walks every item each time (4 full scans a frame). When both removal sets are
 * empty the whole call is a no-op (removeAll(empty) removes nothing and the two clear()s clear empty sets), so it is skipped.
 * The audit's O(1) membership for addToProcessWorldItems is not done: the lists are changed from other paths, and a shadow
 * set that drifts would drop items.
 */
@On(Threads.Kind.ANY)
public final class ProcessItemsFast {
    public static final Guard guard = new Guard("processItemsFast");

    static long skipped, ran;
    private static VarHandle ITEMS_REMOVE, WORLD_REMOVE;

    @Guarded("guard")
    public static void init() {
        ITEMS_REMOVE = Game.field(zombie.iso.IsoCell.class, "processItemsRemove", java.util.Set.class);
        WORLD_REMOVE = Game.field(zombie.iso.IsoCell.class, "processWorldItemsRemove", java.util.Set.class);
        if (ITEMS_REMOVE != null && WORLD_REMOVE != null) guard.arm();
    }

    /** True when nothing is queued for removal: skipOn for ProcessRemoveItems. Never throws; a miss runs the stock body. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean nothingToRemove(Object cell) {
        boolean none = bothEmpty((Collection<?>) ITEMS_REMOVE.get(cell), (Collection<?>) WORLD_REMOVE.get(cell));
        if (none) skipped++; else ran++;
        return none;
    }

    static boolean bothEmpty(Collection<?> a, Collection<?> b) { return a != null && b != null && a.isEmpty() && b.isEmpty(); }

    static void resetForTest() { skipped = ran = 0; guard.rearm(); }

    @Patch(className = "zombie.iso.IsoCell", methodName = "ProcessRemoveItems")
    @Uses({"processItemsFast"})
    public static class RemoveItems {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return ProcessItemsFast.nothingToRemove(self); }
    }
}
