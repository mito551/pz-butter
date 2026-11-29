package pzbutter;

/** animalLosFast: only calls that cannot act are counted, the counted ticks equal one at a time, and the rewrite verifies. */
final class AnimalLosTest {
    static void run() {
        check(AnimalLos.onlyTicks(false, 0f) && AnimalLos.onlyTicks(true, 10.01f) && !AnimalLos.onlyTicks(true, 10f) && !AnimalLos.onlyTicks(true, 2f), "who can act");
        java.util.Random r = new java.util.Random(11);
        for (int round = 0; round < 2000; round++) {
            float start = round % 5 == 0 ? -r.nextFloat() : r.nextFloat() * 300, mult = r.nextFloat() * 3;
            int n = r.nextInt(200);
            float want = start;
            for (int i = 0; i < n; i++) {   // the game's three lines
                if (want > 0f) want -= mult;
                if (want < 0f) want = 0f;
            }
            check(Float.floatToIntBits(AnimalLos.ticked(start, mult, n)) == Float.floatToIntBits(want), "ticks " + start + " " + mult + " " + n);
        }
        AnimalLos.begin(null);
        AnimalLos.flush();
        check(AnimalLos.pending() == 0, "nothing pending, nothing touched");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = AnimalLos.rewrite(FastTest.bytes(AnimalLos.ANIMAL + ".class"), l);
        check(out != null && FastTransform.verifyError(out, l) == null, "verifies");
        check(AnimalLos.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        AnimalLos.guard.on = false;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("AnimalLosTest: " + what); }
}
