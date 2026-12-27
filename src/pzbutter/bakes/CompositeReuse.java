package pzbutter;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Objects;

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
    private static volatile boolean ownsAny;
    private static CmdKey pending;
    private static int nextId;
    static long served, built, uncacheable;

    /** Reusable zero-allocation lookup key (render thread, inside synchronized serve). */
    private static final ProbeKey PROBE = new ProbeKey();

    private static final class ProbeKey {
        ArrayList<?> list;
        int hash;
        int count;
        int totalParams;
        Object[] refs = new Object[32 * 3];   // reusable resolved [texName, maskName, shader] per command

        boolean load(ArrayList<?> l) {
            int n = l.size();
            int need = n * 3;
            if (refs.length < need) refs = new Object[need];
            Object[] rf = refs;
            int h = n * 31 + 17;
            int params = 0;
            for (int i = 0; i < n; i++) {
                var c = (zombie.core.textures.TextureCombinerCommand) l.get(i);
                String tex = name(c.tex);
                if (tex == null) return false;
                String mask = name(c.mask);
                if (mask == null) return false;
                int r = i * 3;
                rf[r] = tex;
                rf[r + 1] = mask;
                rf[r + 2] = c.shader;
                h = h * 31 + tex.hashCode();
                h = h * 31 + mask.hashCode();
                h = h * 31 + c.x;
                h = h * 31 + c.y;
                h = h * 31 + c.w;
                h = h * 31 + c.h;
                h = h * 31 + c.blendSrc;
                h = h * 31 + c.blendDest;
                h = h * 31 + c.blendSrcA;
                h = h * 31 + c.blendDestA;
                h = h * 31 + System.identityHashCode(c.shader);
                var sp = c.shaderParams;
                if (sp != null) {
                    int pn = sp.size();
                    params += pn;
                    h = h * 31 + pn;
                    for (int j = 0; j < pn; j++) {
                        var p = sp.get(j);
                        if (p.min != p.max) return false;
                        h = h * 31 + Objects.hashCode(p.name);
                        h = h * 31 + Float.floatToRawIntBits(p.min);
                    }
                } else {
                    h = h * 31;
                }
            }
            this.list = l;
            this.hash = h;
            this.count = n;
            this.totalParams = params;
            return true;
        }

        void clear() {
            list = null;
            for (int i = 0, n = count * 3; i < n; i++) refs[i] = null;
            count = 0;
        }

        CmdKey freeze() {
            ArrayList<?> l = this.list;
            int n = this.count;
            Object[] frozenRefs = java.util.Arrays.copyOf(refs, n * 3);
            int[] geom = new int[n * 9];
            String[] pNames = totalParams == 0 ? null : new String[totalParams];
            int[] pBits = totalParams == 0 ? null : new int[totalParams];
            int pi = 0;
            for (int i = 0; i < n; i++) {
                var c = (zombie.core.textures.TextureCombinerCommand) l.get(i);
                int g = i * 9;
                geom[g] = c.x;
                geom[g + 1] = c.y;
                geom[g + 2] = c.w;
                geom[g + 3] = c.h;
                geom[g + 4] = c.blendSrc;
                geom[g + 5] = c.blendDest;
                geom[g + 6] = c.blendSrcA;
                geom[g + 7] = c.blendDestA;
                var sp = c.shaderParams;
                int pn = sp == null ? 0 : sp.size();
                geom[g + 8] = pn;
                for (int j = 0; j < pn; j++) {
                    var p = sp.get(j);
                    pNames[pi] = p.name;
                    pBits[pi] = Float.floatToRawIntBits(p.min);
                    pi++;
                }
            }
            return new CmdKey(hash, n, frozenRefs, geom, pNames, pBits);
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object o) {
            if (!(o instanceof CmdKey k) || k.hash != hash) return false;
            int n = count;
            if (k.count != n) return false;
            ArrayList<?> l = list;
            Object[] kRefs = k.refs, pRefs = refs;
            int[] geom = k.geom;
            String[] pNames = k.pNames;
            int[] pBits = k.pBits;
            int pi = 0;
            for (int i = 0; i < n; i++) {
                int r = i * 3;
                if (kRefs[r + 2] != pRefs[r + 2]) return false;
                if (!kRefs[r].equals(pRefs[r]) || !kRefs[r + 1].equals(pRefs[r + 1])) return false;
                var c = (zombie.core.textures.TextureCombinerCommand) l.get(i);
                int g = i * 9;
                var sp = c.shaderParams;
                int pn = sp == null ? 0 : sp.size();
                if (geom[g] != c.x || geom[g + 1] != c.y || geom[g + 2] != c.w || geom[g + 3] != c.h
                    || geom[g + 4] != c.blendSrc || geom[g + 5] != c.blendDest
                    || geom[g + 6] != c.blendSrcA || geom[g + 7] != c.blendDestA
                    || geom[g + 8] != pn) return false;
                for (int j = 0; j < pn; j++) {
                    var p = sp.get(j);
                    if (pBits[pi] != Float.floatToRawIntBits(p.min) || !Objects.equals(pNames[pi], p.name)) return false;
                    pi++;
                }
            }
            return true;
        }
    }

    /** Immutable structural key stored in BlendCache (only allocated on cache miss). */
    private static final class CmdKey {
        final int hash;
        final int count;
        final Object[] refs;
        final int[] geom;
        final String[] pNames;
        final int[] pBits;

        CmdKey(int hash, int count, Object[] refs, int[] geom, String[] pNames, int[] pBits) {
            this.hash = hash;
            this.count = count;
            this.refs = refs;
            this.geom = geom;
            this.pNames = pNames;
            this.pBits = pBits;
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (o instanceof ProbeKey p) return p.equals(this);
            if (!(o instanceof CmdKey k) || k.hash != hash || k.count != count) return false;
            if (!java.util.Arrays.equals(geom, k.geom)) return false;
            if (!java.util.Arrays.equals(pBits, k.pBits)) return false;
            if (!java.util.Arrays.equals(pNames, k.pNames)) return false;
            for (int i = 0; i < refs.length; i += 3) {
                if (refs[i + 2] != k.refs[i + 2]) return false;
                if (!refs[i].equals(k.refs[i]) || !refs[i + 1].equals(k.refs[i + 1])) return false;
            }
            return true;
        }
    }

    static void init() {
        guard.on = Settings.enabled && Settings.flag("compositeReuse");
        if (!guard.on) {
            synchronized (CompositeReuse.class) {
                pending = null;
                cache.clear();
                ownsAny = cache.owns();
            }
        }
    }

    /** combine(commands) entry: a texture to hand out instead of drawing, or null to draw. Never throws. */
    public static Object serve(Object commands) {
        if (!guard.on || !Threads.render()) return null;
        synchronized (CompositeReuse.class) {
            pending = null;
            try {
                if (!(commands instanceof ArrayList<?> list)) return null;
                if (!PROBE.load(list)) { uncacheable++; return null; }
                Object hit = cache.take(PROBE);
                if (hit != null && ((zombie.core.textures.Texture) hit).isDestroyed()) {
                    cache.release(hit);
                    cache.drop(PROBE);
                    ownsAny = cache.owns();
                    hit = null;
                }
                if (hit != null) {
                    PROBE.clear();
                    if (++served % 250 == 0) Log.say(status());
                    return hit;
                }
                pending = PROBE.freeze();
                PROBE.clear();
                return null;
            } catch (Throwable t) {
                PROBE.clear();
                guard.fail(t);
                return null;
            }
        }
    }

    /** combine(commands) exit after a real draw: the result joins the cache under the key serve() made. */
    public static void built(Object result) {
        if (!guard.on || result == null) return;
        synchronized (CompositeReuse.class) {
            CmdKey key = pending;
            pending = null;
            if (key == null) return;
            try {
                if (!cache.add(key, result)) return;
                ownsAny = true;
                made.put(result, "(r" + nextId++ + ")");
                built++;
            } catch (Throwable t) { guard.fail(t); }
        }
    }

    /** TextureCombiner.releaseTexture entry: true = the cache owns the texture, so the game must not pool it. Never throws. */
    @Guarded(value = "guard", orElse = "false")
    public static boolean swallow(Object texture) {
        if (!guard.on && !ownsAny) return false;   // lock-free exit when off and empty
        synchronized (CompositeReuse.class) {
            if (!guard.on && !cache.owns()) { ownsAny = false; return false; }
            boolean taken = cache.release(texture);
            if (taken) ownsAny = cache.owns();
            return taken;
        }
    }

    /** null = this blend cannot be reused: a random value, an unnamed input, or a destroyed one. */
    static String signature(ArrayList<?> list) {
        StringBuilder s = new StringBuilder(list.size() * 64);
        for (int i = 0, n = list.size(); i < n; i++) {
            var c = (zombie.core.textures.TextureCombinerCommand) list.get(i);
            String tex = name(c.tex), mask = name(c.mask);
            if (tex == null || mask == null) return null;
            s.append(tex).append('|').append(mask).append('|').append(c.x).append(',').append(c.y).append(',').append(c.w).append(',').append(c.h)
                    .append('|').append(c.blendSrc).append(',').append(c.blendDest).append(',').append(c.blendSrcA).append(',').append(c.blendDestA)
                    .append('|').append(c.shader == null ? 0 : System.identityHashCode(c.shader));
            if (c.shaderParams != null)
                for (int j = 0, pn = c.shaderParams.size(); j < pn; j++) {
                    var p = c.shaderParams.get(j);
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

    static synchronized void reset() {
        cache.clear();
        made.clear();
        pending = null;
        PROBE.clear();
        ownsAny = false;
        served = built = uncacheable = 0;
    }
}
