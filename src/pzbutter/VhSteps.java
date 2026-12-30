package pzbutter;

/**
 * C-564, Viewpoint Immersive Weathers: the driven car is simulated in steps of 1/600 s, at most 24 of them (40 ms) in one game step, and the rest of
 * the time is thrown away. With 20 game steps a second the car so covers four fifths of its way, and it slows down and catches up with every change
 * of the frame rate (recorded drive of 2026-12-30: 68 % of its way in game steps of 50 to 70 ms, 47 % in longer ones). The limit is 100 ms here; the
 * steps themselves stay as they are.
 * Off for a comparison: {@code -Dpzbutter.vh.fullSteps=false}.
 */
final class VhSteps {
    private VhSteps() {}

    static final String CLS = "wt/immersive/StructuralVehicles";
    static final double SECONDS = 0.1;   // a stop longer than this still loses time: better than a leap
    static final int STEPS = 60;

    static byte[] advance(byte[] bytes, ClassLoader loader) {
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vh.fullSteps"))) return Miss.because("VhSteps: switched off");
        return Edit.in(bytes, loader, CLS, "advance", Edit.at(1, Edit.constant(0.04), (cb, e, n) -> cb.loadConstant(SECONDS)), Edit.at(1, Edit.constant(24), (cb, e, n) -> cb.loadConstant(STEPS)));
    }
}
