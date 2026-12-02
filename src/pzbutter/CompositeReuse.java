package pzbutter;

import java.util.ArrayList;
import java.util.IdentityHashMap;

/**
 * compositeReuse (Plan 34 Z-SIGHT Beat, other half: build each outfit once). TextureCombiner.combine(commands) draws a clothing texture from
 * a command list that is all its input; when an earlier blend had the same list, that texture is handed out again instead of drawing a
 * second one. A blend with a shader value drawn at random, or an input the cache cannot name, is never reused. The game gives every
 * result back through TextureCombiner.releaseTexture (and pools it for the next blend), so the shared texture goes through
 * {@link BlendCache}: a release it owns is swallowed until the entry has left the cache and its last user is done. Render thread only.
 * The census ({@link CompositeCensus}) measured 27 % exact repeats on the S6 scene.
 */
public final class CompositeReuse {
    private CompositeReuse() {}

    public static final Guard guard = new Guard("compositeReuse");
    private static final int MAX = 24;   // ponytail: a fixed 24 results (a few MB each); a key if VRAM ever matters

    static BlendCache<Object> cache = new BlendCache<>(MAX, CompositeReuse::free);
    private static final IdentityHashMap<Object, String> made = new IdentityHashMap<>();   // a cached result to its id in later signatures
    private static String pending;
    private static int nextId;
    static long served, built, uncacheable;

    static void init() {
        guard.on = Settings.enabled && Settings.flag("compositeReuse");
        if (!guard.on) { pending = null; cache.clear(); }
    }

    /** combine(commands) entry: a texture to hand out instead of drawing, or null to draw. Never throws. */
    public static synchronized Object serve(Object commands) {
        pending = null;
        if (!guard.on || !Threads.render()) return null;
        try {
            if (!(commands instanceof ArrayList<?> list)) return null;
            String key = signature(list);
            if (key == null) { uncacheable++; return null; }
            Object hit = cache.take(key);
            if (hit != null && ((zombie.core.textures.Texture) hit).isDestroyed()) {
                cache.release(hit);
                cache.drop(key);
                hit = null;
            }
            if (hit != null) {
                if (++served % 250 == 0) Log.say(status());
                return hit;
            }
            pending = key;
            return null;
        } catch (Throwable t) {
            guard.fail(t);
            return null;
        }
    }

    /** combine(commands) exit after a real draw: the result joins the cache under the key serve() made. */
    public static synchronized void built(Object result) {
        String key = pending;
        pending = null;
        if (key == null || result == null || !guard.on) return;
        try {
            if (!cache.add(key, result)) return;
            made.put(result, "(r" + nextId++ + ")");
            built++;
        } catch (Throwable t) { guard.fail(t); }
    }

    /** TextureCombiner.releaseTexture entry: true = the cache owns the texture, so the game must not pool it. Never throws. */
    public static synchronized boolean swallow(Object texture) {
        try {
            if (!guard.on && !cache.owns()) return false;   // a tripped or switched-off guard still hands back what the cache holds
            return cache.release(texture);
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** null = this blend cannot be reused: a random value, an unnamed input, or a destroyed one. */
    static String signature(ArrayList<?> list) {
        StringBuilder s = new StringBuilder();
        for (Object o : list) {
            var c = (zombie.core.textures.TextureCombinerCommand) o;
            String tex = name(c.tex), mask = name(c.mask);
            if (tex == null || mask == null) return null;
            s.append(tex).append('|').append(mask).append('|').append(c.x).append(',').append(c.y).append(',').append(c.w).append(',').append(c.h)
                    .append('|').append(c.blendSrc).append(',').append(c.blendDest).append(',').append(c.blendSrcA).append(',').append(c.blendDestA)
                    .append('|').append(c.shader == null ? 0 : System.identityHashCode(c.shader));
            if (c.shaderParams != null)
                for (var p : c.shaderParams) {
                    if (p.min != p.max) return null;
                    s.append('|').append(p.name).append('=').append(p.min);
                }
            s.append(';');
        }
        return s.toString();
    }

    /** A cached result by its id; any other texture by its file name. The game pools blend results, so an unnamed texture is never trusted. */
    private static String name(Object texture) {
        if (texture == null) return "-";
        String m = made.get(texture);
        if (m != null) return m;
        var t = (zombie.core.textures.Texture) texture;
        if (t.isDestroyed()) return null;
        String n = t.getName();
        return n != null && !n.isEmpty() ? n : null;
    }

    private static void free(Object texture) {
        made.remove(texture);
        var t = (zombie.core.textures.Texture) texture;
        if (!t.isDestroyed()) zombie.core.textures.TextureCombiner.instance.releaseTexture(t);
    }

    static String status() {
        return "compositeReuse: " + served + " blends served from the cache, " + built + " drawn and kept, " + uncacheable + " not reusable, "
                + cache.size() + " held, " + cache.evictions + " evicted";
    }

    static void reset() {
        cache.clear();
        made.clear();
        pending = null;
        served = built = uncacheable = 0;
    }
}
