package pzbutter;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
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

    static final String LEDGER = "GradualStress", PENDING = "GradualStressNewCharacterPending";
    static final double EPSILON = 0.00001, MINUTE = 1.0;

    /** A value the mod wrote and one it reads now, after its clamp to 0..max, are the same within its EPSILON. */
    static boolean unmoved(Object written, double raw, double max) {
        if (!(written instanceof Double w)) return false;
        double v = Double.isNaN(raw) || Double.isInfinite(raw) || raw < 0 ? 0 : Math.min(raw, max);
        return Math.abs(v - w) <= EPSILON;   // a NaN in the ledger answers false
    }

    /** No game minute has passed since the ledger's last step, and time did not run backwards. */
    static boolean sameMinute(Object last, double now) {
        return last instanceof Double l && now >= l && now - l < MINUTE;
    }

    /** The stress floor the mod would read now is 0, as it already is on the ledger. etwFloor: its one known provider. */
    static boolean floorZero(KahluaTable state, KahluaTable providers, Object etwFloor, KahluaTable modData) {
        if (!(state.rawget("_externalBaseFloor") instanceof Double f) || f != 0.0) return false;
        if (providers.isEmpty()) return true;
        KahluaTableIterator it = providers.iterator();
        while (it.advance()) if (etwFloor == null || it.getValue() != etwFloor) return false;
        // that provider answers 0 at once unless Evolving Traits World has a withdrawal running
        if (!(modData.rawget("EvolvingTraitsWorld") instanceof KahluaTable etw)) return true;
        Object system = etw.rawget("AlcoholicSystem");
        if (!(system instanceof KahluaTable a)) return true;
        Object severity = a.rawget("WithdrawalSeverity");
        return severity == null || severity instanceof Double d && d <= 0;
    }

    /**
     * GS-3: true when GradualStress_Controller.lua's processLocalPlayer would only read: the ledger is the one it last
     * worked on, neither stress stat moved, no game minute passed and the external floor stays 0. Writes nothing.
     */
    @LuaMethod(name = "gsStressQuiet", global = true)
    public static boolean quiet(Object player, Object ledger, Object providers, Object etwFloor, boolean smooth, double nicotineMax) {
        try {
            if (!(player instanceof IsoPlayer p) || !(ledger instanceof KahluaTable state)
                || !(providers instanceof KahluaTable floors) || GameClient.client || p.isDead()) return false;
            KahluaTable data = p.getModData();
            if (data.rawget(LEDGER) != state || data.rawget(PENDING) != null || state.rawget("writing") == Boolean.TRUE) return false;
            Stats stats = p.getStats();
            return unmoved(state.rawget("lastWrittenBase"), stats.get(CharacterStat.STRESS), 1)
                && (!smooth || unmoved(state.rawget("lastWrittenNicotine"), stats.get(CharacterStat.NICOTINE_WITHDRAWAL), nicotineMax))
                && sameMinute(state.rawget("lastWorldMinute"), GameTime.instance.getWorldAgeHours() * 60.0)
                && floorZero(state, floors, etwFloor, data);
        } catch (Throwable t) {
            return false;
        }
    }
}
