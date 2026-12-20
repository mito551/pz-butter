package pzbutter;

/** metaGridBounds: oracle (skips exactly the cells outside the box; a header cell inside never skips) and probe (the 501 x 501 grid: lookups drop to the box). */
public final class MetaGridBoundsTest {
    static void run() {
        assert MetaGridBounds.outside(9, 5, 10, 5, 70, 65);
        assert MetaGridBounds.outside(71, 5, 10, 5, 70, 65);
        assert MetaGridBounds.outside(10, 4, 10, 5, 70, 65);
        assert MetaGridBounds.outside(10, 66, 10, 5, 70, 65);
        assert !MetaGridBounds.outside(10, 5, 10, 5, 70, 65) && !MetaGridBounds.outside(70, 65, 10, 5, 70, 65);
        int lookups = 0, stock = 0;
        for (int y = 0; y <= 500; y++) for (int x = 0; x <= 500; x++) {
            stock++;
            if (!MetaGridBounds.outside(x, y, 220, 220, 280, 280)) lookups++;
        }
        assert stock == 251_001 && lookups == 61 * 61 : lookups;
        assert MetaGridBounds.loaderClass() != null && MetaGridBounds.loaderClass().getSimpleName().equals("MetaGridLoaderThread");
        System.out.println("MetaGridBoundsTest ok");
    }
}
