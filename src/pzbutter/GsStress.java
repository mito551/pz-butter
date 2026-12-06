package pzbutter;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.GameTime;
import zombie.WorldSoundManager;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.characters.Stats;
import zombie.characters.Moodles.Moodles;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.scripting.objects.CharacterTrait;
import zombie.scripting.objects.MoodleType;

// TODO: Variant rounds (V-012)
/**
 * GS-1: GradualStress_Runtime.lua Runtime.updatePlayer (lines 61-106) in one Lua-to-Java call.
 *
 * Game methods used (javap, 42.22):
 *   IsoGameCharacter: boolean isDead(), isGodMod(), isAsleep(), isDraggingCorpse(), hasTrait(CharacterTrait),
 *     Stats getStats(), Moodles getMoodles(), String getBedType(), float getTotalBlood(),
 *     float getClothingDiscomfortModifier(), getVehicleDiscomfortModifier()
 *   IsoMovingObject: float getX(), getY(), getZ()
 *   Stats: float get(CharacterStat); boolean set(CharacterStat, float)
 *   Moodles: int getMoodleLevel(MoodleType)
 *   GameTime: static field instance; float getMultiplier(), getDeltaMinutesPerDay()
 *   WorldSoundManager: static field instance; float getStressFromSounds(int, int, int)
 *   GameClient.client, GameServer.server (what the Lua isClient()/isServer() read)
 * Every float is widened to double at once; sums and products run left to right as the Lua lines are written.
 */
public final class GsStress {
    private GsStress() {}

    static double soundPart(double stressFromSounds, double bSounds, double soundScale) {
        return stressFromSounds * bSounds * soundScale;
    }

    static double bloodPart(double totalBlood, double bHemophobic, double multiplier, double deltaMinutes, double bloodScale) {
        return totalBlood * bHemophobic * (multiplier / 0.8) * deltaMinutes * bloodScale;
    }

    static double modifier(double clothing, double vehicle, boolean dragging, boolean asleep, String bed,
                           int hypo, int hyper, int wet, double intoxication) {
        double m = clothing + vehicle + (dragging ? 0.3 : 0);
        if (asleep) {
            double add = 0;
            if (bed != null) {
                switch (bed) {
                    case "badBed": add = 0.3; break;
                    case "badBedPillow": add = 0.2; break;
                    case "floor": add = 0.5; break;
                    case "floorPillow": add = 0.4; break;
                    default: break;
                }
            }
            m = m + add;
        }
        m = m + 0.1 * (double) (hypo + hyper + wet);
        return m * (1 - 0.5 * intoxication / 100);
    }

    static double discomfortPart(double bDiscomfort, double discomfort, double modifier,
                                 double multiplier, double deltaMinutes, double discomfortScale) {
        double malus = modifier > 1 ? 3 + (modifier - 1) * 9 : 3;
        return bDiscomfort * discomfort * malus * multiplier * deltaMinutes * discomfortScale;
    }

    static double decreasePart(double bDecrease, double multiplier, double deltaMinutes) {
        return bDecrease * multiplier * deltaMinutes;
    }

    /** GradualStress.clamp(v, 0, 1): a value that is NaN or infinite gives the minimum. */
    static double clamp01(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return 0.0;
        if (v < 0.0) return 0.0;
        if (v > 1.0) return 1.0;
        return v;
    }

    private static boolean has(IsoPlayer p, CharacterTrait t) {
        return t != null && p.hasTrait(t);
    }

    /** true: handled (nothing more to do). false: nothing was written, Lua runs the original. */
    @LuaMethod(name = "gsStressUpdate", global = true)
    public static boolean update(Object player, boolean enabled,
            double soundScale, double bloodScale, double discomfortScale,
            double bSounds, double bHemophobic, double bDiscomfort, double bDecrease) {
        try {
            if (!(player instanceof IsoPlayer)) return false;
            IsoPlayer p = (IsoPlayer) player;
            if (p.isDead()) return true;
            if (GameClient.client && !GameServer.server) return true;
            Stats stats = p.getStats();
            GameTime time = GameTime.instance;
            double multiplier = time.getMultiplier();
            double deltaMinutes = time.getDeltaMinutesPerDay();
            double delta = 0.0;
            if (!has(p, CharacterTrait.DEAF)) {
                delta = delta + soundPart(WorldSoundManager.instance.getStressFromSounds(
                    (int) Math.floor((double) p.getX()), (int) Math.floor((double) p.getY()),
                    (int) Math.floor((double) p.getZ())), bSounds, soundScale);
            }
            if (has(p, CharacterTrait.HEMOPHOBIC)) {
                delta = delta + bloodPart(p.getTotalBlood(), bHemophobic, multiplier, deltaMinutes, bloodScale);
            }
            if (!p.isGodMod()) {
                Moodles moodles = p.getMoodles();
                if (moodles.getMoodleLevel(MoodleType.UNCOMFORTABLE) >= 1
                        && (double) stats.get(CharacterStat.STRESS) < 1) {
                    double mod = modifier(p.getClothingDiscomfortModifier(), p.getVehicleDiscomfortModifier(),
                        p.isDraggingCorpse(), p.isAsleep(), p.isAsleep() ? p.getBedType() : null,
                        moodles.getMoodleLevel(MoodleType.HYPOTHERMIA), moodles.getMoodleLevel(MoodleType.HYPERTHERMIA),
                        moodles.getMoodleLevel(MoodleType.WET), stats.get(CharacterStat.INTOXICATION));
                    delta = delta + discomfortPart(bDiscomfort, stats.get(CharacterStat.DISCOMFORT), mod,
                        multiplier, deltaMinutes, discomfortScale);
                }
            }
            if (!enabled && !p.isAsleep()) {
                delta = delta - decreasePart(bDecrease, multiplier, deltaMinutes);
            }
            if (delta != 0.0) {
                stats.set(CharacterStat.STRESS, (float) clamp01((double) stats.get(CharacterStat.STRESS) + delta));
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
