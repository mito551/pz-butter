package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.lang.invoke.VarHandle;

/**
 * The crowd engine's data about one zombie (pz-horde's {@code IsoZombie.horde$}). Sched writes it; anim and render read it.
 * The field is added by the {@code hordeZState} rewrite (first definition only); until it exists the engine degrades to off.
 */
public final class ZState {
    public static final int MODEL = 0, IMPOSTOR = 1, NONE = 2;

    public int period = 1; public boolean due = true, forced; public int rank; public float dist2;
    public boolean onScreen = true; public int draw = MODEL;
    public float sx, sy, sz; public int lastFrame;
    /** How often per second this zombie needs a new pose and picture (sched writes it): 15 for the first 100 visible, 10 up to the 350th, 5 after; 0 when off screen or pose editing is off. */
    public float hz;
    /** The last frame this zombie was drawn as a real model. */
    public int modelAt = -100;
    public Object r, a, s;

    /** The horde$ field access; null until the rewrite has added the field (test seam). */
    public interface Field { Object get(Object zombie); void set(Object zombie, Object value); }

    /** Static-final VarHandle holder for production IsoZombie.horde$ so C2 constant-folds ZState.of() to a single field load. */
    private static final class Live {
        static final VarHandle H = find();
        private static VarHandle find() {
            try { return pzbutter.AddonGate.field(zombie.characters.IsoZombie.class, "horde$", Object.class); }
            catch (Throwable t) { return null; }
        }
    }

    static volatile Field field;
    private static volatile boolean useLive;

    /** Finds the rewrite's field once; false (with one log line) while the game ran without a signed preload start. */
    public static boolean initField() {
        VarHandle h = Live.H;
        if (h != null) {
            field = new Field() {
                public Object get(Object z) { return h.get(z); }
                public void set(Object z, Object v) { h.set(z, v); }
            };
            useLive = true;
            return true;
        }
        pzbutter.Log.say("horde: IsoZombie.horde$ is missing (the game started without the field rewrite); the crowd engine stays off this session");
        return false;
    }

    /** True once the field exists and the engine may run. */
    public static boolean ready() { return useLive || field != null; }

    /** Test seam: replaces the field access (HordeCoreTest). */
    public static void setField(Field f) { useLive = false; field = f; }

    /** The state of one zombie, created on first use; null while the engine is off. */
    public static ZState of(Object zombie) {
        if (zombie == null) return null;
        if (useLive) {
            Object o = Live.H.get(zombie);
            return o instanceof ZState z ? z : makeLive(zombie);
        }
        Field f = field;
        if (f == null) return null;
        Object o = f.get(zombie);
        return o instanceof ZState z ? z : make(zombie, f);
    }

    private static ZState makeLive(Object zombie) {
        ZState n = new ZState();
        try {
            if (zombie instanceof zombie.characters.IsoZombie z) { n.sx = z.getX(); n.sy = z.getY(); n.sz = z.getZ(); }
        } catch (Throwable ignored) {}
        Live.H.set(zombie, n);
        return n;
    }

    private static ZState make(Object zombie, Field f) {
        ZState n = new ZState();
        try {
            if (zombie instanceof zombie.characters.IsoZombie z) { n.sx = z.getX(); n.sy = z.getY(); n.sz = z.getZ(); }
        } catch (Throwable ignored) {}
        f.set(zombie, n);
        return n;
    }

    /** The zombie's slot's current content, without creating one (null while the engine is off). */
    public static Object peek(Object zombie) {
        if (zombie == null) return null;
        if (useLive) return Live.H.get(zombie);
        Field f = field;
        return f == null ? null : f.get(zombie);
    }

    /** Drops a zombie's state (resetForReuse). */
    public static void clear(Object zombie) {
        if (zombie == null) return;
        if (useLive) { Live.H.set(zombie, null); return; }
        Field f = field;
        if (f != null) f.set(zombie, null);
    }
}
