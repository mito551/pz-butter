package pzbutter;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * fboPoolTrimFix (audit M-07): FBORenderChunkManager keeps every pooled chunk of each height bucket, with its 6-24 MiB
 * framebuffer, until the world resets, so the pool stays at its peak. Chunks idle in the pool for 600 frames are destroyed,
 * at most 2 per second, keeping 2 per bucket. A destroyed chunk leaves the pool, so the next request builds a fresh one
 * as stock does when the bucket is empty. TextureFBO.destroy() runs its GL calls on the render context and waits for them (two round trips at most every 60 frames), so the key is an option, default off, until measured.
 */
@On(Threads.Kind.ANY)
public final class FboPoolTrim {
    public static final Guard guard = new Guard("fboPoolTrimFix");

    static final int IDLE_FRAMES = 600, MIN_KEEP_PER_BUCKET = 2, MAX_DESTROYS_PER_TICK = 2, TICK_FRAMES = 60;

    /** Frame a chunk was first seen in the pool; only pooled chunks are in it. */
    static final IdentityHashMap<Object, Long> seen = new IdentityHashMap<>();
    private static final java.util.Set<Object> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    static long lastTick = Long.MIN_VALUE, lastSeenFrame = Long.MIN_VALUE;
    /** Chunks kept per bucket: the floor, or more while renderChunkTopUp wants more free ones. */
    static int keep = MIN_KEEP_PER_BUCKET;
    private static java.lang.invoke.VarHandle STORE;

    @Guarded("guard")
    public static void init() {
        STORE = Game.field(zombie.iso.fboRenderChunk.FBORenderChunkManager.class, "sizeChunkStore", java.util.HashMap.class);   // the same field RenderTopUp binds
        if (STORE == null) return;
        guard.arm();
        WorldExit.join("fboPoolTrimFix", FboPoolTrim::clear);
    }

    static void clear() { seen.clear(); lastTick = lastSeenFrame = Long.MIN_VALUE; keep = MIN_KEEP_PER_BUCKET; }

    /** Notes which pooled chunks are new at {@code frame} and forgets those that left the pool (reused). */
    static <T> void touch(Map<Integer, ? extends List<T>> store, long frame) {
        live.clear();   // one set for the life of the game: no allocation per frame
        for (List<T> l : store.values()) for (T c : l) { live.add(c); seen.putIfAbsent(c, frame); }
        seen.keySet().retainAll(live);
        live.clear();   // do not keep the chunks alive between calls
    }

    /** Destroys up to MAX_DESTROYS_PER_TICK idle chunks beyond the keep floor, oldest first. Returns how many. */
    static <T> int trim(Map<Integer, ? extends List<T>> store, long frame, Consumer<T> destroy) {
        int n = 0;
        for (List<T> l : store.values()) {
            while (n < MAX_DESTROYS_PER_TICK && l.size() > keep) {
                T oldest = null; long at = Long.MAX_VALUE;
                for (T c : l) { Long f = seen.get(c); if (f != null && f < at) { at = f; oldest = c; } }
                if (oldest == null || frame - at < IDLE_FRAMES) break;
                l.remove(oldest);   // identity: the list holds the chunk objects themselves
                seen.remove(oldest);
                destroy.accept(oldest);
                n++;
            }
        }
        return n;
    }

    /** FBORenderChunkManager.recycle exit (game thread): async GL destroy on RenderThread (zero game-thread stall) and tick-paced scan. */
    @Guarded(value = "guard", check = true)
    @SuppressWarnings("unchecked")
    public static void onRecycle(Object manager) {
        long f = FrameClock.frameNo;
        if (f - lastTick < TICK_FRAMES) return;
        lastTick = f;
        lastSeenFrame = f;
        var store = (Map<Integer, ArrayList<zombie.iso.fboRenderChunk.FBORenderChunk>>) STORE.get(manager);
        touch(store, f);
        keep = Math.max(MIN_KEEP_PER_BUCKET, RenderTopUp.target);   // renderChunkTopUp keeps that many free per size: do not destroy what it made
        trim(store, f, c -> {
            var fbo = c.fbo;
            if (fbo != null) {
                c.fbo = null;
                zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(fbo::destroy);
            }
        });
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderChunkManager", methodName = "recycle")
    @Uses({"fboPoolTrimFix"})
    public static class Recycle {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { FboPoolTrim.onRecycle(self); }
    }
}
