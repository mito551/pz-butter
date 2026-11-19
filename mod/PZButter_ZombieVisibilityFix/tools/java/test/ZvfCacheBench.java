package zvffix;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.LongPredicate;

/**
 * Plan 21 low-probability-variants round for the Tiles cache map (the plan's ponytail note:
 * "boxed HashMap; a primitive long map if the variants round shows it matters").
 *
 * Scenarios, fixed before the variants were written:
 *   build  16,000 puts of fresh keys (the compute-miss store path)
 *   walk   2,000,000 gets of existing keys (the per-ray-step lookup, the hot path)
 *   trim   one pass removing ~30% of the entries (the new-chunk trim, 3-second cooldown)
 *
 * Each implementation runs the same seeded operation sequences; an oracle HashMap mirrors
 * every get and the trim count. Run: java -ea ZvfCacheBench <MapImpl>...
 */
public final class ZvfCacheBench {
    private ZvfCacheBench() {}

    /** The contract every candidate implements; -1 is never a stored value (stored flags are 0..4). */
    public interface CacheMap {
        void put(long key, int value);
        int get(long key);                       // Integer.MIN_VALUE = absent
        boolean remove(long key);                // true when it was there
        int size();
        void clear();
        int removeNotMatching(LongPredicate keep);   // removes entries keep.test(key) == false
    }

    /** The shipped first version: the boxed HashMap the plan names. */
    public static final class BoxedMap implements CacheMap {
        private final Map<Long, Integer> map = new HashMap<>();

        @Override public void put(long key, int value) { map.put(key, value); }
        @Override public int get(long key) { Integer v = map.get(key); return v != null ? v : Integer.MIN_VALUE; }
        @Override public boolean remove(long key) { return map.remove(key) != null; }
        @Override public int size() { return map.size(); }
        @Override public void clear() { map.clear(); }
        @Override public int removeNotMatching(LongPredicate keep) {
            int before = map.size();
            map.keySet().removeIf(k -> !keep.test(k));
            return before - map.size();
        }
    }

    static final int N = 16000;
    static final int WALK = 2000000;

    static long[] keys(Random r) {
        long[] k = new long[N];
        int i = 0;
        while (i < N) {
            int x = 100000 + r.nextInt(300), y = 200000 + r.nextInt(300), z = r.nextInt(4);
            long key = Num.key(x, y, z);
            if (r.nextInt(3) == 0) k[i++] = key;   // subsample: every third cell
        }
        return k;
    }

    public static void main(String[] args) throws Exception {
        for (String cls : args) {
            CacheMap m = (CacheMap) Class.forName(cls).getDeclaredConstructor().newInstance();

            Random r = new Random(42);
            long[] k = keys(r);
            int[] walkOrder = new int[WALK];
            for (int i = 0; i < WALK; i++) walkOrder[i] = r.nextInt(N);

            Map<Long, Integer> oracle = new HashMap<>();

            // warm-up
            run(m, oracle, k, walkOrder, false);

            List<Long> builds = new ArrayList<>(), walks = new ArrayList<>(), trims = new ArrayList<>();
            for (int round = 0; round < 7; round++) {
                List<Long> t = run(m, oracle, k, walkOrder, true);
                builds.add(t.get(0));
                walks.add(t.get(1));
                trims.add(t.get(2));
            }
            builds.sort(null);
            walks.sort(null);
            trims.sort(null);

            System.out.println(cls + " build=" + builds.get(3) / 1000 + "us walk=" + walks.get(3) / 1000
                + "us trim=" + trims.get(3) / 1000 + "us");
        }
    }

    /** One measured round; returns {buildNs, walkNs, trimNs} as Longs. */
    static List<Long> run(CacheMap m, Map<Long, Integer> oracle, long[] k, int[] walkOrder, boolean record) {
        m.clear();
        oracle.clear();
        assert m.size() == 0;

        long t0 = System.nanoTime();
        for (int i = 0; i < N; i++) {
            m.put(k[i], i & 3);
            oracle.put(k[i], i & 3);
        }
        long build = System.nanoTime() - t0;

        t0 = System.nanoTime();
        for (int i = 0; i < WALK; i++) {
            long key = k[walkOrder[i]];
            int got = m.get(key);
            if (record) {
                Integer want = oracle.get(key);
                assert got == (want != null ? want : Integer.MIN_VALUE) : "walk mismatch at " + key;
            }
        }
        long walk = System.nanoTime() - t0;

        LongPredicate keep = key -> (key % 8) >= 3;   // drops ~30% like the chunk trim
        t0 = System.nanoTime();
        int removed = m.removeNotMatching(keep);
        long trim = System.nanoTime() - t0;
        if (record) {
            int oracleRemoved = 0;
            for (Long key : oracle.keySet()) if (!keep.test(key)) oracleRemoved++;
            assert removed == oracleRemoved : "trim mismatch: " + removed + " vs " + oracleRemoved;
            oracle.keySet().removeIf(key -> !keep.test(key));
            assert m.size() == oracle.size();
            for (Long key : oracle.keySet()) assert m.get(key) == oracle.get(key);
        }

        List<Long> out = new ArrayList<>();
        out.add(build); out.add(walk); out.add(trim);
        return out;
    }
}
