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

    public static final Guard guard = Guard.auto("tilePropertySet");

    static final String CLS = "zombie/iso/IsoWorld";
    static final int MIN = 16;   // shorter lists are searched as before

    private static final class Entry {
        final HashSet<Object> set;
        int size;   // tracked list.size(), not set.size(), so duplicate elements never trigger per-call rebuilds
        Entry(ArrayList<?> l) { this.set = new HashSet<>(Math.max(32, l.size() * 2)); this.set.addAll(l); this.size = l.size(); }
    }

    private static final class Cache {
        Object lastList;
        Entry lastEntry;
        IdentityHashMap<Object, Entry> map;

        Entry getOrBuild(ArrayList<?> l) {
            int n = l.size();
            if (lastList == l) {
                Entry e = lastEntry;
                if (e.size != n) { e = new Entry(l); lastEntry = e; if (map != null) map.put(l, e); }
                return e;
            }
            if (map == null) {
                Entry e = new Entry(l);
                if (lastList != null) { map = new IdentityHashMap<>(); map.put(lastList, lastEntry); map.put(l, e); }
                lastList = l;
                lastEntry = e;
                return e;
            }
            Entry e = map.get(l);
            if (e == null || e.size != n) map.put(l, e = new Entry(l));
            lastList = l;
            lastEntry = e;
            return e;
        }

        void noteAdd(ArrayList<?> l, Object v) {
            if (lastList == l) { lastEntry.set.add(v); lastEntry.size++; return; }
            if (map == null) return;
            Entry e = map.get(l);
            if (e != null) { e.set.add(v); e.size++; }
        }
    }

    private static final ThreadLocal<Cache> caches = ThreadLocal.withInitial(Cache::new);

    /** Public: the rewritten class calls both. */
    public static boolean contains(ArrayList<?> l, Object v) {
        if (!guard.on || l.size() < MIN) return l.contains(v);
        return caches.get().getOrBuild(l).set.contains(v);
    }

    @SuppressWarnings("unchecked")
    public static boolean add(ArrayList<?> l, Object v) {
        boolean r = ((ArrayList<Object>) l).add(v);
        if (guard.on && l.size() > MIN) caches.get().noteAdd(l, v);
        return r;
    }

    public static void done() { caches.remove(); }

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
