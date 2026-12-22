package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.atomic.LongAdder;

/**
 * bloodRelevanceCull (audit N-13): GameServer.sendBloodSplatter sends every blood splatter to every connected player, however far
 * away. With the key on a connection gets it only when the spot is inside an area the player sees (UdpConnection.isRelevantTo, the
 * same test the server uses for other events). A player far away misses a splatter they could not see; one who walks there later
 * sees the floor as the game loads it. The rewrite wraps the loop body: after the connection is read, an irrelevant one jumps to the
 * loop's increment.
 */
@On(Threads.Kind.ANY)
public final class BloodCull {
    private BloodCull() {}

    public static final Guard guard = new Guard("bloodRelevanceCull");
    static final String CLS = "zombie/network/GameServer";
    private static final LongAdder WORK = Work.counter("bloodRelevanceCull");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    /** True when the connection should get the splatter at (x, y). Public: the rewritten class calls it. */
    public static boolean send(zombie.core.raknet.UdpConnection c, float x, float y) {
        if (!guard.on || c == null) return true;
        try {
            if (c.isRelevantTo(x, y)) return true;
            WORK.increment();
            return false;
        } catch (Throwable t) { guard.fail(t); return true; }
    }

    private static boolean isSender(java.lang.classfile.MethodModel mm) {
        return mm.methodName().equalsString("sendBloodSplatter") && mm.methodTypeSymbol().descriptorString().equals("(Lzombie/inventory/types/HandWeapon;FFFLzombie/iso/Vector2;ZZ)V");
    }

    private static boolean startsPacket(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("startPacket") && i.owner().asInternalName().equals("zombie/core/raknet/UdpConnection");
    }

    /** Null unless sendBloodSplatter has one startPacket call and one loop increment of local 7 and a connection store in local 8, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("BloodCull.rewrite: m == null");
        int starts = 0, incs = 0, stores = 0;
        for (var mm : m.methods()) {
            if (!isSender(mm) || mm.code().isEmpty()) continue;
            for (var e : mm.code().get().elementList()) {
                if (startsPacket(e)) starts++;
                if (e instanceof IncrementInstruction in && in.slot() == 7 && in.constant() == 1) incs++;
                if (e instanceof StoreInstruction s && s.slot() == 8 && s.typeKind() == TypeKind.REFERENCE) stores++;
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/BloodCull")) return pzbutter.Miss.because("BloodCull.rewrite: e instanceof InvokeInstruction i && i.owner().asInternalName().equals(\"pzbutter/BloodCull\"");
            }
        }
        if (starts != 1 || incs != 1 || stores != 1) return pzbutter.Miss.because("BloodCull.rewrite: starts != 1 || incs != 1 || stores != 1");
        ClassDesc me = ClassDesc.of("pzbutter.BloodCull");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("zombie.core.raknet.UdpConnection"), ConstantDescs.CD_float, ConstantDescs.CD_float);
        return Rewrites.apply(m, loader, BloodCull::isSender, new CodeTransform() {
            Label next;
            @Override public void atStart(CodeBuilder cb) { next = null; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof IncrementInstruction in && in.slot() == 7 && next != null) { cb.labelBinding(next); cb.with(e); return; }
                cb.with(e);
                if (e instanceof StoreInstruction s && s.slot() == 8 && s.typeKind() == TypeKind.REFERENCE) {
                    next = cb.newLabel();
                    Label ok = cb.newLabel();
                    cb.aload(8).fload(1).fload(2).invokestatic(me, "send", t).ifne(ok).goto_(next).labelBinding(ok);
                }
            }
        });
    }
}
