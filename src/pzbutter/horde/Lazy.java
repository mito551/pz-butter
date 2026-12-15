package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.locks.LockSupport;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import zombie.core.textures.TextureDraw;

/**
 * The crowd models' preparation in batches. The game wakes its thread per model, which costs more than the preparation itself.
 * Here the thread is woken once per PACK of models, and if the render thread reached a model earlier, it prepares it itself.
 * Only inside Crowd.renderMovingObjects; the other models go the game's way.
 */
public final class Lazy implements Future<Object> {
    private static final int PACK = 16;

    private static final class Batch implements Runnable {
        final Lazy[] a = new Lazy[PACK]; int n;

        public void run() { for (int i = 0; i < n; i++) a[i].work(); }
    }

    static boolean open; private static Batch cur;
    public static volatile boolean mdlOn;
    private ModelSlotRenderData sd; private ModelManager.ModelSlot ms; private Runnable job; private Throwable bad;
    private static boolean thinOn;

    static void thin(boolean on) { thinOn = on; }

    private static boolean on() { return open && mdlOn; }

    /** TextureDraw.drawModel; false lets the game's own body answer. */
    public static Boolean draw(TextureDraw t, ModelManager.ModelSlot ms) {
        if (!on() || !zombie.debug.DebugOptions.instance.threadModelSlotInit.getValue()) return Boolean.FALSE;
        t.type = TextureDraw.Type.DrawModel; t.a = ms.id;
        ModelSlotRenderData d = ModelSlotRenderData.alloc(); d.initModel(ms); t.drawer = d;
        Lazy l = new Lazy(); l.sd = d; l.ms = ms; put(l); t.future = l;
        return Boolean.TRUE;
    }

    /** A picture from the atlas. */
    static Future<?> go(Runnable r) {
        if (!on() && !(open && thinOn)) return TextureDraw.slotInitExec.submit(r);
        Lazy l = new Lazy(); l.job = r; put(l); return l;
    }

    private static void put(Lazy l) {
        Batch b = cur; if (b == null) b = cur = new Batch();
        b.a[b.n++] = l;
        if (b.n == PACK) send();
    }

    private static void send() { Batch b = cur; cur = null; if (b != null) TextureDraw.slotInitExec.execute(b); }

    static void flush() { open = false; send(); }

    /** 0 - waits, 1 - running, 2 - ready. */
    private volatile int st; private static final AtomicIntegerFieldUpdater<Lazy> ST = AtomicIntegerFieldUpdater.newUpdater(Lazy.class, "st");

    private boolean work() {
        if (st != 0 || !ST.compareAndSet(this, 0, 1)) return false;
        try {
            if (job != null) job.run();
            else { ModelSlotRenderData d = sd; synchronized (d) { d.init(ms); } }
        } catch (Throwable t) { bad = t; }
        finally { job = null; sd = null; ms = null; st = 2; }
        return true;
    }

    public boolean cancel(boolean b) { return false; }
    public boolean isCancelled() { return false; }
    public boolean isDone() { return st == 2; }

    public Object get(long t, TimeUnit u) throws ExecutionException { return done(); }

    public Object get() throws ExecutionException { return done(); }

    private Object done() throws ExecutionException {
        if (st != 2 && !work())
            for (int i = 0; st != 2; i++) if (i < 4000) Thread.onSpinWait(); else LockSupport.parkNanos(20_000);
        if (bad != null) throw new ExecutionException(bad);
        return null;
    }
}
