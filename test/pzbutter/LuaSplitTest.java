package pzbutter;

import java.util.ArrayList;
import java.util.List;
import pzbutter.horde.Events;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;
import zombie.Lua.Event;

/** F-027: with pz-luajit, an event's handlers are called one by one only where that measured faster; the loop is Event.trigger's. */
final class LuaSplitTest {
    static void run() {
        loop();
        faster();
        assert LuaSplit.enter(null, null, null) == null : "without pz-luajit the event goes its usual way";
    }

    private static void loop() {
        LuaClosure a = fn(), b = fn(), c = fn(), d = fn();
        Event e = new Event("PzbTest", 0);
        e.callbacks.addAll(List.of(a, b, c));
        List<LuaClosure> seen = new ArrayList<>();
        Runnable[] then = {() -> {}};
        LuaCaller caller = new LuaCaller(null) {
            @Override public void protectedCallVoid(KahluaThread t, Object f, Object[] args) { seen.add((LuaClosure) f); then[0].run(); }
        };
        Events.each(e, caller, null);
        assert seen.equals(List.of(a, b, c)) : "every handler in order";
        seen.clear();
        then[0] = () -> { if (seen.size() == 1) e.callbacks.remove(a); };
        Events.each(e, caller, new Object[] {1.0});
        assert seen.equals(List.of(a, b, c)) : "a handler that removes itself does not make the next one be missed";
        seen.clear();
        then[0] = () -> { if (seen.size() == 1) e.callbacks.add(d); };
        Events.each(e, caller, null);
        assert seen.equals(List.of(b, c, d)) : "a handler added meanwhile runs";
    }

    private static LuaClosure fn() { return new LuaClosure(new Prototype(), null); }

    private static void faster() {
        assert !settle(new LuaSplit.Faster(), 0, 1000, 990, 0) : "a tie stays with pz-luajit";
        assert settle(new LuaSplit.Faster(), 0, 1000, 800, 0) : "one by one is faster";
        assert settle(new LuaSplit.Faster(), 0, 1000, 800, 1) : "one hitch does not decide it";
        LuaSplit.Faster f = new LuaSplit.Faster();
        assert settle(f, 0, 1000, 800, 0);
        long at = 240;
        for (int hold = LuaSplit.Faster.FIRST_HOLD; ; hold = Math.min(LuaSplit.Faster.HOLD, 2 * hold)) {
            f.single(at + hold - 1);
            assert !f.measuring() : "the choice holds " + hold + " frames";
            boolean slower = hold == LuaSplit.Faster.HOLD;
            assert settle(f, at + hold, 1000, slower ? 1500 : 800, 0) != slower : "measured again after " + hold;
            at += hold + 240;
            if (slower) break;
        }
    }

    /** Runs three calls a frame until the choice stands; hitch: that many blocks of one by one hold a 1 ms call. */
    private static boolean settle(LuaSplit.Faster f, long frame, long batch, long single, int hitch) {
        int singles = 0, hitches = 0;
        boolean way = f.single(frame);
        assert f.measuring() : "a measurement starts";
        for (int i = 0; i < 3 * 30 * 8 + 9 && f.measuring(); i++) {
            if (way) { singles++; }
            boolean slow = way && hitches < hitch;
            if (slow) hitches++;
            f.add(slow ? 1_000_000 : way ? single : batch);
            way = f.single(frame + (i + 1) / 3);
        }
        assert !f.measuring() : "the choice is made after eight blocks";
        assert singles == 3 * 30 * 4 : "half the blocks go one by one: " + singles;
        assert f.single(frame + 300) == way : "and it holds";
        return way;
    }
}
