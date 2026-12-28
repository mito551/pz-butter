package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Comparator;

/**
 * zombieCullSortFast: {@code IsoWorld.sceneCullZombies} sorts its zombies with {@code List.sort(compScoreToPlayer)} (42.22; 42.21 used the
 * game's own TimSort), whose compare works out both zombies' relevance scores every time (about n log n compares, two scores each).
 * Here {@code CompScoreToPlayer.compare} answers from scores stored by element identity: each score is worked out the first time the
 * sort asks for it, in the order the stock compare asks (first argument, then second), and kept until the cull ends. The comparison
 * sequence, the answers (NaN gives 0) and so the result are the game's. Game thread only, and only inside a cull (the shims in
 * ZombiePatches pass every other call through).
 * Where the call site is {@code List.sort}, a rewrite sends it to {@link #sort} instead: every score once, packed with the element's
 * index into a long, and only the first {@link #HEAD} put in order (the cull gives models to those; every later one is culled the
 * same way). That head is the stock sort's, ties included. NaN scores and every other shape use the stored-score compare above.
 */
public final class CullSort {
    private CullSort() {}

    static final Guard guard = new Guard("zombieCullSortFast");

    /** A relevance score; may throw whatever the game's does. */
    interface Score { float of(Object z) throws Throwable; }

    /** The game's package-private comparator class and its getScore, found at init (loading it does not start IsoWorld). */
    static Class<?> scoreClass;
    static MethodHandle getScore;
    /** The game's comparator instance and its score function, bound at the first sort that passes it (IsoWorld's static initialiser builds it). */
    static Comparator<?> stock;
    static Score score;

    /** Scores worked out (one per distinct zombie and cull). */
    static long misses;

    /** Culls whose sort ran on stored scores (the zombies line). */
    static long sorts;

    static void init() {
        WorldExit.join("zombieCullSortFast", () -> java.util.Arrays.fill(items, null)).holds(() -> WorldExit.filled(items));
        guard.on = false;
        if (!Settings.enabled || !Settings.flag("zombieCullSortFast")) return;
        try {
            Class<?> k = Class.forName("zombie.iso.IsoWorld$CompScoreToPlayer");
            MethodHandle h = Game.method(k, "getScore", MethodType.methodType(float.class, zombie.characters.IsoZombie.class));
            if (h != null) {
                scoreClass = k;
                getScore = h.asType(MethodType.methodType(float.class, Object.class, Object.class));
                guard.on = true;
                return;
            }
        } catch (Throwable ignored) { }
        Log.say("zombieCullSortFast: no IsoWorld score comparator, off");
    }

    /** Binds the score function to the game's comparator instance (first sight of it). */
    static void bind(Comparator<?> c) throws Throwable {
        final MethodHandle bound = getScore.bindTo(c);
        score = z -> (float) bound.invokeExact(z);
        stock = c;
    }

    /** The game's compare arithmetic on two scores: {@code sa < sb} is 1, {@code sa > sb} is -1, anything else (NaN too) is 0. */
    static int compareScores(float sa, float sb) {
        if (sa < sb) return 1;
        if (sa > sb) return -1;
        return 0;
    }

    /** Stored scores of one cull, by element identity (open addressing, load at most one half), filled as the sort asks. */
    static final class Memo implements Comparator<Object> {
        /** Tables larger than this (slots) are dropped after their cull instead of kept. */
        static final int MAX_KEPT = 1 << 16;
        Object[] keys = new Object[64];
        float[] vals = new float[64];
        int mask = 63, count;
        Score s;
        boolean used;

        private static int slot(Object z, int m) {
            int h = System.identityHashCode(z);
            return (h ^ (h >>> 15)) & m;
        }

        float get(Object z) throws Throwable {
            if (z == null) return s.of(z);   // the game's score decides what null does
            Object[] k = keys;
            int m = mask, i = slot(z, m);
            for (Object e; (e = k[i]) != null; i = (i + 1) & m) if (e == z) return vals[i];
            float v = s.of(z);               // may throw, as the game's does: nothing stored then
            misses++;
            if ((count + 1) * 2 > keys.length) grow();
            put(z, v);
            return v;
        }

        private void put(Object z, float v) {
            Object[] k = keys;
            int m = mask, i = slot(z, m);
            while (k[i] != null) i = (i + 1) & m;
            k[i] = z;
            vals[i] = v;
            count++;
        }

        private void grow() {
            Object[] ok = keys;
            float[] ov = vals;
            keys = new Object[ok.length * 2];
            vals = new float[ok.length * 2];
            mask = keys.length - 1;
            count = 0;
            for (int i = 0; i < ok.length; i++) if (ok[i] != null) put(ok[i], ov[i]);
        }

        @Override
        public int compare(Object x, Object y) {
            try { return compareScores(get(x), get(y)); }
            catch (Throwable t) { throw CullSort.<RuntimeException>sneaky(t); }
        }

        void clear() {
            if (keys.length > MAX_KEPT) { keys = new Object[64]; vals = new float[64]; mask = 63; }
            else java.util.Arrays.fill(keys, null);
            count = 0;
            s = null;
            used = false;
        }
    }

    // ---- the keyed sort ----

    /** sceneCullZombies gives models to the first 510 of the sorted list (the literal in its loop). */
    static final int HEAD = 510;
    private static long[] keys = new long[1024];
    private static Object[] items = new Object[1024];

    /** Stands where sceneCullZombies called {@code list.sort(comparator)}. */
    public static void sort(java.util.List<Object> list, Comparator<Object> c) {
        if (active && guard.on && c.getClass() == scoreClass && Threads.main()) {
            try {
                if (stock != c) bind(c);
                if (sortByKey(list, score)) { sorts++; return; }
            } catch (Throwable t) { guard.fail(t); }   // the game's sort runs next, and throws what it would
        }
        list.sort(c);
    }

    /** False, with the list untouched, when a score is NaN (stock's order is then whatever its merge makes of it). */
    static boolean sortByKey(java.util.List<Object> list, Score s) throws Throwable {
        int n = list.size();
        if (n < 2) return true;
        if (keys.length < n) {
            int len = Integer.highestOneBit(n) << 1;
            keys = new long[len];
            items = new Object[len];
        }
        long[] k = keys;
        Object[] it = items;
        java.util.ArrayList<Object> al = list instanceof java.util.ArrayList<Object> a ? a : null;
        try {
            int head = Math.min(n, HEAD);
            int headInv = 0;
            long prev = Long.MIN_VALUE;
            long maxHead = Long.MIN_VALUE;
            for (int i = 0; i < head; i++) {
                Object elem = al != null ? al.get(i) : list.get(i);
                it[i] = elem;
                float v = s.of(elem);
                if (v != v) return false;
                long ki = key(v, i);
                k[i] = ki;
                headInv += (ki < prev) ? 1 : 0;
                prev = ki;
                if (ki > maxHead) maxHead = ki;
            }
            int invaders = 0;
            int firstInv = -1;
            for (int i = head; i < n; i++) {
                Object elem = al != null ? al.get(i) : list.get(i);
                it[i] = elem;
                float v = s.of(elem);
                if (v != v) return false;
                long ki = key(v, i);
                k[i] = ki;
                if (ki < maxHead) {
                    if (firstInv < 0) firstInv = i;
                    invaders++;
                }
            }
            misses += n;
            if (invaders == 0) {
                if (headInv == 0) return true;
                if (headInv <= 16) {
                    insertionSort(k, head);
                    writeBackSparse(list, al, k, it, head);
                    return true;
                }
                java.util.Arrays.sort(k, 0, head);
                writeBackDense(list, al, k, it, head);
                return true;
            }
            // Frame-to-frame horde: a few tail elements crossed into top-HEAD. Pull them into head and insertion-sort head.
            if (invaders <= 8 && headInv <= 16) {
                insertionSort(k, head);
                int maxIdx = head - 1;
                long cut = k[maxIdx];
                for (int i = firstInv; i < n; i++) {
                    long ki = k[i];
                    if (ki < cut) {
                        k[i] = cut;
                        int j = maxIdx - 1;
                        while (j >= 0 && ki < k[j]) { k[j + 1] = k[j]; j--; }
                        k[j + 1] = ki;
                        cut = k[maxIdx];
                    }
                }
                writeBackSparse(list, al, k, it, n);
                return true;
            }
            sortHead(k, n, HEAD);
            writeBackDense(list, al, k, it, n);
            return true;
        } finally {
            java.util.Arrays.fill(it, 0, n, null);
        }
    }

    private static void insertionSort(long[] k, int n) {
        for (int i = 1; i < n; i++) {
            long cur = k[i];
            if (cur < k[i - 1]) {
                int j = i - 1;
                do { k[j + 1] = k[j]; j--; } while (j >= 0 && cur < k[j]);
                k[j + 1] = cur;
            }
        }
    }

    private static void writeBackSparse(java.util.List<Object> list, java.util.ArrayList<Object> al, long[] k, Object[] it, int n) {
        if (al != null) {
            for (int i = 0; i < n; i++) { int idx = (int) k[i]; if (idx != i) al.set(i, it[idx]); }
        } else {
            for (int i = 0; i < n; i++) { int idx = (int) k[i]; if (idx != i) list.set(i, it[idx]); }
        }
    }

    private static void writeBackDense(java.util.List<Object> list, java.util.ArrayList<Object> al, long[] k, Object[] it, int n) {
        if (al != null) {
            for (int i = 0; i < n; i++) al.set(i, it[(int) k[i]]);
        } else {
            for (int i = 0; i < n; i++) list.set(i, it[(int) k[i]]);
        }
    }

    /** Ascending keys are descending scores, equal scores by index: a stable sort's order. */
    private static long key(float score, int index) {
        int b = Float.floatToIntBits(score + 0f);   // -0 becomes 0: the game's compare calls them equal
        b ^= (b >> 31) & 0x7fffffff;                // now ordered as signed ints
        return (long) ~b << 32 | index;
    }

    /** a[0, min(n, head)) become the smallest keys of a[0, n), in order; the rest stay behind them in any order. Keys are distinct. */
    private static void sortHead(long[] a, int n, int head) {
        int lo = 0, hi = n - 1;
        for (int round = 0; n > head && lo < hi; round++) {
            if (round == 64) { java.util.Arrays.sort(a, lo, hi + 1); break; }   // bad pivots: sort what is left
            long x = a[lo], y = a[(lo + hi) >>> 1], z = a[hi];
            long pivot = Math.max(Math.min(x, y), Math.min(Math.max(x, y), z));
            int i = lo, j = hi;
            while (i <= j) {
                while (a[i] < pivot) i++;
                while (a[j] > pivot) j--;
                if (i <= j) { long t = a[i]; a[i++] = a[j]; a[j--] = t; }
            }
            if (head <= j) hi = j;
            else if (head >= i) lo = i;
            else break;
        }
        java.util.Arrays.sort(a, 0, Math.min(n, head));
    }

    static final String OWNER = "zombie/iso/IsoWorld";

    /** Null unless sceneCullZombies has exactly one {@code List.sort} and the 510 cut-off (42.21's own TimSort call is another shape). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        var m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return pzbutter.Miss.because("CullSort.rewrite: !m.thisClass().asInternalName().equals(OWNER)");
        int sortCalls = 0;
        boolean cut = false;
        for (var x : m.methods()) {
            if (!x.methodName().equalsString("sceneCullZombies") || x.code().isEmpty()) continue;
            for (var e : x.code().get()) {
                if (isSort(e)) sortCalls++;
                if (e instanceof java.lang.classfile.instruction.ConstantInstruction k && Integer.valueOf(HEAD).equals(k.constantValue())) cut = true;
            }
        }
        if (sortCalls != 1 || !cut) return pzbutter.Miss.because("CullSort.rewrite: sortCalls != 1 || !cut");
        var list = java.lang.constant.ClassDesc.of("java.util.List");
        return FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("sceneCullZombies"),
            (b, e) -> {
                if (isSort(e)) b.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.CullSort"), "sort",
                    java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void, list, java.lang.constant.ClassDesc.of("java.util.Comparator")));
                else b.with(e);
            }));
    }

    private static boolean isSort(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.InvokeInstruction i
            && i.owner().asInternalName().equals("java/util/List") && i.name().equalsString("sort");
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T sneaky(Throwable t) throws T { throw (T) t; }

    /** The one table reused by every cull. */
    static final Memo memo = new Memo();
    /** A cull this thread opened is running (set by begin, cleared by end). */
    static volatile boolean active;

    /** IsoWorld.sceneCullZombies entry (game thread, key on): opens the table. */
    static void begin() {
        if (!guard.on || !Threads.main()) return;
        memo.clear();
        active = true;
    }

    /** IsoWorld.sceneCullZombies exit, also on a throw: counts the cull if the sort used the table, and empties it. */
    static void end() {
        if (!active) return;
        active = false;
        if (memo.used) sorts++;
        memo.clear();
    }

    /**
     * CompScoreToPlayer.compare: the stock answer from stored scores, or {@code NO_ANSWER} when the game's own compare should run
     * (not in a cull, not the game thread, not the game's comparator). The first call binds the score function to the game's instance.
     */
    static final int NO_ANSWER = 2;

    static int compare(Object self, Object a, Object b) throws Throwable {
        if (!active || !guard.on || self == null || self.getClass() != scoreClass) return NO_ANSWER;
        if (!Threads.main()) return NO_ANSWER;
        if (stock == null) {
            bind((Comparator<?>) self);
            Log.say("zombieCullSortFast: bound to the game's cull comparator");
        }
        Memo m = memo;
        m.s = score;
        int r = m.compare(a, b);
        m.used = true;
        return r;
    }

    static void resetForTest() {
        guard.on = false;
        scoreClass = null;
        getScore = null;
        stock = null;
        score = null;
        misses = sorts = 0;
        active = false;
        memo.clear();
    }
}
