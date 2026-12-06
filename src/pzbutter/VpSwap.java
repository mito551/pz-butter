package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;

/** One float field overridden for a while and restored bit for bit, so Viewpoint's own save still sees the player's value. */
public final class VpSwap {
    private static final List<VpSwap> ALL = new ArrayList<>();

    private final VarHandle field;
    private final Object owner;                                          // null = static field
    private float saved;
    private boolean active;

    public VpSwap(VarHandle field, Object owner) {
        this.field = field;
        this.owner = owner;
    }

    public void write(float v) {
        if (!active) {
            try { saved = (float) field.get(owner); }
            catch (Throwable t) { return; }
            active = true;
            synchronized (ALL) { ALL.add(this); }
        }
        field.set(owner, v);
    }

    public void restore() {
        if (!active) return;
        try { field.set(owner, saved); } catch (Throwable ignored) { }
        active = false;
        synchronized (ALL) { ALL.remove(this); }
    }

    public boolean active() { return active; }

    /** Every active swap restored: called before Viewpoint's own save so the file keeps the player's values. */
    public static void restoreAll() {
        synchronized (ALL) {
            for (int i = ALL.size() - 1; i >= 0; i--) ALL.get(i).restore();
        }
    }
}
