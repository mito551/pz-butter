package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import zombie.core.textures.SmartTexture;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureCombiner;
import zombie.core.textures.TextureCombinerCommand;

/**
 * itemTexKept (audit R-16): a 3D item with blood, a fluid or a tint mask gets its texture put together from several others each time
 * it is drawn, and thrown away right after. A finished one is kept and used again for the same ingredients: the same textures and
 * masks, shaders, blending and every strength and colour. Nothing is kept from a texture that is still loading or destroyed, nor from
 * a strength the game rolls (its two ends differ). At most {@value #MAX}, the least recently used goes back to the game's pool.
 */
@On(Threads.Kind.ANY)
public final class ItemTexCache {
    private ItemTexCache() {}

    public static final Guard guard = Guard.auto("itemTexKept");
    static final String CLS = "zombie/core/skinnedmodel/model/ItemModelRenderer";
    static final int MAX = 128;
    private static final LongAdder WORK = Work.counter("itemTexKept");

    // render thread only
    private static final LinkedHashMap<Key, Texture> kept = new LinkedHashMap<>(64, 0.75f, true);
    private static final java.util.Set<Texture> own = java.util.concurrent.ConcurrentHashMap.newKeySet();   // read by TextureCombiner.releaseTexture on any thread; a texture has no equals of its own
    private static final Key PROBE = new Key(16, 32);
    private static volatile boolean drop;

    static { WorldExit.join("itemTexKept", () -> drop = true).holds(kept::size); }

    /** Zero-allocation lookup key on hits; snapshot() copies compactly only on cache misses. */
    static final class Key {
        Object[] refs;
        int[] ints;
        int nRefs, nInts, hash;

        Key(int capRefs, int capInts) { this.refs = new Object[capRefs]; this.ints = new int[capInts]; }

        private Key(Object[] refs, int[] ints, int hash) {
            this.refs = refs; this.ints = ints; this.nRefs = refs.length; this.nInts = ints.length; this.hash = hash;
        }

        boolean fill(ArrayList<TextureCombinerCommand> commands) {
            int sz = commands.size();
            if (sz == 0) return false;
            int r = 0, n = 0, h = sz;
            for (int i = 0; i < sz; i++) {
                TextureCombinerCommand c = commands.get(i);
                if (!usable(c.tex) || c.mask != null && !usable(c.mask)) return false;
                int pCount = c.shaderParams == null ? 0 : c.shaderParams.size();
                if (r + 3 + pCount > refs.length) refs = java.util.Arrays.copyOf(refs, Math.max(refs.length * 2, r + 3 + pCount));
                if (n + 9 + pCount > ints.length) ints = java.util.Arrays.copyOf(ints, Math.max(ints.length * 2, n + 9 + pCount));
                refs[r++] = c.tex;
                refs[r++] = c.mask;
                refs[r++] = c.shader;
                h = h * 31 + System.identityHashCode(c.tex);
                h = h * 31 + System.identityHashCode(c.mask);
                h = h * 31 + System.identityHashCode(c.shader);
                ints[n++] = c.x; ints[n++] = c.y; ints[n++] = c.w; ints[n++] = c.h;
                ints[n++] = c.blendSrc; ints[n++] = c.blendDest; ints[n++] = c.blendSrcA; ints[n++] = c.blendDestA;
                ints[n++] = pCount;
                h = (((((((((h * 31 + c.x) * 31 + c.y) * 31 + c.w) * 31 + c.h) * 31 + c.blendSrc) * 31 + c.blendDest) * 31 + c.blendSrcA) * 31 + c.blendDestA) * 31 + pCount);
                for (int j = 0; j < pCount; j++) {
                    var p = c.shaderParams.get(j);
                    if (p.min != p.max) return false;
                    refs[r++] = p.name;
                    int bits = Float.floatToIntBits(p.min);
                    ints[n++] = bits;
                    h = (h * 31 + (p.name == null ? 0 : p.name.hashCode())) * 31 + bits;
                }
            }
            nRefs = r;
            nInts = n;
            hash = h;
            return true;
        }

        Key snapshot() { return new Key(java.util.Arrays.copyOf(refs, nRefs), java.util.Arrays.copyOf(ints, nInts), hash); }

        void clearRefs() { java.util.Arrays.fill(refs, 0, nRefs, null); nRefs = 0; nInts = 0; }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object o) {
            if (o == this) return true;
            if (!(o instanceof Key k) || hash != k.hash || nRefs != k.nRefs || nInts != k.nInts) return false;
            int[] ai = ints, bi = k.ints;
            for (int i = 0, m = nInts; i < m; i++) if (ai[i] != bi[i]) return false;
            Object[] ar = refs, br = k.refs;
            for (int i = 0, m = nRefs; i < m; i++) {
                Object a = ar[i], b = br[i];
                if (a != b && !(a instanceof String && a.equals(b))) return false;
            }
            return true;
        }
    }

    /** By identity: a texture has no equals of its own, and must not get one. */
    private record Same(Object o) {
        @Override public boolean equals(Object x) { return x instanceof Same s && s.o == o; }
        @Override public int hashCode() { return System.identityHashCode(o); }
    }

    /** Everything the combined texture depends on, or null: not to be kept. Kept for tests. */
    static List<Object> ingredients(ArrayList<TextureCombinerCommand> commands) {
        if (commands.isEmpty()) return null;
        List<Object> key = new ArrayList<>(commands.size() * 14);
        for (TextureCombinerCommand c : commands) {
            if (!usable(c.tex) || c.mask != null && !usable(c.mask)) return null;
            key.add(new Same(c.tex));
            key.add(new Same(c.mask));
            key.add(new Same(c.shader));
            key.add(List.of(c.x, c.y, c.w, c.h, c.blendSrc, c.blendDest, c.blendSrcA, c.blendDestA));
            if (c.shaderParams != null) for (var p : c.shaderParams) {
                if (p.min != p.max) return null;
                key.add(p.name);
                key.add(p.min);
            }
        }
        return key;
    }

    /** True when the texture is kept here, so nobody may return it to the pool: the next picture would be painted over it. */
    @pzbutter.Guarded("guard")   // asked from an advice
    public static boolean isOwned(Texture t) { return t != null && own.contains(t); }

    private static boolean usable(Texture t) {
        var id = t == null || t.isDestroyed() ? null : t.getTextureId();
        return id != null && t.isReady() && !(boolean) H.DEFERRED.get((zombie.asset.Asset) t) && id.isReady() && !(boolean) H.DEFERRED.get((zombie.asset.Asset) id);   // a deferred one says it is ready before its picture is there
    }

    private static final class H {
        static final VarHandle DEFERRED = Game.field(zombie.asset.Asset.class, "isDefered", boolean.class), DIRTY = Game.field(SmartTexture.class, "dirty", boolean.class), WIDTH = Game.field(Texture.class, "width", int.class), HEIGHT = Game.field(Texture.class, "height", int.class);
    }

    /** In place of smartTexture.calculate(). Public (both): the rewritten class calls them. */
    public static void calculate(SmartTexture s) {
        if (!guard.on && !drop) { s.calculate(); return; }
        boolean keepable = false;
        try {
            Threads.assertRender("itemTexKept calculate");
            if (drop) { drop = false; clear(); }
            keepable = guard.on && PROBE.fill(s.commands);
            Texture t = keepable ? kept.get(PROBE) : null;
            if (t != null && !t.isDestroyed()) {
                PROBE.clearRefs();
                s.result = t;
                H.WIDTH.set((Texture) s, t.getWidth());
                H.HEIGHT.set((Texture) s, t.getHeight());
                H.DIRTY.set(s, false);
                WORK.increment();
                return;
            }
        } catch (Throwable t) { guard.fail(t); keepable = false; }
        Key snap = keepable ? PROBE.snapshot() : null;
        PROBE.clearRefs();
        s.calculate();
        if (snap != null && s.result != null && s.getWidth() > 0) keep(snap, s.result);
    }

    static void keep(Key key, Texture t) {
        try {
            Texture old = kept.put(key, t);
            own.add(t);
            if (old != null && old != t) giveBack(old);
            if (kept.size() > MAX) { var eldest = kept.entrySet().iterator(); Texture gone = eldest.next().getValue(); eldest.remove(); giveBack(gone); }
        } catch (Throwable e) { guard.fail(e); }
    }

    private static void giveBack(Texture t) { own.remove(t); if (!t.isDestroyed()) TextureCombiner.instance.releaseTexture(t); }

    private static void clear() {
        for (Texture t : kept.values()) giveBack(t);
        kept.clear();
        own.clear();
    }

    /** In place of TextureCombiner.instance.releaseTexture(result) after the item was drawn. */
    public static void release(TextureCombiner c, Texture t) { if (!isOwned(t)) c.releaseTexture(t); }

    private static boolean is(CodeElement e, String owner, String name, String type) {
        return e instanceof InvokeInstruction i && i.name().equalsString(name) && i.type().equalsString(type) && i.owner().asInternalName().startsWith(owner);
    }
    private static boolean isCalculate(CodeElement e) { return e instanceof InvokeInstruction i && i.name().equalsString("calculate") && i.type().equalsString("()V") && i.owner().asInternalName().endsWith("SmartTexture"); }
    private static boolean isRelease(CodeElement e) { return is(e, "zombie/core/textures/TextureCombiner", "releaseTexture", "(Lzombie/core/textures/Texture;)V"); }

    /** Null unless the class puts a texture together in one place and gives it back in one place. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("ItemTexCache.rewrite: another class");
        int a = Rewrites.count(m, ItemTexCache::isCalculate), b = Rewrites.count(m, ItemTexCache::isRelease);
        if (a != 1 || b != 1) return Miss.because("ItemTexCache.rewrite: " + a + " calculate and " + b + " releaseTexture instead of 1 and 1");
        ClassDesc me = ClassDesc.of("pzbutter.ItemTexCache"), smart = ClassDesc.of("zombie.core.textures.SmartTexture"), combiner = ClassDesc.of("zombie.core.textures.TextureCombiner"),
            texture = ClassDesc.of("zombie.core.textures.Texture");
        return Rewrites.apply(m, loader, null, (cb, e) -> {
            if (isCalculate(e)) cb.invokestatic(me, "calculate", MethodTypeDesc.of(ConstantDescs.CD_void, smart));
            else if (isRelease(e)) cb.invokestatic(me, "release", MethodTypeDesc.of(ConstantDescs.CD_void, combiner, texture));
            else cb.with(e);
        });
    }
}
