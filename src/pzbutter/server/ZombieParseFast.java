package pzbutter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.LongAdder;

/**
 * mpZombieParseFast (audit N-01): NetworkZombiePacker (server) and NetworkZombieSimulator (client) ask
 * {@code cell.getZombieList().contains(zombie)} for every zombie of every packet; the list holds thousands of zombies, so each ask
 * walks it. A zombie is nearly always in it already. The answer comes from a remembered primitive index per zombie (open-addressed
 * identity table, zero Integer boxing): if {@code list.get(index) == zombie} (or +/-1..2 after a removal shift) the zombie is in the
 * list, exactly. Only when the hint is missing or shifted further does {@code indexOf} run. Separate tables for Packer and Simulator.
 */
@On(Threads.Kind.ANY)
public final class ZombieParseFast {
    private ZombieParseFast() {}

    public static final Guard guard = Guard.auto("mpZombieParseFast");
    static final String[] CLASSES = {"zombie/popman/NetworkZombiePacker", "zombie/popman/NetworkZombieSimulator"};

    /** Primitive open-addressed identity->int index hint table, one per question site. */
    static final class Hints {
        private static final int INIT = 128;
        private Object[] keys = new Object[INIT];
        private int[] vals = new int[INIT];
        private int mask = INIT - 1, size, seenGen;
        private final Guard g;
        private final LongAdder work;

        Hints(Guard g, LongAdder work) { this.g = g; this.work = work; }

        void clear() { clearRaw(); }

        private void clearRaw() {
            if (size == 0) return;
            Arrays.fill(keys, null);
            size = 0;
        }

        boolean has(ArrayList<?> list, Object o) {
            if (!g.on || o == null) return list.contains(o);
            return hasRaw(list, o);
        }

        boolean has(ArrayList<?> list, Object o, int clearGen) {
            if (!g.on || o == null) return list.contains(o);
            if (seenGen != clearGen) { clearRaw(); seenGen = clearGen; }
            return hasRaw(list, o);
        }

        private boolean hasRaw(ArrayList<?> list, Object o) {
            int n = list.size();
            if (n == 0) return false;
            Object[] ks = keys;
            int m = mask;
            int slot = mix(System.identityHashCode(o)) & m;
            Object k;
            while ((k = ks[slot]) != null) {
                if (k == o) {
                    int i = vals[slot];
                    if (i < n && list.get(i) == o) { work.increment(); return true; }
                    // Nearby backward/forward window catches multi-removal index shifts in O(1) without scanning thousands of elements.
                    int hi = Math.min(i - 1, n - 1), lo = Math.max(0, i - 16);
                    for (int p = hi; p >= lo; p--) {
                        if (list.get(p) == o) { vals[slot] = p; work.increment(); return true; }
                    }
                    int fwd = Math.min(n - 1, i + 4);
                    for (int p = i + 1; p <= fwd; p++) {
                        if (list.get(p) == o) { vals[slot] = p; work.increment(); return true; }
                    }
                    int at = list.indexOf(o);
                    if (at < 0) { deleteAt(slot); return false; }
                    vals[slot] = at;
                    return true;
                }
                slot = (slot + 1) & m;
            }
            int at = list.indexOf(o);
            if (at < 0) return false;
            if (size > 4 * n + 1024) {
                clearRaw();
                putNew(o, at);
                return true;
            }
            ks[slot] = o;
            vals[slot] = at;
            if (++size >= (ks.length >> 1)) grow();
            return true;
        }

        private void putNew(Object o, int at) {
            Object[] ks = keys;
            int m = mask, slot = mix(System.identityHashCode(o)) & m;
            while (ks[slot] != null) slot = (slot + 1) & m;
            ks[slot] = o;
            vals[slot] = at;
            size++;
        }

        /** Backward-shift deletion: keeps probe chains compact with zero tombstones. */
        private void deleteAt(int slot) {
            Object[] ks = keys;
            int[] vs = vals;
            int m = mask, hole = slot, next = (hole + 1) & m;
            Object k;
            while ((k = ks[next]) != null) {
                int home = mix(System.identityHashCode(k)) & m;
                if (((next - home) & m) >= ((next - hole) & m)) {
                    ks[hole] = k;
                    vs[hole] = vs[next];
                    hole = next;
                }
                next = (next + 1) & m;
            }
            ks[hole] = null;
            size--;
        }

        private void grow() {
            Object[] oldK = keys;
            int[] oldV = vals;
            int ncap = oldK.length << 1, nm = ncap - 1;
            Object[] nk = new Object[ncap];
            int[] nv = new int[ncap];
            for (int i = 0; i < oldK.length; i++) {
                Object k = oldK[i];
                if (k == null) continue;
                int s = mix(System.identityHashCode(k)) & nm;
                while (nk[s] != null) s = (s + 1) & nm;
                nk[s] = k;
                nv[s] = oldV[i];
            }
            keys = nk;
            vals = nv;
            mask = nm;
        }

        private static int mix(int h) { h *= 0x9E3779B9; return h ^ (h >>> 16); }
    }

    private static final LongAdder WORK = Work.counter("mpZombieParseFast");
    private static volatile int clearGen;
    /** Thread-local tables eliminate synchronized monitor enter/exit on every zombie lookup while staying thread-safe. */
    private static final ThreadLocal<Hints> PACKER = ThreadLocal.withInitial(() -> new Hints(guard, WORK));
    private static final ThreadLocal<Hints> SIM = ThreadLocal.withInitial(() -> new Hints(guard, WORK));

    static { WorldExit.join("mpZombieParseFast", ZombieParseFast::clear); }

    /** The other threads' tables go at their next question; this thread's (the game thread asks them all) go at once, with the zombies of the world that ends. */
    static void clear() { clearGen++; PACKER.remove(); SIM.remove(); }

    /** {@code cell.getZombieList().contains(zombie)}. Public: rewritten classes and tests call it. */
    public static boolean has(ArrayList<?> list, Object zombie) { return PACKER.get().has(list, zombie, clearGen); }
    public static boolean hasSim(ArrayList<?> list, Object zombie) { return SIM.get().has(list, zombie, clearGen); }

    /** parseZombie has exactly one ArrayList.contains call (the zombie list ask; the cell's object list is a HashSet). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        String method = cls.endsWith("Simulator") ? "hasSim" : "has";
        return Rewrites.swap(cls, "parseZombie", "java/util/ArrayList.contains(Ljava/lang/Object;)Z", 1, "pzbutter.ZombieParseFast", method).apply(bytes, loader);
    }
}
