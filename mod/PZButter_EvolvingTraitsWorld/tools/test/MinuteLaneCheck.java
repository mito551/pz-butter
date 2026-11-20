import etw.perf.Tick;

/**
 * ETW-3 lane check: three handlers, one minute -> one handler per following tick, once each;
 * a second minute before the lane drained restarts the lane and nobody runs twice in one tick;
 * unregistering mid-drain skips nobody. The tick gate is covered by TickGateCheck.
 * Run: java -ea -cp tools/java/out:<game>/projectzomboid.jar tools/test/MinuteLaneCheck.java
 */
public class MinuteLaneCheck {
    public static void main(String[] args) {
        // advice bodies are inlined into game classes: every field they touch must be public
        try {
            assert java.lang.reflect.Modifier.isPublic(Tick.class.getDeclaredField("lastMinuteStamp").getModifiers());
        } catch (NoSuchFieldException e) { throw new AssertionError(e); }
        Object a = new Object(), b = new Object(), c = new Object();
        Tick.registerMinute(a); Tick.registerMinute(b); Tick.registerMinute(c);

        Tick.minuteRolled();
        assert Tick.nextMinuteFn() == a;  // tick 1 after the minute
        assert Tick.nextMinuteFn() == b;  // tick 2
        assert Tick.nextMinuteFn() == c;  // tick 3
        assert Tick.nextMinuteFn() == null; // drained

        Tick.minuteRolled();
        assert Tick.nextMinuteFn() == a;
        Tick.minuteRolled();                 // second minute before the lane drained
        assert Tick.nextMinuteFn() == a;     // the lane restarts: a again, once, not a+b in one tick
        assert Tick.nextMinuteFn() == b;
        assert Tick.nextMinuteFn() == c;
        assert Tick.nextMinuteFn() == null;

        Tick.minuteRolled();
        assert Tick.nextMinuteFn() == a;
        Tick.unregisterMinute(a);            // removed ahead of the cursor
        assert Tick.nextMinuteFn() == b;     // the cursor shifted: b is not skipped
        assert Tick.nextMinuteFn() == c;
        assert Tick.nextMinuteFn() == null;

        Tick.unregisterMinute(new Object()); // unknown fn: no-op
        Tick.unregisterMinute(b); Tick.unregisterMinute(c);
        Tick.minuteRolled();                 // empty lane: nothing to drain, nothing jammed
        assert Tick.nextMinuteFn() == null;

        Tick.registerMinute(a);              // re-register works after everything
        Tick.registerMinute(a);              // ...once
        Tick.minuteRolled();
        assert Tick.nextMinuteFn() == a;
        assert Tick.nextMinuteFn() == null;
        System.out.println("ok");
    }
}
