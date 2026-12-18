package pzbutter;

import zombie.characters.IsoZombie;
import zombie.ai.states.ZombieIdleState;
import zombie.ai.states.WalkTowardState;
import zombie.ai.states.PathFindState;
import zombie.ai.states.ZombieSittingState;
import zombie.characters.IsoPlayer;
import zombie.core.skinnedmodel.IGrappleable;

/** Calm: whether a zombie's update is safe to count as calm. */
final class Calm {
    private Calm() {}

    record Facts(boolean zombie, boolean dead, boolean fakeDead, boolean stateOk, boolean hasTarget,
                 boolean inVehicle, boolean onFire, boolean ragdoll, boolean thumping, boolean grappling,
                 boolean grappled, boolean onFloor, boolean knockedDown, boolean crawling, boolean attacking,
                 float nearestPlayerDist) {}

    static boolean test(Facts f) { return reason(f) == 0; }

    /** Names for {@link #reason}; index 0 = calm. */
    static final String[] REASONS = {"calm", "notZombie", "dead", "fakeDead", "target", "vehicle", "fire", "ragdoll", "thump",
            "grappling", "grappled", "floor", "knockedDown", "crawling", "attacking", "state", "player12"};

    /** The first fact that keeps the zombie off the calm list, as an index into {@link #REASONS}; 0 when calm. */
    static int reason(Facts f) {
        if (!f.zombie()) return 1;
        if (f.dead()) return 2;
        if (f.fakeDead()) return 3;
        if (f.hasTarget()) return 4;
        if (f.inVehicle()) return 5;
        if (f.onFire()) return 6;
        if (f.ragdoll()) return 7;
        if (f.thumping()) return 8;
        if (f.grappling()) return 9;
        if (f.grappled()) return 10;
        if (f.onFloor()) return 11;
        if (f.knockedDown()) return 12;
        if (f.crawling()) return 13;
        if (f.attacking()) return 14;
        if (!f.stateOk()) return 15;
        return f.nearestPlayerDist() > 12.0f ? 0 : 16;
    }

    static Facts of(Object movingObject) {
        try {
        if (!(movingObject instanceof IsoZombie z)) {
            return new Facts(false, false, false, false, false, false, false, false, false, false,
                    false, false, false, false, false, Float.MAX_VALUE);
        }
        boolean stateOk;
        try {
            Object s = z.getCurrentState();
            stateOk = s == ZombieIdleState.instance() || s == WalkTowardState.instance()
                    || s == PathFindState.instance() || s == ZombieSittingState.instance();
        } catch (Throwable t) { stateOk = false; }
        boolean hasTarget, inVehicle, onFire, ragdoll, thumping, grappling, grappled, dead, fakeDead, onFloor, knockedDown, crawling, attacking;
        try { hasTarget = z.getTarget() != null; } catch (Throwable t) { hasTarget = true; }
        try { inVehicle = z.getVehicle() != null; } catch (Throwable t) { inVehicle = true; }
        try { onFire = z.isOnFire(); } catch (Throwable t) { onFire = true; }
        try { ragdoll = z.isRagdoll(); } catch (Throwable t) { ragdoll = true; }
        try { thumping = z.getThumpTarget() != null; } catch (Throwable t) { thumping = true; }
        // grappling via getGrappleable, direct calls
        boolean gr = false, grl = false;
        try {
            IGrappleable g = z.getGrappleable();
            if (g != null) {
                gr = g.isGrappling();
                grl = g.isBeingGrappled();
            }
        } catch (Throwable t) { gr = true; grl = true; }
        grappling = gr; grappled = grl;
        try { dead = z.isDead(); } catch (Throwable t) { dead = true; }
        try { fakeDead = z.isFakeDead(); } catch (Throwable t) { fakeDead = true; }
        try { onFloor = z.isOnFloor(); } catch (Throwable t) { onFloor = true; }
        try { knockedDown = z.isKnockedDown(); } catch (Throwable t) { knockedDown = true; }
        try { crawling = z.isCrawling(); } catch (Throwable t) { crawling = true; }
        try { attacking = z.isAttacking(); } catch (Throwable t) { attacking = true; }
        float nearest;
        try { nearest = Nearness.distTo(z); } catch (Throwable t) { nearest = Float.MAX_VALUE; }
        return new Facts(true, dead, fakeDead, stateOk, hasTarget, inVehicle, onFire, ragdoll, thumping,
                grappling, grappled, onFloor, knockedDown, crawling, attacking, nearest);
        } catch (Throwable t) {
            return new Facts(false, false, false, false, false, false, false, false, false, false,
                    false, false, false, false, false, Float.MAX_VALUE);
        }
    }
}