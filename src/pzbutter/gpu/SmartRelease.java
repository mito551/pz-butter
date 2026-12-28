package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.textures.SmartTexture;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureCombiner;

/**
 * smartTextureRelease (Character Texture VRAM Leak Fix): {@code SmartTexture.calculate} stores a new composite in {@code result} and
 * never gives the old one back, so a character's or item's texture stays in video memory until the model goes. Once calculate has put another
 * texture in its place, the old one goes back to the combiner's pool, unless it is already in its pool's free list (a second release of one
 * texture would let two composites share it). A composite that fails leaves the old texture in {@code result}, so it is kept and still drawn.
 * Everything here runs where calculate runs: on the thread with the GL context, which the combiner needs.
 * <p>The second leak: a mannequin that leaves the world, a closed window with a 3D figure and the corpse jobs of a left world drop their model
 * without its reset, and nothing destroys the textures composed for it. {@link #owned} notes who has which; when the model is garbage, they go back.
 */
public final class SmartRelease {
    private SmartRelease() {}

    static final Guard guard = Guard.auto("smartTextureRelease");

    /** Whether a texture is already in its pool's free list. Tests swap it. */
    static Predicate<Texture> pooled = SmartRelease::inPool;
    /** Gives a texture back to the combiner (the pool, or destroyed when the pool is full). Tests swap it. */
    static Consumer<Texture> release = t -> TextureCombiner.instance.releaseTexture(t);

    /** Old results given back, and old results left in the pool (already there). */
    static long released, skipped;

    /** TextureCombiner.getFBO(II), private: the pool entry of one size, or null. Adapted for invokeExact (zero boxing). */
    private static MethodHandle getFBO;
    /** TextureCombiner$CombinerFBO.textures, package-private: the entry's free list. */
    private static VarHandle texturesOf;
    /** TextureCombiner.fboPool: ArrayList<CombinerFBO> for idle VRAM trimming. */
    private static VarHandle fboPoolOf;
    private static volatile boolean bound;
    private static int trimTick;
    private static final int POOL_KEEP_FLOOR = 8, TRIM_EVERY_FRAMES = 120, MAX_TRIM_PER_TICK = 2;

    private static void bind() {
        Class<?> comb = TextureCombiner.class;
        Class<?> cfbo = null;
        for (Class<?> c : comb.getDeclaredClasses()) if (c.getSimpleName().equals("CombinerFBO")) cfbo = c;
        MethodHandle raw = Game.method(comb, "getFBO", MethodType.methodType(cfbo, int.class, int.class));
        getFBO = raw == null ? null : raw.asType(MethodType.methodType(Object.class, TextureCombiner.class, int.class, int.class));
        texturesOf = Game.field(cfbo, "textures", ArrayDeque.class);
        fboPoolOf = Game.field(comb, "fboPool", java.util.ArrayList.class);
        bound = true;
    }

    /** True when t is in the free list of the pool entry of its size. A size with no entry (nothing ever pooled) answers false. */
    static boolean inPool(Texture t) {
        if (!bound) bind();
        try {
            Object fbo = getFBO == null ? null : (Object) getFBO.invokeExact(TextureCombiner.instance, t.getWidth(), t.getHeight());
            if (fbo == null) return false;
            for (Object x : (ArrayDeque<?>) texturesOf.get(fbo)) if (x == t) return true;
            return false;
        } catch (RuntimeException | Error e) { throw e; }
        catch (Throwable e) { throw new IllegalStateException(e); }
    }

    /**
     * C-270 (Plan 9 Task 1): with the instanced path on (hordeBatch), {@code RenderList$BaseDrawList.PushData} keeps a character's current
     * {@code SmartTexture.result} in the static {@code RenderList.UniqueTextures} until the flush at the end of renderMovingObjects. A calculate of
     * another model in between that gave the old result back at once could see the pool hand it to a third composite while a queued draw still
     * binds it. So while the instanced path is on, an old result waits {@link #HOLD_NS} (8 frames at the 20 fps the game is not meant to go under)
     * and is then released unless it went back to the pool by itself (destroy). Without the instanced path no recorded draw outlives calculate
     * (Shader.startCharacter, ItemModelRenderer.renderModel and ModelInstanceTextureCreator.render read {@code result} where they draw), so release stays immediate.
     */
    static final long HOLD_NS = 400_000_000L;
    static java.util.function.BooleanSupplier instancedOn = () -> HordeBatch.on;
    static LongSupplier now = System::nanoTime;
    private static final Object heldLock = new Object();
    private static Texture[] heldTex = new Texture[64];
    private static long[] heldAt = new long[64];
    private static int hHead, hTail, hSize;
    private static volatile int heldCount;
    /** Old results given back late, and dropped from the wait because destroy had already given them back. */
    static long heldReleased, heldDropped;

    private static void enqueueHeld(Texture old, long t) {
        synchronized (heldLock) {
            if (hSize == heldTex.length) {
                int n = heldTex.length * 2;
                Texture[] nt = new Texture[n];
                long[] na = new long[n];
                int first = heldTex.length - hHead;
                System.arraycopy(heldTex, hHead, nt, 0, first);
                System.arraycopy(heldTex, 0, nt, first, hHead);
                System.arraycopy(heldAt, hHead, na, 0, first);
                System.arraycopy(heldAt, 0, na, first, hHead);
                heldTex = nt;
                heldAt = na;
                hHead = 0;
                hTail = hSize;
            }
            heldTex[hTail] = old;
            heldAt[hTail] = t;
            hTail = (hTail + 1) & (heldTex.length - 1);
            heldCount = ++hSize;
        }
    }

    /** The calculate exit: the texture that was there before goes to the pool (at once, or after the hold), unless it is still in use or already there. */
    static void replaced(SmartTexture st, Texture old) {
        boolean inst = instancedOn.getAsBoolean();
        long t = 0L;
        if (inst || heldCount > 0) {
            t = now.getAsLong();
            if (heldCount > 0) drainHeld(t);
        }
        if (old == null || old == st.result) return;   // the first composite; or it failed, or the pool lent the same texture again
        if (pooled.test(old)) { skipped++; return; }
        if (inst) { enqueueHeld(old, t); return; }
        release.accept(old);
        released++;
    }

    /** Releases the held results that are at least HOLD_NS old. Where calculate runs (the combiner needs the GL context there). */
    static void drainHeld(long t) {
        if (heldCount == 0) return;
        Texture[] batch = null;
        int n = 0;
        synchronized (heldLock) {
            int mask = heldTex.length - 1;
            while (hSize > 0 && t - heldAt[hHead] >= HOLD_NS) {
                if (batch == null) batch = new Texture[Math.min(hSize, 16)];
                else if (n == batch.length) batch = java.util.Arrays.copyOf(batch, n * 2);
                batch[n++] = heldTex[hHead];
                heldTex[hHead] = null;
                hHead = (hHead + 1) & mask;
                hSize--;
            }
            heldCount = hSize;
        }
        for (int i = 0; i < n; i++) {
            Texture tex = batch[i];
            if (pooled.test(tex)) { heldDropped++; continue; }
            release.accept(tex);
            heldReleased++;
        }
    }

    /** Render-thread end-of-swap maintenance: drains expired held composites and trims excess peak-horde pooled textures back to OpenGL VRAM. */
    static void onSwapDone() {
        if (heldCount > 0) drainHeld(now.getAsLong());
        drainDropped();
        if (++trimTick < TRIM_EVERY_FRAMES) return;
        trimTick = 0;
        if (!bound) bind();
        if (fboPoolOf == null || texturesOf == null || TextureCombiner.instance == null) return;
        try {
            @SuppressWarnings("unchecked")
            var pool = (java.util.ArrayList<Object>) fboPoolOf.get(TextureCombiner.instance);
            if (pool == null) return;
            int freed = 0;
            for (int i = 0, n = pool.size(); i < n && freed < MAX_TRIM_PER_TICK; i++) {
                @SuppressWarnings("unchecked")
                ArrayDeque<Texture> q = (ArrayDeque<Texture>) texturesOf.get(pool.get(i));
                while (q != null && q.size() > POOL_KEEP_FLOOR && freed < MAX_TRIM_PER_TICK) {
                    Texture tex = q.pollFirst();
                    if (tex != null) { tex.destroy(); freed++; }
                }
            }
        } catch (Throwable ignored) {}
    }

    /** A composed texture and the model it was made for. The texture knows nothing of the model, so this does not keep the model alive. */
    private static final class Owner extends PhantomReference<ModelInstance> {
        final SmartTexture tex;
        Owner(ModelInstance model, SmartTexture tex) { super(model, gone); this.tex = tex; }
    }

    private static final ReferenceQueue<ModelInstance> gone = new ReferenceQueue<>();
    private static final ConcurrentHashMap<SmartTexture, Owner> owners = new ConcurrentHashMap<>();
    /** Models' composed textures in use, and those whose model was dropped without its reset. */
    private static final LongAdder kept = Work.counter("smartTexturesKept"), dropped = Work.counter("smartTexturesOfDroppedModels");

    /** After {@code model.tex = tex} where the game makes a texture for one model. */
    public static void owned(ModelInstance model, Texture tex) {
        if (guard.on && model != null && tex instanceof SmartTexture st && owners.put(st, new Owner(model, st)) == null) kept.increment();
    }

    /** Models' composed textures in use and their size at four bytes a pixel, for the gpuStats line. */
    static String inUse() {
        long bytes = 0;
        for (SmartTexture st : owners.keySet()) {
            Texture t = st.result;
            if (t != null) bytes += 4L * t.getWidthHW() * t.getHeightHW();
        }
        return owners.size() + " in use, " + Fmt.f1(bytes / 1048576.0) + " MiB";
    }

    /** SmartTexture.destroy entry: the game gives this one back itself. */
    static void destroyed(SmartTexture st) {
        if (owners.remove(st) != null) kept.decrement();
    }

    /** Destroys the textures of models that are garbage, as the model's reset would have. */
    static void drainDropped() {
        for (Reference<?> r; (r = gone.poll()) != null; ) {
            SmartTexture st = ((Owner) r).tex;
            if (!owners.remove(st, r)) continue;   // destroyed in time, or another model has it now
            kept.decrement();
            dropped.increment();
            st.destroy();
        }
    }

    /** The two places that make a texture for a model: each {@code model.tex = tex} is followed by {@link #owned}. */
    static byte[] noteOwners(byte[] bytes, ClassLoader loader, String cls, String method, int count) {
        ClassDesc model = ClassDesc.of("zombie.core.skinnedmodel.model.ModelInstance"), tex = ClassDesc.of("zombie.core.textures.Texture");
        return Edit.in(bytes, loader, cls, method, Edit.at(count, Edit.field(Opcode.PUTFIELD, "zombie/core/skinnedmodel/model/ModelInstance", "tex"), (cb, e, n) ->
            cb.dup2().with(e).invokestatic(ClassDesc.of("pzbutter.SmartRelease"), "owned", MethodTypeDesc.of(ConstantDescs.CD_void, model, tex))));
    }

    /** Seams back to the game's, counters 0, guard off. */
    static void resetForTest() {
        pooled = SmartRelease::inPool;
        release = t -> TextureCombiner.instance.releaseTexture(t);
        released = skipped = heldReleased = heldDropped = 0;
        trimTick = 0;
        now = System::nanoTime;
        instancedOn = () -> HordeBatch.on;
        synchronized (heldLock) { java.util.Arrays.fill(heldTex, null); hHead = hTail = hSize = heldCount = 0; }
        owners.clear();
        guard.on = false;
    }
}
