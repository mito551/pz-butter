package pzbutter;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * emptyActionTick (audit N-14): ActionManager.update and TransactionManager.update run every tick on a server (and a client): they
 * build a stream, a collector list and a removeAll even when no action or transaction is queued, which is nearly always. With the
 * queue empty both bodies do nothing observable, so the call is skipped.
 */
@On(Threads.Kind.ANY)
public final class EmptyTick {
    private EmptyTick() {}

    public static final Guard guard = new Guard("emptyActionTick");
    private static ConcurrentLinkedQueue<?> ACTIONS, TRANSACTIONS;   // the games' static final queues, read once
    private static final LongAdder WORK = Work.counter("emptyActionTick");

    @Guarded("guard")
    public static void init() {
        try {
            ACTIONS = Game.peek(Class.forName("zombie.core.ActionManager"), "actions", null) instanceof ConcurrentLinkedQueue<?> q ? q : null;
            TRANSACTIONS = Game.peek(Class.forName("zombie.core.TransactionManager"), "transactions", null) instanceof ConcurrentLinkedQueue<?> q ? q : null;
        } catch (ClassNotFoundException | IllegalStateException e) { return; }
        if (ACTIONS != null && TRANSACTIONS != null) guard.arm();
    }


    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean noActions() { boolean e = ACTIONS.isEmpty(); if (e) WORK.increment(); return e; }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean noTransactions() { boolean e = TRANSACTIONS.isEmpty(); if (e) WORK.increment(); return e; }

    @Patch(className = "zombie.core.ActionManager", methodName = "update", strictMatch = true)
    @Uses({"emptyActionTick"})
    public static class Actions {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return EmptyTick.noActions(); }
    }

    @Patch(className = "zombie.core.TransactionManager", methodName = "update", strictMatch = true)
    @Uses({"emptyActionTick"})
    public static class Transactions {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return EmptyTick.noTransactions(); }
    }
}
