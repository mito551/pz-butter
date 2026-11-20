package zvffix;

/**
 * Port of ZombieVisibilityFix_init.lua lines 415-510 (calculateCone), a pure formula. The caller
 * reads the thirteen values from the game and passes plain numbers; Lua's lazily-read dayStr is
 * the same getDayLightStrength() value within a frame, so one read covers all three uses.
 */
public final class Cone {
    private Cone() {}

    /** The mod's getLuma (lines 379-391) reduced to its arithmetic. */
    public static double luma(double r, double g, double b) {
        return r * 0.299 + g * 0.587 + b * 0.114;
    }

    public static double cone(boolean inVehicle, double fatigue, boolean fatigueAtMax, int drunkLevel,
                             double intoxication, int panicLevel, double luma, boolean inRoom,
                             double dayStrength, boolean eagleEyed, boolean nightVision,
                             boolean headlightsLit, double wornMultiplier) {
        double c;

        if (!inVehicle) {
            c = 144 - 72 * fatigue;

            if (c > 144) c = 144;

            if (fatigueAtMax) c = c - 36;

            if (drunkLevel >= 2) c = c - 0.36 * intoxication;

            if (panicLevel == 4) c = c - 36;

            if (inRoom) {
                c = c - 126 * (1 - luma);
            } else {
                c = c - 126 * (1 - Math.max(dayStrength, luma));
            }

            c = c > 18 ? (c < 180 ? c : 180) : 18; // clamp(c, 18, 180)

            if (eagleEyed) c = c + 36 * dayStrength;

            if (nightVision) c = c + 36 * (1 - dayStrength);
        } else {
            double dayInv = 1 - dayStrength;

            c = 324 - 540 * dayInv;

            if (fatigueAtMax) c = c - 36;

            if (drunkLevel >= 2) c = c - 0.36 * intoxication;

            if (panicLevel == 4) c = c - 36;

            if (nightVision) c = c + 36 * dayInv;

            if (headlightsLit && c < 36) c = 36;
        }

        c = c * wornMultiplier;

        return c > 18 ? (c < 360 ? c : 360) : 18; // clamp(c, 18, 360)
    }
}
