package pzbutter;

import java.util.Arrays;
import java.util.concurrent.atomic.LongAdder;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoGridSquare;

/**
 * recalcOnce: after one square changes, RecalcAllWithNeighbours asks for the properties of the same 27 squares again for each pair it
 * looks at, and on a loaded chunk every such question reads all objects of the square again (RecalcProperties, 10 % of a server's
 * main thread with eight players in new areas, 2026-12-23). No object, room or roof changes inside that one call, so each square is
 * read once per call. handoffRecalcFast does the same for a whole chunk while it joins on a client.
 *
 * <p>devRecalcOnceCheck reads them again as the game does and counts the squares whose properties came out different.
 */
@On(Threads.Kind.ANY)
public final class RecalcOnce {
    private RecalcOnce() {}

    public static final Guard guard = new Guard("recalcOnce");
    public static final Guard check = new Guard("devRecalcOnceCheck");
    private static final LongAdder WORK = Work.counter("recalcOnce");
    static final LongAdder checked = new LongAdder(), differ = new LongAdder();

    static void init() {
        check.on = Settings.enabled && Settings.flag("devRecalcOnceCheck");
        guard.on = !check.on && Settings.enabled && Settings.flag("recalcOnce");
    }

    // One call at a time, of the thread that came first; the others run as the game does. All but the owner belong to that thread.
    private static final java.util.concurrent.atomic.AtomicReference<Thread> owner = new java.util.concurrent.atomic.AtomicReference<>();
    private static int depth, x0, y0, z0;
    private static final IsoGridSquare[] read = new IsoGridSquare[27];

    /** RecalcAllWithNeighbours starts for this square. True: exit has to follow. */
    @Guarded(value = "guard", orElse = "false")
    public static boolean enter(IsoGridSquare s) {
        if (!guard.on && !check.on) return false;
        Thread t = Thread.currentThread();
        if (owner.get() == t) { depth++; return true; }   // inside another one: the inner call is not remembered, and the outer one starts anew
        if (!owner.compareAndSet(null, t)) return false;
        depth = 1;
        x0 = s.x - 1; y0 = s.y - 1; z0 = s.z - 1;
        return true;
    }

    @Guarded("guard")
    public static void exit(boolean entered) {
        if (!entered) return;
        Arrays.fill(read, null);
        if (--depth <= 0) { depth = 0; owner.set(null); }
    }

    /** At RecalcProperties' start: true = this square was read in this call already. */
    public static boolean skip(IsoGridSquare s) {
        if (owner.get() != Thread.currentThread() || depth != 1) return false;
        int x = s.x - x0, y = s.y - y0, z = s.z - z0;
        if ((x | y | z) < 0 || x > 2 || y > 2 || z > 2) return false;
        int i = x + 3 * y + 9 * z;
        if (read[i] != s) { read[i] = s; return false; }
        if (check.on) { compare(s); return true; }
        WORK.increment();
        return true;
    }

    /** Reads the square again and compares; the second reading stays, as in the game. */
    private static void compare(IsoGridSquare s) {
        Object[] before = state(s);
        int d = depth;
        depth = 0;   // the nested call below runs as the game does
        try { s.RecalcProperties(); } finally { depth = d; }
        checked.increment();
        if (!Arrays.equals(before, state(s))) {
            differ.increment();
            if (differ.sum() <= 10) Log.say("devRecalcOnceCheck: " + s.x + "," + s.y + "," + s.z + " came out different: " + Arrays.toString(before) + " now " + Arrays.toString(state(s)));
        }
        if ((checked.sum() & 0xFFFFF) == 0) Log.say(line());
    }

    static String line() { return "devRecalcOnceCheck: " + checked.sum() + " repeated readings checked, " + differ.sum() + " differ"; }

    private static Object[] state(IsoGridSquare s) {
        PropertyContainer p = s.getProperties();
        var names = p.getPropertyNames();
        StringBuilder values = new StringBuilder();
        for (String n : names) values.append(n).append('=').append(p.get(n)).append(';');
        return new Object[] {p.getFlagsList(), values.toString(), s.hasTypes, s.HasTree(), s.propertiesDirty};
    }
}
