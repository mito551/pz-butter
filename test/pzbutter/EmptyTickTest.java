package pzbutter;

/** emptyActionTick: with its guard off the hooks never skip a tick (the stock update always runs); the skip itself is "both queues empty", checked in game. */
public final class EmptyTickTest {
    static void run() {
        boolean was = EmptyTick.guard.on;
        EmptyTick.guard.on = false;
        try { assert !EmptyTick.noActions() && !EmptyTick.noTransactions() : "guard off: never skip"; } finally { EmptyTick.guard.on = was; }
        System.out.println("EmptyTickTest ok");
    }
}
