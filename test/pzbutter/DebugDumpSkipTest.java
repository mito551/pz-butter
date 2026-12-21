package pzbutter;

/** debugDumpSkip: an unarmed guard writes the dumps as stock does, without touching the game. */
public final class DebugDumpSkipTest {
    static void run() {
        assert !DebugDumpSkip.guard.on && !DebugDumpSkip.skip();
        System.out.println("DebugDumpSkipTest ok");
    }
}
