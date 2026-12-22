package pzbutter;

/** A rewrite that gives up names its reason once (C-441). */
final class MissTest {
    static void run() {
        Miss.take(null);
        assert Miss.take("none").equals("none");
        assert Miss.because("inner") == null;
        Miss.because("outer");
        assert Miss.take("none").equals("inner") : "the innermost reason wins";
        assert Miss.take("none").equals("none") : "reading forgets";
    }
}
