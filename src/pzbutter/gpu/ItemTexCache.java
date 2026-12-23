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
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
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

    public static final Guard guard = new Guard("itemTexKept");
    static final String CLS = "zombie/core/skinnedmodel/model/ItemModelRenderer";
    static final int MAX = 128;
    private static final LongAdder WORK = Work.counter("itemTexKept");

    // render thread only
    private static final LinkedHashMap<List<Object>, Texture> kept = new LinkedHashMap<>(64, 0.75f, true);
    private static final java.util.Set<Texture> own = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private static volatile boolean drop;

    static void init() {
        guard.arm();
        WorldExit.join("itemTexKept", () -> drop = true).holds(kept::size);   // the textures belong to the render thread: it lets go of them at the next item
    }

    /** By identity: a texture has no equals of its own, and must not get one. */
    private record Same(Object o) {
        @Override public boolean equals(Object x) { return x instanceof Same s && s.o == o; }
        @Override public int hashCode() { return System.identityHashCode(o); }
    }

    /** Everything the combined texture depends on, or null: not to be kept. */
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
        List<Object> key = null;
        try {
            Threads.assertRender("itemTexKept calculate");
            if (drop) { drop = false; clear(); }
            key = guard.on ? ingredients(s.commands) : null;
            Texture t = key == null ? null : kept.get(key);
            if (t != null && !t.isDestroyed()) {
                s.result = t;
                H.WIDTH.set((Texture) s, t.getWidth());
                H.HEIGHT.set((Texture) s, t.getHeight());
                H.DIRTY.set(s, false);
                afterCombine();
                WORK.increment();
                return;
            }
        } catch (Throwable t) { guard.fail(t); key = null; }
        s.calculate();
        if (key != null && s.result != null && s.getWidth() > 0) keep(key, s.result);
    }

    private static void keep(List<Object> key, Texture t) {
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

    /** What TextureCombiner.combine leaves behind for the caller. */
    private static void afterCombine() {
        GL11.glBlendFunc(770, 771);
        GL13.glActiveTexture(33985);
        GL11.glDisable(3553);
        GL13.glActiveTexture(33984);
        Texture.lastTextureID = 0;
        GL11.glBindTexture(3553, 0);
        SpriteRenderer.ringBuffer.restoreBoundTextures = true;
        GLStateRenderThread.restore();
    }

    /** In place of TextureCombiner.instance.releaseTexture(result) after the item was drawn. */
    public static void release(TextureCombiner c, Texture t) { if (!own.contains(t)) c.releaseTexture(t); }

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
