package pzbutter;

/** Plan 39 C9: Gradual Stress GS-1 arithmetic (was PZButter_GradualStress' StressTest). */
final class GsTest {
    static void eq(double got, double want, String what) {
        // bit-exact: the port must keep the Lua's operation order
        assert Double.doubleToLongBits(got) == Double.doubleToLongBits(want) : what + ": got " + got + " want " + want;
    }

    /** GS-3: the quiet check may only say yes where the mod's own handler would change nothing. */
    static void quiet() {
        assert GsStress.unmoved(0.5, 0.5, 1) && GsStress.unmoved(0.5, 0.500009, 1) : "within the mod's epsilon";
        assert !GsStress.unmoved(0.5, 0.50002, 1) && !GsStress.unmoved(null, 0.5, 1) && !GsStress.unmoved(Double.NaN, 0.5, 1) : "moved, or nothing to compare with";
        assert GsStress.unmoved(0.5, 0.9, 0.5) && GsStress.unmoved(0.0, -3, 1) && GsStress.unmoved(0.0, Double.NaN, 1) : "clamped as the mod reads it";
        assert GsStress.sameMinute(10.0, 10.0) && GsStress.sameMinute(10.0, 10.99) : "inside the minute";
        assert !GsStress.sameMinute(10.0, 11.0) && !GsStress.sameMinute(10.0, 9.9) && !GsStress.sameMinute(null, 10) : "a minute passed, or time ran back";

        var platform = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var state = platform.newTable(); var floors = platform.newTable(); var data = platform.newTable();
        Object etw = new Object();
        assert !GsStress.floorZero(state, floors, etw, data) : "no floor read yet";
        state.rawset("_externalBaseFloor", 0.0);
        assert GsStress.floorZero(state, floors, null, data) : "no provider";
        floors.rawset("ETW_Alcoholic.withdrawal", etw);
        assert GsStress.floorZero(state, floors, etw, data) && !GsStress.floorZero(state, floors, null, data) : "only the known provider";
        var traits = platform.newTable(); var alcohol = platform.newTable();
        traits.rawset("AlcoholicSystem", alcohol); data.rawset("EvolvingTraitsWorld", traits);
        alcohol.rawset("WithdrawalSeverity", 0.0);
        assert GsStress.floorZero(state, floors, etw, data) : "no withdrawal";
        alcohol.rawset("WithdrawalSeverity", 5.0);
        assert !GsStress.floorZero(state, floors, etw, data) : "withdrawal running";
        alcohol.rawset("WithdrawalSeverity", 0.0); floors.rawset("another", new Object());
        assert !GsStress.floorZero(state, floors, etw, data) : "a second provider";
        floors.rawset("another", null); state.rawset("_externalBaseFloor", 0.2);
        assert !GsStress.floorZero(state, floors, etw, data) : "a floor to take back";
    }

    static void run() {
        quiet();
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
