package pzbutter;

/** modDamnlib: the armor script is left out only while every value it reads is the one of the last look. */
final class ArmorQuietTest {
    static void run() {
        Object car = new Object(), other = new Object(), item = new Object();
        ArmorQuiet.armorSame(null);
        Object[] a = { "part", 80, item, 100.0, null, null };
        assert !ArmorQuiet.same(car, a, 6) : "nothing kept yet";
        assert ArmorQuiet.same(car, new Object[] { "part", 80, item, 100.0, null, null }, 6) : "equal values";
        assert !ArmorQuiet.same(car, new Object[] { "part", 79, item, 100.0, null, null }, 6) : "condition";
        assert !ArmorQuiet.same(car, new Object[] { "part", 79, new Object(), 100.0, null, null }, 6) : "another item";
        assert !ArmorQuiet.same(car, a, 6) && ArmorQuiet.same(car, a, 6) : "the last look is the one kept";
        assert !ArmorQuiet.same(other, a, 6) : "another vehicle";
        assert !ArmorQuiet.same(other, a, 5) && !ArmorQuiet.same(other, a, 6) : "part count";
        ArmorQuiet.armorSame(null);
        assert !ArmorQuiet.same(other, a, 6) : "nil lets go";
        ArmorQuiet.armorSame(null);
    }
}
