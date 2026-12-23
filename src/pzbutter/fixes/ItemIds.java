package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * itemIdRange: a save gives every item type it ever meets a number and never takes one back. The count starts at 0 and the game refuses to load
 * the world at 32,767, although the numbers go down to -32,768 as well; long mod lists that changed over time get there. When the count is
 * used up, the next free number from the lower half is taken. Below the limit nothing changes. -1 stays out: it means "no number".
 */
@On(Threads.Kind.ANY)
public final class ItemIds {
    private ItemIds() {}

    public static final Guard guard = new Guard("itemIdRange");
    static final String CLS = "zombie/world/DictionaryData";
    private static final Class<?> DATA = zombie.world.DictionaryData.class;
    private static final VarHandle NEXT = Game.field(DATA, "nextInfoId", short.class), ITEMS = Game.field(DATA, "itemIdToInfoMap", Map.class), ENTITIES = Game.field(DATA, "entityIdToInfoMap", Map.class);

    @Guarded("guard")
    static void init() { if (NEXT != null && ITEMS != null && ENTITIES != null) guard.arm(); }

    /** The number to use when the count stands at {@code next}: itself while it is below the game's limit and free, else the first free one below 0, else the limit. */
    static short pick(short next, IntPredicate used) {
        if (next < 32767 && next != -1 && !used.test(next)) return next;
        for (int id = -32768; id < -1; id++) if (!used.test(id)) return (short) id;
        return 32767;
    }

    /** In place of reading the count for the limit test: moves it on when it has to. Public: the rewritten class calls it. */
    public static short next(Object data) {
        zombie.world.DictionaryData d = (zombie.world.DictionaryData) data;
        short next = (short) NEXT.get(d);
        if (!guard.on) return next;
        try {
            Map<?, ?> items = (Map<?, ?>) ITEMS.get(d), entities = (Map<?, ?>) ENTITIES.get(d);
            short id = pick(next, n -> items.containsKey((short) n) || entities.containsKey((short) n));
            if (id != next) {
                if (next >= 32767) Log.say("itemIdRange: the save has used all item numbers up to 32767, new items get free ones below 0");
                NEXT.set(d, id);
            }
            return id;
        } catch (Throwable t) { guard.fail(t); return next; }
    }

    /** parseInfoLoadList: the first read of nextInfoId (the limit test) becomes next(this); the later one reads the field that next has set. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("ItemIds.rewrite: not DictionaryData");
        int[] reads = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("nextInfoId") && reads[0]++ == 0)
                cb.invokestatic(ClassDesc.of("pzbutter.ItemIds"), "next", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;)S"));
            else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("parseInfoLoadList"), ct);
        return reads[0] == 2 ? out : Miss.because("ItemIds.rewrite: expected 2 reads of the count, found " + reads[0]);
    }
}
