package pzbutter;

/**
 * zombieAnimDistantSkip / zombieBoneSkipOffscreen: zombies refill bone matrices on one of every N of their own
 * updates, staggered. A skipped update keeps the last pose; deferred movement still runs from fresh track weights
 * (the multi-track fill is replaced by the game's own updateMultiTrackBoneTransforms_DeferredMovementOnly, as stock
 * does for model-less zombies). A zombie whose model is new, or that is busy (see busy), always rebuilds.
 */
public final class AnimSkip {
    private AnimSkip() {}

    public static final Guard distGuard = new Guard("zombieAnimDistantSkip");
    public static final Guard offGuard = new Guard("zombieBoneSkipOffscreen");

    /**
     * Game thread only: the AnimationPlayer whose matrix fill is skipped in the current updateAnimation_StandardAnimation
     * call, else null. The inner holders skip only for this exact player, so no other player or thread obeys it.
     */
    public static Object skipFor;

    /**
     * Game thread only, animBonesParallel: AnimBatch.defer made this player's decision for its current update
     * (decidedSkip). A skipped update is not deferred, and onAnimEnter takes the decision instead of making a second
     * one; a deferred player (decided: rebuild) that a touch forces early takes it the same way. Cleared at each
     * batch's begin and flush, so it never outlives the post-update loop.
     */
    public static Object decidedFor;
    public static boolean decidedSkip;

    /** Counts since start (or last reset). */
    public static volatile long skipped, rebuilt;
    /** Updates the hook was asked about, eligible or not: zero in the minute line means the hook never ran. */
    public static volatile long asked;

    /** Cadence default / parsed values. */
    public static volatile int distTiles = 50;
    public static volatile int distEvery = 4;
    public static volatile int offEvery = 8;

    /** zombieAnimDistantFarTiles (0 = no second tier) and its cadence; the two other U2 switches. */
    public static volatile int farTiles, farEvery = 8;
    public static volatile boolean underLoadOn, chasing;

    public static void init() {
        distGuard.arm();
        distTiles = Settings.num("zombieAnimDistantTiles", 50, 1, 10000);
        distEvery = Settings.num("zombieAnimDistantEvery", 4, 1, 1000);
        farTiles = Settings.num("zombieAnimDistantFarTiles", 0, 0, 10000);
        farEvery = Settings.num("zombieAnimDistantFarEvery", 8, 1, 1000);
        underLoadOn = Settings.flag("zombieAnimDistantUnderLoad");
        chasing = Settings.flag("zombieAnimDistantChasing");
        offGuard.arm();
        offEvery = Settings.num("zombieBoneSkipOffscreenEvery", 8, 1, 1000);
    }

    /** True when this update skips the matrix fill. Never true when every < 2. tick counts this zombie's own updates. */
    public static boolean cadenceSkip(int id, long tick, int every) {
        if (every < 2) return false;
        return (tick + id) % every != 0;
    }

    /**
     * The zombie's own update count from the global frame number. The update scheduler runs a reduced-tier zombie only
     * on frames f ≡ bucket (mod m), with GameTime.perObjectMultiplier = m during its bucket; frameNo / m then steps by
     * exactly 1 per update, so the cadence does not alias with the tier.
     */
    public static long ownTick(long frameNo, float perObjectMultiplier) {
        return frameNo / Math.max(1, (int) perObjectMultiplier);
    }

    /** Squared distance beyond tiles*tiles skips. Exactly tiles does not skip. */
    public static boolean distant(float dx, float dy, int tiles) {
        return distantSq(dx * dx + dy * dy, tiles);
    }

    public static boolean distantSq(float d2, int tiles) {
        return d2 > (float) tiles * tiles;
    }

    /**
     * The distance cadence for a zombie at squared distance d2: 0 when not distant. farTiles above 0 adds a second tier
     * with its own cadence. Under load both distances move 6 tiles in (never below 18, or the set distance if that is
     * already less) and both cadences grow by half.
     */
    public static int distantCadence(float d2, int tiles, int every, int farTiles, int farEvery, boolean underLoad) {
        if (underLoad) {
            tiles = Math.max(Math.min(tiles, 18), tiles - 6);
            if (farTiles > 0) farTiles = Math.max(Math.min(farTiles, 18), farTiles - 6);
        }
        if (!distantSq(d2, tiles)) return 0;
        int n = farTiles > 0 && distantSq(d2, farTiles) ? Math.max(every, farEvery) : every;
        return underLoad ? n * 3 / 2 : n;
    }

    /**
     * A zombie must rebuild every update while any of these hold. stateBusy: ragdoll, dead, fake dead, on the floor,
     * knocked down, attacking, crawling, on fire, in a vehicle, has a target or thump target, grappling or grappled, or
     * a getter failed. attachedItems is a count (the game always gives a zombie an AttachedItems list). aimedAt: it has
     * a ballistics target (a shot traces against its bones). modelFrames: frames since its model slot started
     * (Integer.MAX_VALUE without a model); a new model rebuilds until it has run for more than one cadence, so a zombie
     * coming back into view never shows the pose it had when its model was dropped.
     */
    public static boolean busy(boolean stateBusy, int hitTime, int attachedItems, boolean held, boolean aimedAt,
                               int modelFrames, int every) {
        return stateBusy || hitTime > 0 || attachedItems > 0 || held || aimedAt || modelFrames <= every;
    }

    /**
     * Pure decision: given which guards are on, whether the zombie is distant, whether it is on screen, how many local
     * players there are and the two cadences, returns the cadence to use (0 = no skip). Off-screen only applies with
     * exactly one local player.
     */
    public static int every(boolean distOn, boolean offOn, boolean distant, boolean onScreen, int localPlayers, int distEvery, int offEvery) {
        boolean distCond = distOn && distant;
        boolean offCond = offOn && localPlayers == 1 && !onScreen;
        if (!distCond && !offCond) return 0;
        if (distCond && offCond) return Math.max(distEvery, offEvery);
        if (offCond) return offEvery;
        return distEvery;
    }
}
