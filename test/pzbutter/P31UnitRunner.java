package pzbutter;

/** Plan 31 R5: runs one unit's tests alone (java -ea): slack | tick. */
public final class P31UnitRunner {
    public static void main(String[] a) {
        SlackWorkTest.run();
        System.out.println(a[0] + " tests pass");
    }
}
