package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** processItemsFast: oracle (skip exactly when removal sets are empty, and then stock is a no-op) and probe (zero element reads when skipped). */
public final class ProcessItemsFastTest {
    /** A list that counts element reads, like the scan removeAll does. */
    static final class Counting extends ArrayList<Object> {
        int reads;
        @Override public boolean removeAll(java.util.Collection<?> c) { reads += size(); return super.removeAll(c); }
    }

    static void run() {
        emptyRemoveListsTouchZeroElements();
        nonEmptyRemoveRunsStock();
        System.out.println("ProcessItemsFastTest ok");
    }

    static void emptyRemoveListsTouchZeroElements() {
        Counting items = new Counting();
        for (int i = 0; i < 10_000; i++) items.add(i);
        Set<Object> r1 = new HashSet<>(), r2 = new HashSet<>();
        for (int tick = 0; tick < 100; tick++) {
            if (!ProcessItemsFast.bothEmpty(r1, r2)) items.removeAll(r1);   // the stock body, only when not skipped
        }
        assert items.reads == 0 && items.size() == 10_000;
    }

    static void nonEmptyRemoveRunsStock() {
        Set<Object> r1 = new HashSet<>(List.of(1)), r2 = new HashSet<>();
        assert !ProcessItemsFast.bothEmpty(r1, r2);
        assert !ProcessItemsFast.bothEmpty(r2, r1);
        assert !ProcessItemsFast.bothEmpty(null, r2);       // unknown: stock runs
        assert ProcessItemsFast.bothEmpty(r2, new HashSet<>());
    }
}
