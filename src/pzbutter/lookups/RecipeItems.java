package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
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
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("RecipeItems.rewrite: not InputScript");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("getAllItems") && ++hits[0] <= 2)
                cb.invokestatic(ClassDesc.of("pzbutter.RecipeItems"), hits[0] == 1 ? "fluid" : "drainable", MethodTypeDesc.ofDescriptor("(Lzombie/scripting/ScriptManager;)Ljava/util/ArrayList;"));
            else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("OnPostWorldDictionaryInit"), ct);
        return hits[0] == 3 ? out : Miss.because("RecipeItems.rewrite: expected 3 getAllItems calls, found " + hits[0]);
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
