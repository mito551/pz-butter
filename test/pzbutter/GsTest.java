package pzbutter;

/** Plan 39 C9: Gradual Stress GS-1 arithmetic (was PZButter_GradualStress' StressTest). */
final class GsTest {
    static void eq(double got, double want, String what) {
        // bit-exact: the port must keep the Lua's operation order
        assert Double.doubleToLongBits(got) == Double.doubleToLongBits(want) : what + ": got " + got + " want " + want;
    }

    static void run() {
        // soundPart: 0.5 * 0.25 * 2 = 0.25
        eq(GsStress.soundPart(0.5, 0.25, 2), 0.25, "sound");
        // bloodPart: 2 * 0.5 * (1.6 / 0.8 = 2) * 0.25 * 4 = 2
        eq(GsStress.bloodPart(2, 0.5, 1.6, 0.25, 4), 2.0, "blood");
        // modifier: 0.4 + 0.2 + 0.3 (dragging) = 0.9
        eq(GsStress.modifier(0.4, 0.2, true, false, null, 0, 0, 0, 0), (0.4 + 0.2 + 0.3 + 0.1 * 0.0) * (1 - 0.5 * 0.0 / 100), "mod base");
        // asleep on the floor adds 0.5
        eq(GsStress.modifier(0.4, 0.2, true, true, "floor", 0, 0, 0, 0), (0.4 + 0.2 + 0.3 + 0.5 + 0.1 * 0.0) * (1 - 0.5 * 0.0 / 100), "mod floor");
        eq(GsStress.modifier(0.4, 0.2, true, true, "averageBed", 0, 0, 0, 0), GsStress.modifier(0.4, 0.2, true, false, null, 0, 0, 0, 0), "mod unknown bed");
        eq(GsStress.modifier(0.4, 0.2, true, true, "badBed", 0, 0, 0, 0), (0.4 + 0.2 + 0.3 + 0.3 + 0.1 * 0.0) * (1 - 0.5 * 0.0 / 100), "mod badBed");
        eq(GsStress.modifier(0.4, 0.2, true, true, "badBedPillow", 0, 0, 0, 0), (0.4 + 0.2 + 0.3 + 0.2 + 0.1 * 0.0) * (1 - 0.5 * 0.0 / 100), "mod badBedPillow");
        eq(GsStress.modifier(0.4, 0.2, true, true, "floorPillow", 0, 0, 0, 0), (0.4 + 0.2 + 0.3 + 0.4 + 0.1 * 0.0) * (1 - 0.5 * 0.0 / 100), "mod floorPillow");
        // 0.1 * (1 + 0 + 2) = 0.3 on top of 0.9
        eq(GsStress.modifier(0.4, 0.2, true, false, null, 1, 0, 2, 0), (0.4 + 0.2 + 0.3 + 0.1 * 3.0) * (1 - 0.5 * 0.0 / 100), "mod moodles");
        // intoxication 50: * (1 - 0.5 * 50 / 100) = * 0.75
        eq(GsStress.modifier(0.4, 0.2, true, false, null, 0, 0, 0, 50), (0.4 + 0.2 + 0.3 + 0.1 * 0.0) * (1 - 0.5 * 50.0 / 100), "mod intox");
        // discomfortPart(b=1, discomfort=1, ...): malus 3 under 1, 3 + 0.5 * 9 = 7.5 at 1.5, 3 at exactly 1 (not > 1)
        eq(GsStress.discomfortPart(1, 1, 0.9, 1, 1, 1), 3.0, "disc low");
        eq(GsStress.discomfortPart(1, 1, 1.5, 1, 1, 1), 7.5, "disc high");
        eq(GsStress.discomfortPart(1, 1, 1.0, 1, 1, 1), 3.0, "disc edge");
        eq(GsStress.discomfortPart(2, 0.5, 1.5, 2, 0.5, 4), 2 * 0.5 * 7.5 * 2 * 0.5 * 4, "disc scales");
        // decrease: 1 * 2 * 0.5 = 1
        eq(GsStress.decreasePart(1, 2, 0.5), 1.0, "decrease");
        eq(GsStress.clamp01(-0.1), 0, "clamp lo");
        eq(GsStress.clamp01(1.2), 1, "clamp hi");
        eq(GsStress.clamp01(0.3), 0.3, "clamp mid");
        // GradualGsStress.clamp: a non-finite value gives the minimum
        eq(GsStress.clamp01(Double.NaN), 0, "clamp nan");
        eq(GsStress.clamp01(Double.POSITIVE_INFINITY), 0, "clamp +inf");
        eq(GsStress.clamp01(Double.NEGATIVE_INFINITY), 0, "clamp -inf");
        assert !GsStress.update(null, true, 1, 1, 1, 1, 1, 1, 1);
        assert !GsStress.update("x", true, 1, 1, 1, 1, 1, 1, 1);
        System.out.println("[GsTest] ok");
    }
}
