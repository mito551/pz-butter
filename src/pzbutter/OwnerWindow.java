package pzbutter;

/**
 * The owner/depth trampoline shared by the three memo windows (RecalcMemo, RecalcDefer, PairMemo).
 * Only the bookkeeping is shared: the windows differ in what admits a window and what closes one,
 * so those stay with each subclass.
 */
abstract class OwnerWindow {
    protected volatile Thread owner;
    protected int depth;   // owner thread only

    /** Called once per outer enter, on the opening thread, while no window is open. False leaves the window shut. */
    protected abstract boolean admit();

    /** Called once per outer exit, on the owner thread, after the last nested exit. */
    protected abstract void close();

    protected final synchronized void enterShared() {
        Thread t = Thread.currentThread();
        if (owner != null) {
            if (t == owner) depth++;   // nested: keep the window
            return;                    // another thread: not its window
        }
        if (!admit()) return;
        owner = t;
        depth = 1;
    }

    protected final synchronized void exitShared() {
        if (owner != Thread.currentThread() || --depth > 0) return;
        try { close(); }
        finally { owner = null; }
    }
}
