package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.concurrent.Future;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;

/** One picture's update order. The bones are copied on the game's prepare thread; the render thread draws. */
final class Job implements Runnable {
    ModelSlotRenderData sd; ModelManager.ModelSlot ms; Slot slot; int gen; boolean first; Future<?> future; float ar, ag, ab, s, l;

    public void run() {
        ModelSlotRenderData d = sd;
        synchronized (d) {
            d.init(ms); d.alpha = 1f; d.ambientR = ar * s; d.ambientG = ag * s; d.ambientB = ab * s;
            if (s != 1f) for (ModelInstance.EffectLight el : d.effectLights) { el.r *= s; el.g *= s; el.b *= s; }
        }
    }

    /** The picture is drawn: gen is checked BEFORE the light mutation (removes the race of overwriting another slot's light). */
    void done() {
        Slot q = slot;
        if (q.gen != gen) return;
        q.lr = l; q.mr = 1f / (s * (ar + l)); q.mg = 1f / (s * (ag + l)); q.mb = 1f / (s * (ab + l));
        q.miss = false; q.ready = true;
    }

    void skip() { if (slot.gen == gen) slot.miss = true; }

    void await() throws Exception {
        if (future != null) { Future<?> f = future; future = null; f.get(); }
    }
}
