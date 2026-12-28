package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.util.HashMap;

/**
 * A map by name for code that asks for the same names in the same order again and again. Each name remembers the one that was asked for after it, and
 * that one is compared first, by identity: one small object read instead of the name's hash, the table, its entry and the name again. Every answer is
 * the map's. Reading from several threads is as safe as with HashMap: a remembered neighbour is only used when it has the name asked for.
 *
 * <p>Used for the places of Viewpoint's shader values ({@code overrides=+vp.namesInOrder}; 2.3 to 4.9 % of the render thread was one map's get) and
 * for the parts of a car by name (carPartsInOrder; 0.4 % of a drive).
 */
public final class InOrderMap<V> extends HashMap<String, V> {
    static final String UNIFORMS = "viewpoint/platform/UniformLookups", PARTS = "zombie/vehicles/VehicleParts";

    private static final class Entry {
        final String name;
        final Object value;
        Entry next;
        Entry(String name, Object value) { this.name = name; this.value = value; }
    }

    private final transient HashMap<String, Entry> entries = new HashMap<>();
    private transient Entry last = new Entry(null, null);

    private Entry find(Object name) {
        Entry l = last;
        if (l.name == name && name != null) return l;   // "has it?" and then "set it"
        Entry e = l.next;
        if (e == null || e.name != name) {
            e = entries.get(name);
            if (e == null) return null;
            l.next = e;
        }
        last = e;
        return e;
    }

    @SuppressWarnings("unchecked")
    @Override public V get(Object name) {
        Entry e = find(name);
        return e == null ? null : (V) e.value;
    }

    @SuppressWarnings("unchecked")
    @Override public V getOrDefault(Object name, V none) {
        Entry e = find(name);
        return e == null ? none : (V) e.value;
    }

    @Override public V put(String name, V value) {
        Entry old = entries.put(name, new Entry(name, value));
        if (old != null) forget();
        return super.put(name, value);
    }

    @Override public V remove(Object name) {
        if (entries.remove(name) != null) forget();
        return super.remove(name);
    }

    @Override public void clear() {
        super.clear();
        entries.clear();
        forget();
    }

    /** No name knows its neighbour: an entry that was replaced must not be reached any more. */
    private void forget() {
        for (Entry e : entries.values()) e.next = null;
        last = new Entry(null, null);
    }

    static byte[] uniforms(byte[] bytes, ClassLoader loader) { return inPlace(bytes, loader, UNIFORMS); }

    static byte[] parts(byte[] bytes, ClassLoader loader) { return inPlace(bytes, loader, PARTS); }

    /** The class makes this map in place of its one HashMap; refused when it calls anything on a map that is not kept in step here. */
    private static byte[] inPlace(byte[] bytes, ClassLoader loader, String cls) {
        var m = Rewrites.parseAs(bytes, cls);
        if (m == null) return Miss.because("InOrderMap: not " + cls);
        for (var mm : m.methods()) if (mm.code().isPresent()) for (var e : mm.code().get())
            if (e instanceof InvokeInstruction i && (i.owner().asInternalName().equals("java/util/HashMap") || i.owner().asInternalName().equals("java/util/Map"))
                && !java.util.Set.of("<init>", "get", "getOrDefault", "containsKey", "put", "remove", "clear", "size", "isEmpty").contains(i.name().stringValue()))
                return Miss.because("InOrderMap: " + cls + " calls " + i.name() + " on a map");
        ClassDesc self = ClassDesc.of("pzbutter.InOrderMap");
        return Edit.in(bytes, loader, cls, "<init>",
            Edit.at(1, new Edit.Spot("new HashMap", e -> e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/util/HashMap")), (cb, e, n) -> cb.new_(self)),
            Edit.at(1, new Edit.Spot("HashMap's constructor", e -> e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKESPECIAL && i.owner().asInternalName().equals("java/util/HashMap")),
                (cb, e, n) -> cb.invokespecial(self, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void)));
    }
}
