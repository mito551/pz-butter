package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.List;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.UpValue;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoThumpable;

/** A mod handler's early exit, repeated in Java. need()==false only where the handler itself would have done nothing. */
abstract class Filter {
    String name;
    /** need() is the handler's own condition and nothing else: safe without the horde switches (modEventFilters). */
    boolean exact;
    abstract boolean need(Object a, Object b);

    static Object up(LuaClosure c, int i) { return c.upvalues[i].getValue(); }
    static KahluaTable tab(LuaClosure c, int i) { return (KahluaTable) up(c, i); }
    static boolean yes(Object o) { return o != null && o != Boolean.FALSE && !Boolean.FALSE.equals(o); }
    static KahluaTable glob(String n) { return LuaManager.env.rawget(n) instanceof KahluaTable t ? t : null; }
    static Object md(IsoZombie z, String k) { return z.hasModData() ? z.getModData().rawget(k) : null; }

    static Filter make(String h, LuaClosure c) {
        Filter f = switch (Known.kind(h)) {
            case "CombatText" -> new Combat(); case "Ragdoll" -> new Ragdoll(); case "SoundIndicator" -> new Sound(c);
            case "TchernoLib" -> new Tcherno(); case "BHZ" -> new Bhz(tab(c, 0));
            case "Cheval" -> new Cheval(); case "Marz" -> new Marz(); case "Fire" -> new Fire(c);
            case "Boss" -> tab(c, 0).rawget("isBossZombie") instanceof LuaClosure i && Long.toHexString(Events.hash(i.prototype)).equals(Known.BOSS_ID) ? new Boss() : null;
            case "BMCWrap" -> new Keyed(null, "cbyObj");
            case "RTRClient1" -> new Keyed(tab(c, 0), "cbyObj");
            case "RTRClient2" -> new Keyed(tab((LuaClosure) up(c, 0), 0), "cbyObj");
            case "RTRServer" -> new Keyed(tab(c, 0), "byObj");
            case "Encounter" -> new Sprint(tab(c, 0));
            case "Alien" -> new Alien(tab(c, 0)); case "ZomVis" -> new Vis(c, tab(c, 5)); case "PZMCollide" -> new Mutant();
            default -> null;
        };
        if (f != null) { f.name = Known.kind(h); f.exact = f instanceof Combat || f instanceof Ragdoll || f instanceof Sound; }
        return f;
    }

    /** A zombie with a player; the other pairs the mod does not need. */
    static final class Mutant extends Filter { boolean need(Object a, Object b) { return a instanceof IsoPlayer && b instanceof IsoZombie || b instanceof IsoPlayer && a instanceof IsoZombie; } }

    /** RagdollsInMP: the handler acts on dead zombies only. */
    static final class Ragdoll extends Filter { boolean need(Object a, Object b) { return ((IsoZombie) a).isDead(); } }

    /**
     * VisualSoundsKA SDI.ZUpdate: up-values 0 enabled, 1 and 2 the player's position, 3 the squared range, 4 its own random
     * object. Inside the range it rolls random(0, 25 + 10 * distance) and acts on a 1 alone. The random object is replaced by one
     * whose seed is drawn here for every roll: the roll is made here, and on a 1 the seed is set back, so the handler rolls the same 1.
     */
    static final class Sound extends Filter {
        final LuaClosure c;
        final java.util.Random seeds = new java.util.Random(), roll = new java.util.Random();
        final boolean rolls;
        Sound(LuaClosure c) {
            this.c = c;
            rolls = c.upvalues.length > 4 && up(c, 4) instanceof java.util.Random;
            if (rolls) c.upvalues[4].setValue(roll);
        }
        boolean need(Object a, Object b) {
            if (!yes(up(c, 0))) return false;
            IsoZombie z = (IsoZombie) a;
            double dx = (Double) up(c, 1) - z.getX(), dy = (Double) up(c, 2) - z.getY();
            double d2 = dx * dx + dy * dy;
            return d2 < (Double) up(c, 3) && (!rolls || hit(seeds.nextLong(), d2));
        }
        /** The handler's roll for this squared distance comes out as 1; the random object is then left ready to repeat it. */
        boolean hit(long seed, double d2) {
            roll.setSeed(seed);
            if (roll.nextInt((int) (25 + Math.pow(d2, 0.5) * 10) + 1) != 1) return false;
            roll.setSeed(seed);
            return true;
        }
    }

    static final class Combat extends Filter {
        boolean need(Object a, Object b) {
            IsoZombie z = (IsoZombie) a; if (z.isOnFire()) return true;
            KahluaTable g = glob("CombatTextCache");
            if (g == null || !(g.rawget("TrackingList") instanceof KahluaTable t)) return true;
            return !t.isEmpty() && t.rawget(z.getUID()) != null;
        }
    }

    static final class Tcherno extends Filter {
        int frame = -1; boolean any;
        boolean need(Object a, Object b) {
            if (!(((IsoZombie) a).getTarget() instanceof IsoPlayer)) return false;
            if (frame != HordeCore.frame) { frame = HordeCore.frame; any = any(); }
            return any;
        }
        static boolean any() {
            KahluaTable p = glob("PlaVar"); if (p == null) return true;
            Object k = p.rawget("MDKey"), v = p.rawget("ZombiesDontAttack");
            if (!(k instanceof String s) || v == null) return true;
            KahluaTable m = zombie.world.moddata.ModData.get(s); if (m == null) return false;
            KahluaTableIterator i = m.iterator();
            while (i.advance()) if (i.getValue() instanceof KahluaTable t && yes(t.rawget(v))) return true;
            return false;
        }
    }

    static final class Bhz extends Filter {
        final KahluaTable t; Bhz(KahluaTable t) { this.t = t; }
        boolean need(Object a, Object b) { IsoZombie z = (IsoZombie) a; return "AttackVehicleState".equals(z.getCurrentStateName()) || !t.isEmpty() && t.rawget(z) != null; }
    }

    static final class Cheval extends Filter {
        boolean need(Object a, Object b) {
            IsoZombie z = (IsoZombie) a; if (z.isDead()) return false;
            IsoGridSquare s = z.getCurrentSquare(); if (s == null) return false;
            if (has(s)) return true;
            IsoCell c = IsoWorld.instance.currentCell; int x = s.getX(), y = s.getY(), q = s.getZ();
            return has(c.getGridSquare(x + 1, y, q)) || has(c.getGridSquare(x - 1, y, q)) || has(c.getGridSquare(x, y + 1, q)) || has(c.getGridSquare(x, y - 1, q));
        }
        static boolean has(IsoGridSquare s) {
            if (s == null) return false;
            List<IsoObject> l = s.getSpecialObjects();
            for (int i = 0, n = l.size(); i < n; i++)
                if (l.get(i) instanceof IsoThumpable t && t.hasModData() && yes(t.getModData().rawget("ChevalType"))) return true;
            return false;
        }
    }

    static final class Marz extends Filter { boolean need(Object a, Object b) { return !yes(md((IsoZombie) a, "MarzGuns_ZombieAttachmentsSynced")); } }

    /** The handler counts burning calls; for the rest it only clears counters - and clears them once in 16 calls. */
    static final class Fire extends Filter {
        final LuaClosure c; int n; Fire(LuaClosure c) { this.c = c; }
        boolean need(Object a, Object b) {
            if (((IsoZombie) a).isOnFire()) return true;
            boolean e = true;
            for (UpValue u : c.upvalues) if (u.getValue() instanceof KahluaTable t && !t.isEmpty()) e = false;
            return !e && (++n & 15) == 0;
        }
    }

    static final class Boss extends Filter {
        boolean need(Object a, Object b) {
            IsoZombie z = (IsoZombie) a;
            if (!z.hasModData()) return true;
            KahluaTable m = z.getModData();
            if (m.rawget("ProjectALifeOwned") == Boolean.TRUE) return false;
            if (!Boolean.FALSE.equals(m.rawget("bossIs")) || !(m.rawget("bossPoid") instanceof Double d) || d != z.getPersistentOutfitID() || z.shouldDressInRandomOutfit()) return true;
            String o = z.getOutfitName();
            return o == null || o.startsWith("BossZombie");
        }
    }

    static final class Keyed extends Filter {
        final KahluaTable r; final String k; Keyed(KahluaTable r, String k) { this.r = r; this.k = k; }
        boolean need(Object a, Object b) {
            KahluaTable r = this.r != null ? this.r : glob("RTR");
            return r != null && !(r.rawget(k) instanceof KahluaTable t && (t.isEmpty() || t.rawget(a) == null));
        }
    }

    static final class Sprint extends Filter {
        final KahluaTable t; Sprint(KahluaTable t) { this.t = t; }
        boolean need(Object a, Object b) { return !t.isEmpty() && t.rawget(a) != null; }
    }

    static final class Alien extends Filter {
        final KahluaTable t; Alien(KahluaTable t) { this.t = t; }
        boolean need(Object a, Object b) {
            IsoZombie z = (IsoZombie) a; if (z.isDead()) return false;
            if (!yes(md(z, "RT_notAlien"))) return true;
            String o = z.getOutfitName();
            return o != null && t.rawget(o) != null;
        }
    }

    /** The mod has its own queue by time: before the appointed moment it exits at once. */
    static final class Vis extends Filter {
        final LuaClosure c; Vis(LuaClosure c, KahluaTable t) { this.c = c; }
        boolean need(Object a, Object b) {
            if (yes(up(c, 0)) || !yes(up(c, 1))) return false;
            if (yes(up(c, 2))) return true;
            return !(up(c, 5) instanceof KahluaTable t && t.rawget(a) instanceof Double s && s >= 0 && up(c, 7) instanceof Double n && n < s && up(c, 9) instanceof Double d && n <= d);
        }
    }
}
