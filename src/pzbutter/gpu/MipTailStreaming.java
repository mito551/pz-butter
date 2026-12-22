package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * mipTailStreaming (0.1% tier): tracks large (>=512 px) non-UI world/mod TextureIDs by last-bound frame.
 * When HostMemGovernor signals TIGHT/CRITICAL memory pressure (or textures stay unseen >5 min), cold textures
 * are demoted (freeing their high-res GPU/RAM storage via TextureID.freeMemory/unload) and seamlessly queued
 * for asynchronous reload on next bind (max 2 promotions per frame so zero hitch).
 */
public final class MipTailStreaming {
    private MipTailStreaming() {}

    static final String TEXTURE_ID = "zombie/core/textures/TextureID";
    static final Guard guard = new Guard("mipTailStreaming");

    static final int MIN_STREAM_DIM = 512;
    static final long COLD_FRAMES_NORMAL = 18_000L;   // ~5 min at 60 FPS
    static final long COLD_FRAMES_TIGHT = 3_600L;     // ~60 s under host RAM pressure
    static final long COLD_FRAMES_CRITICAL = 600L;    // ~10 s under critical RAM pressure
    static final int MAX_PROMOTES_PER_FRAME = 2;

    static final class Entry {
        final WeakReference<Object> ref;
        final String path;
        final int width, height;
        volatile long lastBoundFrame;
        volatile boolean demoted;
        volatile boolean promoting;

        Entry(Object tid, String path, int w, int h, long frame) {
            this.ref = new WeakReference<>(tid);
            this.path = path;
            this.width = w;
            this.height = h;
            this.lastBoundFrame = frame;
        }
    }

    private static final ConcurrentHashMap<Integer, Entry> TRACKED = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<Entry> DEMOTE_QUEUE = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<Entry> PROMOTE_QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger DEMOTED_COUNT = new AtomicInteger();

    /** Lock-free primitive snapshot for onBind: avoids ConcurrentHashMap.sumCount() and Integer boxing per texture bind. */
    private static final class EntrySnap {
        static final EntrySnap EMPTY = new EntrySnap(new int[0], new Entry[0], 0);
        final int[] keys;
        final Entry[] vals;
        final int mask, count;

        EntrySnap(int[] keys, Entry[] vals, int count) {
            this.keys = keys;
            this.vals = vals;
            this.mask = keys.length - 1;
            this.count = count;
        }

        Entry get(int idHash) {
            int[] ks = keys;
            int m = mask;
            int i = (idHash * 0x9E3779B9) & m;
            for (;;) {
                Entry e = vals[i];
                if (e == null) return null;
                if (ks[i] == idHash) return e;
                i = (i + 1) & m;
            }
        }
    }

    private static volatile EntrySnap snap = EntrySnap.EMPTY;

    private static void rebuildSnap() {
        int n = TRACKED.size();
        if (n == 0) { snap = EntrySnap.EMPTY; return; }
        int cap = Math.max(16, Integer.highestOneBit(n * 2 - 1) << 1);
        int[] ks = new int[cap];
        Entry[] vs = new Entry[cap];
        int m = cap - 1, c = 0;
        for (Map.Entry<Integer, Entry> me : TRACKED.entrySet()) {
            int k = me.getKey();
            int i = (k * 0x9E3779B9) & m;
            while (vs[i] != null) i = (i + 1) & m;
            ks[i] = k;
            vs[i] = me.getValue();
            if (++c * 2 >= cap) break;
        }
        snap = c == 0 ? EntrySnap.EMPTY : new EntrySnap(ks, vs, c);
    }

    static long demotions, promotions;

    static void init() {
        guard.arm();
        TRACKED.clear();
        snap = EntrySnap.EMPTY;
        DEMOTE_QUEUE.clear();
        PROMOTE_QUEUE.clear();
        DEMOTED_COUNT.set(0);
        if (guard.on) HostMemGovernor.addListener(MipTailStreaming::onMemPressure);
    }

    /** Pure eligibility filter: only large (>=512 px) non-UI, non-font, non-mask, non-atlas textures. */
    static boolean eligible(int width, int height, String path, boolean hasSubTexture) {
        if (hasSubTexture) return false;
        if (width < MIN_STREAM_DIM && height < MIN_STREAM_DIM) return false;
        if (path == null || path.isEmpty()) return false;
        String lo = path.toLowerCase(java.util.Locale.ROOT);
        if (lo.contains("/ui/") || lo.contains("/fonts/") || lo.contains("font")
                || lo.contains("cursor") || lo.contains("mask") || lo.contains("noise")
                || lo.contains("lut") || lo.contains("/icons/")) return false;
        return true;
    }

    /** Pure eviction candidate check. */
    static boolean isCold(long nowFrame, long lastBoundFrame, HostMemGovernor.Level level) {
        long age = nowFrame - lastBoundFrame;
        long threshold = switch (level) {
            case CRITICAL -> COLD_FRAMES_CRITICAL;
            case TIGHT -> COLD_FRAMES_TIGHT;
            case NORMAL -> COLD_FRAMES_NORMAL;
        };
        return age >= threshold;
    }

    static void onMemPressure(HostMemGovernor.Level level) {
        if (!guard.on || level == HostMemGovernor.Level.NORMAL) return;
        scanCold(FrameClock.frameNo, level, 32);
    }

    /** Scans tracked textures and queues up to maxQueue cold ones for demotion on the render thread. */
    static int scanCold(long nowFrame, HostMemGovernor.Level level, int maxQueue) {
        int queued = 0;
        for (Map.Entry<Integer, Entry> me : TRACKED.entrySet()) {
            Entry e = me.getValue();
            if (e.ref.get() == null) { TRACKED.remove(me.getKey(), e); continue; }
            if (e.demoted || e.promoting) continue;
            if (isCold(nowFrame, e.lastBoundFrame, level)) {
                e.demoted = true;
                DEMOTE_QUEUE.offer(e);
                DEMOTED_COUNT.incrementAndGet();
                if (++queued >= maxQueue) break;
            }
        }
        return queued;
    }

    private static volatile boolean bound, bindOk;
    private static java.lang.invoke.VarHandle fData, fSubTexture;

    private static boolean bind() {
        if (bound) return bindOk;
        synchronized (MipTailStreaming.class) {
            if (bound) return bindOk;
            try {
                fData = Game.field(zombie.core.textures.TextureID.class, "data", zombie.core.textures.ImageData.class);
                Class<?> ap = Class.forName("zombie.core.textures.TextureID$TextureIDAssetParams");
                fSubTexture = Game.field(ap, "subTexture", zombie.fileSystem.FileSystem.SubTexture.class);
                bindOk = fData != null && fSubTexture != null;
            } catch (Throwable t) {
                bindOk = false;
            }
            bound = true;
            return bindOk;
        }
    }

    /** Hook at TextureID.createTexture(boolean) entry: registers eligible large textures for residency tracking. */
    public static void onCreate(Object tidObj) {
        if (!guard.on || !(tidObj instanceof zombie.core.textures.TextureID tid) || !bind()) return;
        try {
            zombie.core.textures.ImageData img = (zombie.core.textures.ImageData) fData.get(tid);
            if (img == null) return;
            boolean isPack = tid.assetParams != null && fSubTexture.get(tid.assetParams) != null;
            String path = tid.getPath() != null ? tid.getPath().getPath() : null;
            int w = img.getWidth(), h = img.getHeight();
            if (!eligible(w, h, path, isPack)) return;
            int idKey = System.identityHashCode(tid);
            TRACKED.put(idKey, new Entry(tid, path, w, h, FrameClock.frameNo));
            rebuildSnap();
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    /** Hook at TextureID.bindalways() entry: stamps lastBoundFrame and triggers async promotion if demoted. */
    public static void onBind(Object tidObj) {
        if (!guard.on) return;
        EntrySnap s = snap;
        if (s.count == 0) return;
        try {
            Entry e = s.get(System.identityHashCode(tidObj));
            if (e == null) return;
            e.lastBoundFrame = FrameClock.frameNo;
            if (e.demoted && !e.promoting) {
                e.promoting = true;
                PROMOTE_QUEUE.offer(e);
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    /** Drains bounded demotions & promotions (called from render/swap boundary, max 2 promotions/frame). */
    static void drainRenderStep() {
        if (!guard.on) return;
        try {
            int d = 0;
            Entry e;
            while (d < 4 && (e = DEMOTE_QUEUE.poll()) != null) {
                Object o = e.ref.get();
                if (o instanceof zombie.core.textures.TextureID tid && e.demoted && !e.promoting) {
                    tid.freeMemory();
                    demotions++;
                    d++;
                }
            }
            int p = 0;
            while (p < MAX_PROMOTES_PER_FRAME && (e = PROMOTE_QUEUE.poll()) != null) {
                Object o = e.ref.get();
                if (o instanceof zombie.core.textures.TextureID tid && e.demoted) {
                    e.demoted = false;
                    e.promoting = false;
                    DEMOTED_COUNT.decrementAndGet();
                    zombie.core.textures.TextureIDAssetManager.instance.reload(tid);
                    promotions++;
                    p++;
                } else {
                    e.promoting = false;
                }
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    static int trackedCount() { return TRACKED.size(); }
    static int demotedCount() { return DEMOTED_COUNT.get(); }

    static void registerForTest(Object key, String path, int w, int h, long frame) {
        TRACKED.put(System.identityHashCode(key), new Entry(key, path, w, h, frame));
        rebuildSnap();
    }

    static void clearForTest() {
        TRACKED.clear();
        snap = EntrySnap.EMPTY;
        DEMOTE_QUEUE.clear();
        PROMOTE_QUEUE.clear();
        DEMOTED_COUNT.set(0);
    }

    // ---- bytecode rewrite (body-only, addsFields = false) ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TEXTURE_ID)) return pzbutter.Miss.because("MipTailStreaming.rewrite: !m.thisClass().asInternalName().equals(TEXTURE_ID)");
        if (Rewrites.method(m, "createTexture", "(Z)V") == null
                || Rewrites.method(m, "bindalways", "()Z") == null) return pzbutter.Miss.because("MipTailStreaming.rewrite: || Rewrites.method(m, \"bindalways\", \"()Z\") == null)");
        ClassDesc mts = ClassDesc.of("pzbutter.MipTailStreaming");
        CodeTransform createT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                cb.aload(0).invokestatic(mts, "onCreate", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        CodeTransform bindT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                cb.aload(0).invokestatic(mts, "onBind", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("createTexture") && mm.methodType().equalsString("(Z)V"), createT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("bindalways") && mm.methodType().equalsString("()Z"), bindT));
        return out;
    }
}
