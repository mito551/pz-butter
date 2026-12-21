package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.Core;

/**
 * debugDumpSkip (audit B-12, the dump half): every boot writes every craft recipe to AllRecipes.txt and every world load and
 * save writes the item dictionary as text to WorldDictionaryReadable.lua. The game reads neither back (the error backup
 * copies the second when it exists), so outside debug mode both writes are skipped. A trade-off: the files stop updating.
 */
@On(Threads.Kind.ANY)
public final class DebugDumpSkip {
    private DebugDumpSkip() {}

    public static final Guard guard = new Guard("debugDumpSkip");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("debugDumpSkip");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    /** True when the dump is not written: the key is on and the game is not in debug mode. */
    public static boolean skip() {
        if (!guard.on) return false;
        try {
            if (Core.debug) return false;
            WORK.increment();
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    @Patch(className = "zombie.entity.components.crafting.recipe.CraftRecipeManager", methodName = "LogAllRecipesToFile", strictMatch = true)
    @Uses({"debugDumpSkip"})
    public static class Recipes {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return skip(); }
    }

    @Patch(className = "zombie.world.DictionaryData", methodName = "saveAsText", strictMatch = true)
    @Uses({"debugDumpSkip"})
    public static class Dictionary {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return skip(); }
    }
}
