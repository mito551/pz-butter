package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.entity.ComponentType;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemType;

/** recipeItemLists: every recipe line that takes any fluid, or any battery, walks all items to find them. Both lists are made once per pass over the recipes. The game still tests each item itself. */
@On(Threads.Kind.ANY)
public final class RecipeItems {
    private RecipeItems() {}

    public static final Guard guard = new Guard("recipeItemLists");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/scripting/entity/components/crafting/InputScript";
    private static volatile Thread owner;   // the thread inside PostWorldDictionaryInit
    private static ArrayList<Item> fluids, drainables;

    static <T> ArrayList<T> filter(List<T> all, Predicate<T> p) {
        ArrayList<T> out = new ArrayList<>();
        for (T t : all) if (p.test(t)) out.add(t);
        return out;
    }

    @Guarded(value = "guard", check = true)
    public static void begin() { fluids = drainables = null; owner = Thread.currentThread(); }

    public static void end() { owner = null; fluids = drainables = null; }

    /** Public: the rewritten class calls both. */
    public static ArrayList<Item> fluid(ScriptManager m) {
        if (owner != Thread.currentThread()) return m.getAllItems();
        if (fluids == null) fluids = filter(m.getAllItems(), i -> i.containsComponent(ComponentType.FluidContainer));
        return fluids;
    }

    public static ArrayList<Item> drainable(ScriptManager m) {
        if (owner != Thread.currentThread()) return m.getAllItems();
        if (drainables == null) drainables = filter(m.getAllItems(), i -> i.isItemType(ItemType.DRAINABLE));
        return drainables;
    }

    /** The first getAllItems call is the fluid walk, the second the drainable one, the third keeps the full list. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, CLS, "OnPostWorldDictionaryInit", Edit.at(3, Edit.call(null, "getAllItems", null), (cb, e, n) -> {
            if (n < 2) cb.invokestatic(ClassDesc.of("pzbutter.RecipeItems"), n == 0 ? "fluid" : "drainable", MethodTypeDesc.ofDescriptor("(Lzombie/scripting/ScriptManager;)Ljava/util/ArrayList;"));
            else cb.with(e);
        }));
    }

    @Patch(className = "zombie.scripting.ScriptManager", methodName = "PostWorldDictionaryInit")
    @Uses({"recipeItemLists"})
    public static class Pass {
        @Patch.OnEnter
        public static void enter() { begin(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { end(); }
    }
}
