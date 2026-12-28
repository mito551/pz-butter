package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.util.Arrays;
import java.util.HashMap;

/**
 * A map by name for code that asks for the same names in the same order again and again. Each name remembers the one that was asked for after it, and
 * that one is compared first, by identity: one cache-local array read instead of the name's hash, the table, its entry and the name again. Every answer is
 * the map's. Reading from several threads is as safe as with HashMap: a remembered neighbour is only used when it has the name asked for.
 *
 * <p>Used for the places of Viewpoint's shader values ({@code overrides=+vp.namesInOrder}; 2.3 to 4.9 % of the render thread was one map's get) and
 * for the parts of a car by name (carPartsInOrder; 0.4 % of a drive).
 */
public final class InOrderMap<V> extends HashMap<String, V> {
    static final String UNIFORMS = "viewpoint/platform/UniformLookups", PARTS = "zombie/vehicles/VehicleParts";

    private static final int[] EMPTY_INTS = new int[0];
    private static final int IDX_MASK = 0xFFFFF, TAG_MASK = ~IDX_MASK;

    /** Dense interleaved [k0, v0, k1, v1, ...] so sequential keys & values share cache lines; next[idx] stores predicted even kv offset (-1 = none). */
    private transient Object[] kv;
    private transient int[] next = EMPTY_INTS;
    /** Open-addressed hash table storing (12-bit hash tag | (dense index + 1)), 0 = empty. Rejects 99.98% of probe collisions without touching kv[]. */
    private transient int[] table = EMPTY_INTS;
    private transient int pred = -1, last = -1, count;

    private static int spread(int h) { return h ^ (h >>> 16); }

    private int probe(String s, int raw) {
        int[] t = table;
        int mask = t.length - 1;
        if (mask < 0) return -1;
        Object[] a = kv;
        int tag = raw & TAG_MASK;
        for (int i = spread(raw) & mask; ; i = (i + 1) & mask) {
            int e = t[i];
            if (e == 0) return -1;
            if ((e & TAG_MASK) == tag) {
                int p = ((e & IDX_MASK) - 1) << 1;
                Object k = a[p];
                if (k == s || s.equals(k)) return p;
            }
        }
    }

    private int findSlow(Object name) {
        Object[] a = kv;
        int l = last;
        if (l >= 0 && l < a.length && a[l] == name) return l;   // "has it?" and then "set it"
        if (!(name instanceof String s)) return -1;
        int raw = s.hashCode();
        int cur = pred;
        if (cur >= 0 && cur < a.length && a[cur].hashCode() == raw && s.equals(a[cur])) {
            last = cur;
            pred = next[cur >>> 1];
            return cur;
        }
        int p = probe(s, raw);
        if (p < 0) return -1;
        int[] nxt = next;
        int li = l >>> 1, pi = p >>> 1;
        if (l >= 0 && li < nxt.length) nxt[li] = p;
        last = p;
        pred = pi < nxt.length ? nxt[pi] : -1;
        return p;
    }

    @SuppressWarnings("unchecked")
    @Override public V get(Object name) {
        int p = pred;
        Object[] a = kv;
        if (p >= 0 && p < a.length && a[p] == name) {
            last = p;
            pred = next[p >>> 1];
            return (V) a[p | 1];
        }
        int found = findSlow(name);
        return found >= 0 ? (V) a[found | 1] : (name == null ? super.get(null) : null);
    }

    @SuppressWarnings("unchecked")
    @Override public V getOrDefault(Object name, V none) {
        int p = pred;
        Object[] a = kv;
        if (p >= 0 && p < a.length && a[p] == name) {
            last = p;
            pred = next[p >>> 1];
            return (V) a[p | 1];
        }
        int found = findSlow(name);
        return found >= 0 ? (V) a[found | 1] : (name == null ? super.getOrDefault(null, none) : none);
    }

    @Override public boolean containsKey(Object name) {
        // Leave pred pointing at the found slot so an immediate get(name) hits the fast path without re-probing.
        int p = pred;
        Object[] a = kv;
        if (p >= 0 && p < a.length && a[p] == name) return true;
        int l = last;
        if (l >= 0 && l < a.length && a[l] == name) { pred = l; return true; }
        if (!(name instanceof String s)) return name == null && super.containsKey(null);
        int raw = s.hashCode();
        if (p >= 0 && p < a.length && a[p].hashCode() == raw && s.equals(a[p])) return true;
        int found = probe(s, raw);
        if (found >= 0) {
            int[] nxt = next;
            int li = l >>> 1;
            if (l >= 0 && li < nxt.length) nxt[li] = found;
            pred = found;
            return true;
        }
        return false;
    }

    @Override public V put(String name, V value) {
        if (name != null) putEntry(name, value);
        return super.put(name, value);
    }

    private void putEntry(String name, Object value) {
        if ((count + 1) * 2 > table.length) growTable();
        int[] t = table;
        Object[] a = kv;
        int mask = t.length - 1;
        int raw = name.hashCode();
        int tag = raw & TAG_MASK;
        for (int i = spread(raw) & mask; ; i = (i + 1) & mask) {
            int e = t[i];
            if (e == 0) {
                int idx = count;
                if (idx >= IDX_MASK) throw new IllegalStateException("InOrderMap capacity");
                if (idx >= next.length) growDense();
                a = kv;
                int p = idx << 1;
                a[p] = name;
                a[p | 1] = value;
                next[idx] = -1;
                t[i] = tag | (idx + 1);
                count = idx + 1;
                return;
            }
            if ((e & TAG_MASK) == tag) {
                int p = ((e & IDX_MASK) - 1) << 1;
                Object k = a[p];
                if (k == name || name.equals(k)) {
                    a[p] = name;
                    a[p | 1] = value;
                    return;
                }
            }
        }
    }

    private void growDense() {
        int cap = next.length == 0 ? 8 : next.length << 1;
        kv = kv == null ? new Object[cap << 1] : Arrays.copyOf(kv, cap << 1);
        int old = next.length;
        int[] nn = Arrays.copyOf(next, cap);
        Arrays.fill(nn, old, cap, -1);
        next = nn;
    }

    private void growTable() {
        int cap = table.length == 0 ? 16 : table.length << 1;
        int[] nt = new int[cap];
        int mask = cap - 1;
        Object[] a = kv;
        for (int idx = 0; idx < count; idx++) {
            int raw = a[idx << 1].hashCode();
            int i = spread(raw) & mask;
            while (nt[i] != 0) i = (i + 1) & mask;
            nt[i] = (raw & TAG_MASK) | (idx + 1);
        }
        table = nt;
    }

    @Override public V remove(Object name) {
        if (name instanceof String s && removeEntry(s)) forget();
        return super.remove(name);
    }

    private boolean removeEntry(String s) {
        int[] t = table;
        int mask = t.length - 1;
        if (mask < 0) return false;
        Object[] a = kv;
        int raw = s.hashCode();
        int tag = raw & TAG_MASK;
        for (int i = spread(raw) & mask; ; i = (i + 1) & mask) {
            int e = t[i];
            if (e == 0) return false;
            if ((e & TAG_MASK) == tag) {
                int idx = (e & IDX_MASK) - 1, p = idx << 1;
                Object k = a[p];
                if (k == s || s.equals(k)) {
                    int hole = i;
                    for (int j = (i + 1) & mask; (e = t[j]) != 0; j = (j + 1) & mask) {
                        int want = spread(a[((e & IDX_MASK) - 1) << 1].hashCode()) & mask;
                        if (((hole - want) & mask) < ((j - want) & mask)) {
                            t[hole] = e;
                            hole = j;
                        }
                    }
                    t[hole] = 0;
                    int lastIdx = --count;
                    if (idx != lastIdx) {
                        int lp = lastIdx << 1;
                        Object mk = a[lp];
                        a[p] = mk;
                        a[p | 1] = a[lp | 1];
                        int mRaw = mk.hashCode();
                        int mEntry = (mRaw & TAG_MASK) | (lastIdx + 1);
                        int mSlot = spread(mRaw) & mask;
                        while (t[mSlot] != mEntry) mSlot = (mSlot + 1) & mask;
                        t[mSlot] = (mRaw & TAG_MASK) | (idx + 1);
                    }
                    int lp = lastIdx << 1;
                    a[lp] = null;
                    a[lp | 1] = null;
                    return true;
                }
            }
        }
    }

    @Override public void clear() {
        super.clear();
        if (count > 0) {
            Arrays.fill(kv, 0, count << 1, null);
            Arrays.fill(next, 0, count, -1);
            Arrays.fill(table, 0);
            count = 0;
        }
        last = pred = -1;
    }

    /** No name knows its neighbour: an entry that moved on remove must not be reached through stale slot links. */
    private void forget() {
        if (count > 0) Arrays.fill(next, 0, count, -1);
        last = pred = -1;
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
