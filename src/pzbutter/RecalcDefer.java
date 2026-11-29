package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

/**
 * devRecalcDeferCheck (Plan 33 E4): measures whether setBlockedGridPointers could be put off to a square's last call in a
 * chunk's join window. The game runs unchanged. At each point where the delayed form would have to run it (before
 * RecalcAllWithNeighbour writes a link of the square directly, else when the window ends) the update is run again, its links
 * are compared with the ones the game has, and the game's links are put back. A difference means the delay would change the
 * result there. It does not show what code reading a link inside the window would have seen. Window thread only.
 */
public final class RecalcDefer {
    private RecalcDefer() {}

    public static final Guard guard = new Guard("devRecalcDeferCheck");

    interface Links {
        Object[] read(Object square);
        void recompute(Object square, Object getter) throws Throwable;
        void write(Object square, Object[] links);
        String describe(Object square);
    }

    static Links links = new GameLinks();

    static long chunks, checked, differFlush, differEnd;   // chunks: join windows closed
    private static int described;

    private static volatile Thread owner;
    private static int depth;
    private static final IdentityHashMap<Object, Object> pending = new IdentityHashMap<>();   // square -> its last call's getter
    private static boolean comparing;

    static void init() { guard.on = Settings.enabled && Settings.flag("devRecalcDeferCheck"); }

    public static synchronized void enter() {
        if (!guard.on) return;
        Thread t = Thread.currentThread();
        if (owner == null) { owner = t; depth = 1; }
        else if (owner == t) depth++;
    }

    public static synchronized void exit() {
        if (owner != Thread.currentThread() || --depth > 0) return;
        try {
            for (var e : pending.entrySet()) if (differs(e.getKey(), e.getValue())) differEnd++;
            if (++chunks % 500 == 0) Log.say(line());
        } catch (Throwable t) { guard.fail(t); }
        finally { pending.clear(); owner = null; }
    }

    /** setBlockedGridPointers ran for the square. */
    public static void pointed(Object square, Object getter) {
        if (!guard.on || owner != Thread.currentThread() || comparing) return;
        try { pending.put(square, getter); }
        catch (Throwable t) { guard.fail(t); }
    }

    /** A link of the square is about to be written directly: the delayed update would have to run first. */
    public static void flush(Object square) {
        if (!guard.on || owner != Thread.currentThread() || square == null) return;
        Object getter = pending.remove(square);
        if (getter == null) return;
        try { if (differs(square, getter)) differFlush++; }
        catch (Throwable t) { guard.fail(t); }
    }

    /** RecalcAllWithNeighbour(square, dir, dz) writes links of both squares: finds the neighbour the way it does. */
    public static void beforeDirectWrite(IsoGridSquare square, IsoDirections dir, int dz) {
        if (!guard.on || owner != Thread.currentThread() || square == null) return;
        try {
            IsoCell cell = IsoWorld.instance.currentCell;
            IsoGridSquare other = dz == 0 ? square.getAdjacentSquare(dir)
                    : cell.getGridSquare(square.getX() + dir.dx(), square.getY() + dir.dy(), square.getZ() + dz);
            flush(square);
            flush(other);
        } catch (Throwable t) { guard.fail(t); }
    }

    private static boolean differs(Object square, Object getter) throws Throwable {
        Object[] game = links.read(square), later;
        comparing = true;
        try {
            links.recompute(square, getter);
            later = links.read(square);
        } finally {
            links.write(square, game);
            comparing = false;
        }
        checked++;
        for (int i = 0; i < game.length; i++) {
            if (game[i] == later[i]) continue;
            if (described++ < 10) Log.say("devRecalcDeferCheck: link " + i + " differs on " + links.describe(square));
            return true;
        }
        return false;
    }

    static String line() { return "devRecalcDeferCheck: " + chunks + " chunks, " + checked + " delayed updates checked, " + differFlush + " differ before a direct write, " + differEnd + " at the window's end"; }

    static void reset() {
        pending.clear();
        owner = null;
        depth = 0;
        comparing = false;
        described = 0;
        chunks = checked = differFlush = differEnd = 0;
    }

    /** The ten link fields, in the order a difference names them: n nw w sw s se e ne u d. */
    private static final class GameLinks implements Links {
        private static final String[] NAMES = {"n", "nw", "w", "sw", "s", "se", "e", "ne", "u", "d"};
        private static final class H {
            static final VarHandle[] F = new VarHandle[NAMES.length];
            static final MethodHandle UPDATE = Game.method(IsoGridSquare.class, "setBlockedGridPointers",
                    java.lang.invoke.MethodType.methodType(void.class, IsoGridSquare.GetSquare.class));
            static { for (int i = 0; i < F.length; i++) F[i] = Game.field(IsoGridSquare.class, NAMES[i], IsoGridSquare.class); }
        }

        public Object[] read(Object square) {
            Object[] out = new Object[NAMES.length];
            for (int i = 0; i < out.length; i++) out[i] = (IsoGridSquare) H.F[i].get((IsoGridSquare) square);
            return out;
        }

        public void recompute(Object square, Object getter) throws Throwable { H.UPDATE.invoke((IsoGridSquare) square, (IsoGridSquare.GetSquare) getter); }

        public void write(Object square, Object[] links) {
            for (int i = 0; i < links.length; i++) H.F[i].set((IsoGridSquare) square, (IsoGridSquare) links[i]);
        }

        public String describe(Object square) {
            IsoGridSquare s = (IsoGridSquare) square;
            return "square " + s.getX() + "," + s.getY() + "," + s.getZ() + " (links in the order n nw w sw s se e ne u d)";
        }
    }
}
