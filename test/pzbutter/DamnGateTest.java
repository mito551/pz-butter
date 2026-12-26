package pzbutter;

/** KP-5: damnlib's per-square handler is skipped for squares that are no spawn point. Run with -ea. */
public final class DamnGateTest {
    private DamnGateTest() {}
    static final Object H = new Object(), OTHER = new Object();

    public static void run() { files(); shape(); index(); grows(); decideOnlyForHandler(); unbound(); nonSquareArgs(); reloadClears(); }

    /** Our add-on replaces damnlib's file; its handler also does nothing on a square without a spawn, so the skip must know that file. */
    static void files() {
        String ours = Callbacks.sha256("mod/PZButter_DamnSpawns/42/media/lua/server/DAMN_Spawns.lua");
        assert DamnGate.known(ours) : "PZButter_DamnSpawns' DAMN_Spawns.lua changed: check its handler, then put this into DamnGate: " + ours;
        assert !DamnGate.known(null) && !DamnGate.known("00") : "any other file";
    }

    static void shape() {
        assert DamnGate.sameShape(new Object[] {"DAMN", "Spawns", "checkSquare"}, 6) : "the one-line handler";
        assert !DamnGate.sameShape(new Object[] {"DAMN", "Spawns", "checkSquare"}, 7) : "an extra instruction";
        assert !DamnGate.sameShape(new Object[] {"DAMN", "Spawns", "checkSquare", "print"}, 6) : "an extra name";
        assert !DamnGate.sameShape(new Object[] {"DAMN", "Spawns", "other"}, 6) : "another call";
    }

    static void index() {
        DamnGate.clear();
        DamnGate.add(10, 20); DamnGate.add(-5, 7); DamnGate.add(10, 20);
        assert DamnGate.contains(10, 20) && DamnGate.contains(-5, 7) : "added squares";
        assert !DamnGate.contains(20, 10) && !DamnGate.contains(10, 21) && !DamnGate.contains(0, 0) : "absent squares";
    }
    static void grows() {
        DamnGate.clear();
        for (int i = 0; i < 1000; i++) DamnGate.add(i * 7, -i);
        for (int i = 0; i < 1000; i++) assert DamnGate.contains(i * 7, -i) : "lost square " + i + " after growth";
        assert !DamnGate.contains(7, 0) : "no false hit after growth";
    }
    static void decideOnlyForHandler() {
        DamnGate.clear(); DamnGate.add(10, 20); DamnGate.bind(H);
        assert DamnGate.decide(H, 11, 20) : "handler, no spawn: skip";
        assert !DamnGate.decide(H, 10, 20) : "handler, spawn: run";
        assert !DamnGate.decide(OTHER, 11, 20) : "other closure: never skipped";
    }
    static void unbound() {
        DamnGate.clear(); DamnGate.add(10, 20);
        assert !DamnGate.decide(H, 11, 20) : "not bound: never skip";
        assert !DamnGate.decide(null, 11, 20) : "null fn, not bound: never skip";
    }
    static void nonSquareArgs() {
        DamnGate.clear(); DamnGate.bind(H);
        assert !DamnGate.skip(H, new Object[] {"not a square"}) : "non-square argument: run";
        assert !DamnGate.skip(H, new Object[0]) : "no argument: run";
        assert !DamnGate.skip(H, null) : "null args: run";
    }
    static void reloadClears() {
        DamnGate.clear(); DamnGate.add(1, 1); DamnGate.bind(H);
        Targets.recompute();
        assert DamnGate.handler == null && !DamnGate.contains(1, 1) : "Targets.recompute must clear the gate";
    }
}
