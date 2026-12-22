package pzbutter;

/** emptyActionTick: with its guard off the hooks never skip a tick (the stock update always runs); the skip itself is "both queues empty", checked in game. */
public final class EmptyTickTest {
    static void run() {
        boolean was = EmptyTick.guard.on;
        EmptyTick.guard.on = false;
        try { assert !EmptyTick.noActions() && !EmptyTick.noTransactions() : "guard off: never skip"; } finally { EmptyTick.guard.on = was; }
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        try {
            byte[] out = EmptyTick.rewrite(FastTest.bytes(EmptyTick.TX + ".class"), cl);
            assert out != null && FastTransform.verifyError(out, cl) == null : "lazy description rewrites 42.23 TransactionManager";
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        System.out.println("EmptyTickTest ok");
    }
}
