package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import me.zed_0xff.zombie_buddy.Patch;

/** tilePropertySet: loading a tile file searches the list of known values for every property of every tile. A set beside the list answers instead; the list stays as it is. */
@On(Threads.Kind.ANY)
public final class TileValues {
    private TileValues() {}

    public static final Guard guard = new Guard("tilePropertySet");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/iso/IsoWorld";
    static final int MIN = 16;   // shorter lists are searched as before
    private static final ThreadLocal<IdentityHashMap<Object, HashSet<Object>>> sets = ThreadLocal.withInitial(IdentityHashMap::new);

    /** Public: the rewritten class calls both. */
    public static boolean contains(ArrayList<?> l, Object v) {
        if (!guard.on || l.size() < MIN) return l.contains(v);
        IdentityHashMap<Object, HashSet<Object>> m = sets.get();
        HashSet<Object> s = m.get(l);
        if (s == null || s.size() != l.size()) m.put(l, s = new HashSet<>(l));   // changed elsewhere, or first seen
        return s.contains(v);
    }

    @SuppressWarnings("unchecked")
    public static boolean add(ArrayList<?> l, Object v) {
        boolean r = ((ArrayList<Object>) l).add(v);
        if (guard.on) { HashSet<Object> s = sets.get().get(l); if (s != null) s.add(v); }
        return r;
    }

    public static void done() { sets.remove(); }

    /** The contains test of a value and the add right behind it. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("TileValues.rewrite: not IsoWorld");
        int[] hits = {0, 0};
        ClassDesc self = ClassDesc.of("pzbutter.TileValues");
        MethodTypeDesc t = MethodTypeDesc.ofDescriptor("(Ljava/util/ArrayList;Ljava/lang/Object;)Z");
        CodeTransform ct = (cb, e) -> {
            boolean list = e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/ArrayList");
            if (list && ((InvokeInstruction) e).name().equalsString("contains")) { hits[0]++; cb.invokestatic(self, "contains", t); }
            else if (list && hits[0] > hits[1] && ((InvokeInstruction) e).name().equalsString("add")) { hits[1]++; cb.invokestatic(self, "add", t); }
            else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("LoadTileDefinitionsPropertyStrings"), ct);
        return hits[0] == 1 && hits[1] == 1 ? out : Miss.because("TileValues.rewrite: expected one contains and one add, found " + hits[0] + " and " + hits[1]);
    }

    @Patch(className = "zombie.iso.IsoWorld", methodName = "LoadTileDefinitionsPropertyStrings")
    @Uses({"tilePropertySet"})
    public static class Load {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { done(); }
    }
}
