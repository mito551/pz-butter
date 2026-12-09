package pzbutter.vaf;

import java.util.Map;
import viewpoint.render.TorchBeam;

/**
 * Pure math: turns Viewpoint 0.1.7's flashlight beam into the beam of one Advanced Flashlight mode.
 * A TorchBeam is (intensity, reach, hot, edge, spill, soft, rings, hole, seed, near, falloff); hot and edge are radians.
 * The mode numbers come from the stock mod's own [flood]/[spot]/[throw] keys, so its ini and in-game settings still apply.
 */
final class Tune {
    private Tune() {}

    /** One mode: half-angle of the cone in degrees, hot spot as a share of it, reach and strength as multipliers of Viewpoint's beam. */
    record Mode(float edgeDeg, float hotShare, float reachScale, float strength) {}

    static float get(Map<String, Float> eff, String key, float def) {
        Float v = eff == null ? null : eff.get(key);
        return v == null || v.isNaN() ? def : v;
    }

    static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    /** The stock keys: spot.flashCos (cosine of the half-angle), spot.flashRange, spot.flashStrength, flashHot. */
    static Mode mode(Map<String, Float> eff) {
        float cos = clamp(get(eff, "spot.flashCos", 0.9f), 0.2f, 0.999f);
        float range = get(eff, "spot.flashRange", 80f);
        float strength = get(eff, "spot.flashStrength", 3.5f);
        float hot = get(eff, "flashHot", 0.1f);
        return new Mode(
            clamp((float) Math.toDegrees(Math.acos(cos)), 8f, 75f),
            clamp(0.2f + 0.7f * hot, 0.2f, 0.7f),
            clamp((float) Math.sqrt(Math.max(range, 1f) / 80f), 0.4f, 2.2f),
            clamp(strength / 3.5f, 0.5f, 1.6f));
    }

    /**
     * Brightness left at a battery level (0..1; negative = unknown = full). Linear from 1 at full to dimAt20 at 20 %,
     * then on to empty at 0 (the stock keys batteryDimAt20 and batteryEmptyBrightness).
     */
    static float battery(float level, float dimAt20, float empty) {
        if (level < 0f) return 1f;
        level = Math.min(level, 1f);
        float b = level >= 0.2f
            ? 1f - (1f - dimAt20) * (1f - level) / 0.8f
            : dimAt20 + (empty - dimAt20) * (0.2f - level) / 0.2f;
        return clamp(b, 0.05f, 1f);
    }

    /** Strobe: 8 flashes a second, on 45 % of each cycle, 12 % light in between. */
    static float strobe(long nanos) {
        double ph = (nanos % 125_000_000L) / 125_000_000.0;
        return ph < 0.45 ? 1f : 0.12f;
    }

    /** Reach never goes past this many squares (Viewpoint's own limit for the reach setting is 80). */
    static final float MAX_REACH = 70f;

    static TorchBeam apply(TorchBeam b, Mode m, float brightness) {
        float edge = (float) Math.toRadians(m.edgeDeg());
        float intensity = b.intensity() * m.strength() * brightness;
        float reach = Math.min(MAX_REACH, b.reach() * m.reachScale() * (float) Math.sqrt(brightness));
        return new TorchBeam(intensity, reach, edge * m.hotShare(), edge, b.spill(), b.soft(), b.rings(), b.hole(),
            b.seed(), b.near(), b.falloff());
    }
}
