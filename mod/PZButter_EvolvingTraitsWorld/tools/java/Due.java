package etw.perf;

import java.util.ArrayList;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.BodyDamage.BodyPart;
import zombie.characters.BodyDamage.BodyPartType;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.characters.Stats;
import zombie.scripting.objects.CharacterTrait;

/**
 * Which of the per-tick trait functions would do anything this tick. Each test only repeats the early way out of the
 * mod's own function (ETW_HealthTraits, ETW_CombatTraits, 14.6.4); whatever it cannot rule out counts as due, and the
 * mod's function decides. Two ways out also write one number, and so does this: the bouncer countdown and the endurance
 * quick rest remembers while the player is not sitting. Indefatigable's protection is kept up here until it expires. ETW_EventsOrchestrator.lua runs the branches named in the table it gets, or all for nil.
 */
public final class Due {
    private Due() {}

    static final int PAIN = 1, NOODLE = 2, BONES = 4, GLASS = 8, BOUNCER = 16, INDEFATIGABLE = 32, ANTIGUN = 64, REST = 128, ROLLED = 256, ALL = -1;
    private static final String[] NAMES = { "pain", "noodle", "bones", "glass", "bouncer", "indefatigable", "antigun", "rest" };

    private static KahluaTable sandbox, out;
    private static CharacterTrait pain, noodle, brittle, strong, glass, bouncer, indefatigable, antigun, rest;
    /** The ETW table each player's last full run worked on: a new or migrated one takes a full run first. */
    private static final WeakHashMap<IsoPlayer, KahluaTable> checked = new WeakHashMap<>();

    /** Traits in the order of TICK_TRAITS in ETW_EventsOrchestrator.lua. False: the caller keeps the plain gate. */
    @LuaMethod(name = "etwPerfTraitWork", global = true)
    public static boolean setup(Object sandboxVars, Object traits) {
        if (!(sandboxVars instanceof KahluaTable sb) || !(traits instanceof KahluaTable t) || t.len() != 9) return false;
        CharacterTrait[] c = new CharacterTrait[9];
        for (int i = 0; i < 9; i++) {
            if (!(t.rawget(i + 1) instanceof CharacterTrait x)) return false;
            c[i] = x;
        }
        pain = c[0]; noodle = c[1]; brittle = c[2]; strong = c[3]; glass = c[4];
        bouncer = c[5]; indefatigable = c[6]; antigun = c[7]; rest = c[8];
        sandbox = sb;
        out = LuaManager.platform.newTable();
        checked.clear();
        return true;
    }

    static void ran(IsoPlayer p, KahluaTable data) {
        KahluaTable etw = Tick.table(data, "EvolvingTraitsWorld");
        if (etw != null) checked.put(p, etw);
    }

    static KahluaTable table(int due) {
        if (due == ALL) return null;
        for (int i = 0; i < NAMES.length; i++) out.rawset(NAMES[i], (due & 1 << i) != 0 ? Boolean.TRUE : null);
        return out;
    }

    static int of(IsoPlayer p, KahluaTable data) {
        KahluaTable etw = Tick.table(data, "EvolvingTraitsWorld");
        if (etw == null || checked.get(p) != etw) return ALL;
        int due = 0;
        Stats stats = p.getStats();
        if (p.hasTrait(pain) && !(sandbox.rawget("PainToleranceThreshold") instanceof Double max && stats.get(CharacterStat.PAIN) <= max)) due |= PAIN;
        if (p.hasTrait(noodle) && (p.isRunning() || p.isSprinting())) due |= NOODLE;
        if ((p.hasTrait(brittle) || p.hasTrait(strong)) && !bonesSame(p, etw)) due |= BONES;
        if (p.hasTrait(glass)) due |= GLASS;
        // Indefatigable's two minutes of protection come after these three in the mod's order, and after a new injury they have to
        boolean guarded = etw.rawget("IndefatigableProtectionExpiresAt") instanceof Double d && d > 0;
        if (guarded && (due & (NOODLE | BONES | GLASS)) != 0) return ALL;
        // the function can only act on low health (the trigger setting is clamped to at most 40) or four zombies at hand
        if (p.hasTrait(indefatigable) && !spent(etw) && (!(p.getBodyDamage().getHealth() > 40) || Nearby.scan(p, 1.5, null) >= 4)) return ALL;
        // these write: only past the last way to a full run, which would count the same tick again
        if (guarded) {
            protect(p, stats);
            due &= ~PAIN;   // it only caps the pain that is now 0
        }
        if (p.hasTrait(bouncer)) due |= bouncer(p, etw);
        if (truthy(etw.rawget("AntiGunAimingXPCheckPending"))) due |= ANTIGUN;
        if (p.hasTrait(rest) && restDue(p, etw, stats.get(CharacterStat.ENDURANCE))) due |= REST;
        return due;
    }

    /** Indefatigable's protection runs and has not expired, and no starting injury is recorded: the only running state is one this can keep up. */
    static boolean onlyProtected(KahluaTable etw) {
        return etw.rawget("IndefatigableProtectionExpiresAt") instanceof Double until && until > 0 && System.currentTimeMillis() < until && !Tick.injured(etw);
    }

    /** ETW_HealthTraits.indefatigableProtection before it expires: no pain, and no wound slows the player. */
    private static void protect(IsoPlayer p, Stats stats) {
        stats.set(CharacterStat.PAIN, 0);
        ArrayList<BodyPart> parts = p.getBodyDamage().getBodyParts();
        for (int i = 0; i < parts.size(); i++) {
            BodyPart part = parts.get(i);
            if (part.getScratchSpeedModifier() < 100) part.setScratchSpeedModifier(100);
            if (part.getCutSpeedModifier() < 100) part.setCutSpeedModifier(100);
            if (part.getDeepWoundSpeedModifier() < 100) part.setDeepWoundSpeedModifier(100);
            if (part.getBurnSpeedModifier() < 100) part.setBurnSpeedModifier(100);
        }
    }

    /** Every body part's fracture time is the one in the snapshot, so a pass would only write the same numbers. */
    private static boolean bonesSame(IsoPlayer p, KahluaTable etw) {
        KahluaTable system = Tick.table(etw, "InjurySnapshotSystem");
        if (system == null) return true;
        KahluaTable snaps = Tick.table(system, "FractureTimeSnapshots");
        if (snaps == null) return false;
        ArrayList<BodyPart> parts = p.getBodyDamage().getBodyParts();
        for (int i = 0; i < parts.size(); i++) {
            BodyPart part = parts.get(i);
            if (!same(snaps.rawget(BodyPartType.ToString(part.getType())), part.getFractureTime())) return false;
        }
        return true;
    }

    /** Indefatigable is used up or on cooldown: its function returns before it looks at health or zombies, however many crowd the player. */
    static boolean spent(KahluaTable etw) {
        Object max = sandbox.rawget("IndefatigableUses");
        double uses = max == null ? 1 : max instanceof Double m ? Math.floor(m) : Double.NaN;
        if (uses > 0 && etw.rawget("IndefatigableUses") instanceof Double u && Math.floor(u) >= uses) return true;
        return etw.rawget("IndefatigableCooldownUntilHours") instanceof Double until && zombie.GameTime.getInstance().getWorldAgeHours() < until;
    }

    /** Quick rest adds endurance only to a sitting player who gained some; otherwise it just remembers the current value. */
    private static boolean restDue(IsoPlayer p, KahluaTable etw, float now) {
        Object last = etw.rawget("QuickRestLastEndurance");
        if (same(last, now)) return false;
        if (!(last instanceof Double before) || now > before && (p.isSitOnGround() || p.isSittingOnFurniture())) return true;
        etw.rawset("QuickRestLastEndurance", (Object) Double.valueOf(now));
        return false;
    }

    /**
     * With three zombies at hand the mod collects them all and then rolls 1 to 100 against BouncerChance, which mostly
     * fails. The roll is made here first; when it passes, the mod's function runs with its own roll sure to pass
     * (ROLLED, see call), so the odds per tick are the mod's.
     */
    private static int bouncer(IsoPlayer p, KahluaTable etw) {
        if (!(etw.rawget("BouncerCooldownTicks") instanceof Double c)) return BOUNCER;
        if (c > 0) {
            etw.rawset("BouncerCooldownTicks", (Object) Double.valueOf(c - 1));
            return 0;
        }
        Object d = sandbox.rawget("BouncerDistance"), odds = sandbox.rawget("BouncerChance");
        double radius = d == null ? 1.75 : d instanceof Double x ? x : Double.NaN;
        if (!(radius >= 0)) return BOUNCER;
        if (Nearby.scan(p, radius, null) < 3) return 0;
        if (odds != null && !(odds instanceof Double)) return BOUNCER;
        double chance = odds == null ? 5 : (Double) odds;
        return ThreadLocalRandom.current().nextInt(1, 101) > chance ? 0 : BOUNCER | ROLLED;
    }

    /** -Detw.perf.counts=true: every 1,000 runs, one log line with runs and time per set of branches (-1: all of them). */
    private static final boolean COUNTS = Boolean.getBoolean("etw.perf.counts");
    private static final java.util.TreeMap<Integer, long[]> counts = new java.util.TreeMap<>();
    private static int runs;

    private static void count(int due, long ns) {
        long[] c = counts.computeIfAbsent(due, k -> new long[2]);
        c[0]++;
        c[1] += ns;
        if (++runs % 1000 != 0) return;
        StringBuilder b = new StringBuilder("[ETW_Perf] handler runs by due branches:");
        counts.forEach((k, v) -> b.append(' ').append(k).append('=').append(v[0]).append('x').append(v[1] / v[0] / 1000).append("us"));
        System.out.println(b);
    }

    /** Runs the mod's handler for the branches in due. */
    static void call(Object fn, IsoPlayer p, int due) {
        boolean rolled = due != ALL && (due & ROLLED) != 0;
        Object chance = rolled ? sandbox.rawget("BouncerChance") : null;
        if (rolled) sandbox.rawset("BouncerChance", (Object) 100.0);
        long t0 = COUNTS ? System.nanoTime() : 0;
        try {
            LuaManager.caller.protectedCallVoid(LuaManager.thread, fn, p, table(due));
        } finally {
            if (rolled) sandbox.rawset("BouncerChance", chance);
            if (COUNTS) count(due, System.nanoTime() - t0);
        }
    }

    /** A Lua number and a game float are the same number. */
    static boolean same(Object lua, float game) { return lua instanceof Double d && d == (double) game; }

    static boolean truthy(Object lua) { return lua != null && lua != Boolean.FALSE && !Boolean.FALSE.equals(lua); }
}
