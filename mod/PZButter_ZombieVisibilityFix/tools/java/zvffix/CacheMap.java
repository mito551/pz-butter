package zvffix;

import java.util.function.LongPredicate;

/**
 * The Tiles cache contract, shared by the shipped primitive map (LongIntMap) and the bench's
 * reference implementations. Stored values are the 0..4 tile flags; Integer.MIN_VALUE is
 * the absent marker (never a stored value).
 */
public interface CacheMap {
    void put(long key, int value);
    int get(long key);                       // Integer.MIN_VALUE = absent
    boolean containsKey(long key);
    boolean remove(long key);                // true when it was there
    int size();
    void clear();
    int removeNotMatching(LongPredicate keep);   // removes entries keep.test(key) == false; returns the count
}
