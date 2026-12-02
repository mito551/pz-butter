package pzbutter;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import zombie.core.skinnedmodel.model.ModelInstanceTextureCreator;

/**
 * zombieFirstSightSprite (Plan 34 Z-SIGHT). A horde coming into view makes dozens of zombies build their clothing composite
 * (ModelInstanceTextureCreator.render) in the frame they are first drawn, ~120 us each on the render thread. The hook of that call grants
 * each frame's first composites up to zombieCompositeBudgetUs (at least one a frame); a zombie past the grant is skipped: its creator stays
 * "not rendered", so ModelSlotRenderData.checkReady answers false and the zombie is not drawn this frame, which is stock's own not-ready state
 * (no body sprite). When the budget cannot clothe the waiting ones within zombieFirstSightMaxWaitMs, a frame grants the even rate that does,
 * so the deadlines do not all fall on one frame. A model that was clothed once never waits (a hat falling off rebuilds its composite);
 * the game resetting the model instance forgets it. Render thread only, except forget.
 */
public final class ZombieSight {
    private ZombieSight() {}

    public static final Guard guard = new Guard("zombieFirstSightSprite");
    static long budgetNs = 600_000, maxWaitNs = 250_000_000L;
    static long frame = Long.MIN_VALUE, spentNs;
    static int grantedThisFrame;
    public static long t0;   // render thread: the start of the composite being built (0: none)
    static long granted, held;
    static final IdentityHashMap<Object, Long> waiting = new IdentityHashMap<>();   // creator -> when it was first held
    private static final Map<Object, Boolean> clothed = Collections.synchronizedMap(new WeakHashMap<>());   // model instances composed once
    private static long frameStartNs, frameNs;   // the measured length of a render frame (0: not yet)
    private static int quota;                    // composites this frame needs to grant to keep every deadline
    private static long[] ages = new long[64];
    /** Test seams. */
    static java.util.function.LongSupplier clock = System::nanoTime;
    static java.util.function.LongSupplier frameNo = () -> FrameStamps.renderFrameNo;
    static java.util.function.UnaryOperator<Object> modelOf = ZombieSight::gameModel;

    static void init() {
        guard.arm();
        budgetNs = Settings.num("zombieCompositeBudgetUs", 600, 50, 50000) * 1000L;
        maxWaitNs = Settings.num("zombieFirstSightMaxWaitMs", 250, 16, 10000) * 1_000_000L;
        reset();
    }

    static void reset() {
        waiting.clear();
        clothed.clear();
        frame = Long.MIN_VALUE;
        spentNs = frameStartNs = frameNs = 0;
        grantedThisFrame = quota = 0;
        granted = held = 0;
    }

    /** ModelInstanceTextureCreator.render entry: true = skip it (the zombie waits a frame). */
    public static boolean hold(Object creator) {
        if (!guard.on) return false;
        try {
            long f = frameNo.getAsLong(), now = clock.getAsLong();
            if (f != frame) newFrame(f, now);
            Object model = modelOf.apply(creator);
            if (model != null && clothed.containsKey(model)) { waiting.remove(creator); return false; }
            Long first = waiting.get(creator);
            boolean overdue = first != null && now - first >= maxWaitNs;
            if (grantedThisFrame == 0 || grantedThisFrame < quota || spentNs < budgetNs || overdue) {
                grantedThisFrame++;
                waiting.remove(creator);
                return false;
            }
            if (first == null) {
                if (waiting.size() > 4096) waiting.clear();   // creators that never came back (the zombie died or left)
                waiting.put(creator, now);
            }
            held++;
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** The k-th oldest waiting creator has framesLeft frames: this frame owes at least k / framesLeft grants, for every k. */
    private static void newFrame(long f, long now) {
        if (frameStartNs != 0) {
            long dt = Math.max(1_000_000L, Math.min(100_000_000L, now - frameStartNs));
            frameNs = frameNs == 0 ? dt : frameNs + (dt - frameNs) / 8;
        }
        frameStartNs = now;
        frame = f;
        spentNs = 0;
        grantedThisFrame = quota = 0;
        waiting.values().removeIf(first -> now - first > 2 * maxWaitNs);   // it would have been granted as overdue: it is gone
        if (waiting.isEmpty() || frameNs == 0) return;
        if (ages.length < waiting.size()) ages = new long[2 * waiting.size()];
        int n = 0;
        for (long first : waiting.values()) ages[n++] = first;
        Arrays.sort(ages, 0, n);
        for (int k = 0; k < n; k++) {
            long framesLeft = Math.max(1, (ages[k] + maxWaitNs - now) / frameNs);
            quota = (int) Math.max(quota, (k + framesLeft) / framesLeft);
        }
    }

    /** After a granted render: its cost counts against the frame's budget, and a finished composite marks its model clothed. */
    public static void done(Object creator, long ns) {
        spent(ns);
        try {
            if (creator instanceof ModelInstanceTextureCreator c && !c.isRendered()) return;   // textures not ready: still unclothed
            Object model = modelOf.apply(creator);
            if (model != null) clothed.put(model, Boolean.TRUE);
        } catch (Throwable t) { guard.fail(t); }
    }

    static void spent(long ns) { spentNs += ns; granted++; }

    /** ModelInstance.reset: the instance goes back to the game's pool and may become another character's. */
    public static void forget(Object model) {
        try {
            if (guard.on) clothed.remove(model);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    private static Field chrData, modelInstance;

    private static Object gameModel(Object creator) {
        if (!(creator instanceof ModelInstanceTextureCreator)) return null;
        try {
            if (chrData == null) {
                Field a = ModelInstanceTextureCreator.class.getDeclaredField("chrData");
                a.setAccessible(true);
                Field b = a.getType().getDeclaredField("modelInstance");
                b.setAccessible(true);
                modelInstance = b;
                chrData = a;
            }
            Object data = chrData.get(creator);
            return data == null ? null : modelInstance.get(data);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    static String status() { return "zombieFirstSightSprite: " + granted + " composites granted, " + held + " held"; }
}
