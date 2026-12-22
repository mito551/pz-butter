package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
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

    // ---- TransactionManager.isConsistent: its description is only read by noise() lines, yet built on every check ----

    static final String TX = "zombie/core/TransactionManager";
    private static final String PACKET = "zombie/network/packets/ItemTransactionPacket";

    public static boolean noiseOn() { return zombie.debug.DebugType.Objects.isEnabled(zombie.debug.LogSeverity.Noise); }

    public static String format(String format, Object[] args) { return noiseOn() ? String.format(format, args) : ""; }

    // Object, not the packet type: a signature naming it would load a @PacketSetting class at preload
    public static String describe(Object packet) { return noiseOn() ? ((zombie.network.packets.ItemTransactionPacket) packet).getDescription() : ""; }

    /** isConsistent's String.format and getDescription calls go through the two helpers above. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TX)) return Miss.because("EmptyTick.rewrite: not TransactionManager");
        ClassDesc self = ClassDesc.of("pzbutter.EmptyTick");
        int[] hits = {0, 0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/String") && i.name().equalsString("format")
                    && i.type().equalsString("(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;")) {
                hits[0]++;
                cb.invokestatic(self, "format", i.typeSymbol());
            } else if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(PACKET) && i.name().equalsString("getDescription")) {
                hits[1]++;
                cb.invokestatic(self, "describe", MethodTypeDesc.of(ClassDesc.of("java.lang.String"), ClassDesc.of("java.lang.Object")));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("isConsistent"), ct));
        return hits[0] == 1 && hits[1] == 1 ? out : Miss.because("EmptyTick.rewrite: expected one format and one getDescription");
    }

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
