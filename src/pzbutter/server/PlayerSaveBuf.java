package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.LongAdder;

/**
 * playerSaveBuf (audit N-06, buffer half): ServerPlayerDB.NetworkCharacterData starts every player save with a 32 KB buffer and
 * grows it by 32 KB per BufferOverflowException, running the whole player.save again each time (8 passes for a 256 KB player, on the
 * server's main thread). With the key on the first buffer is the size of the largest save seen so far (rounded up to 32 KB, at most
 * 1 MB, the game's own limit), so a big player saves in one pass. The saved bytes are identical. (Batching the per-player SQLite
 * commit is not done: a failure inside a batch would roll back the players saved before it.)
 */
@On(Threads.Kind.ANY)
public final class PlayerSaveBuf {
    private PlayerSaveBuf() {}

    public static final Guard guard = new Guard("playerSaveBuf");
    static final String CLS = "zombie/savefile/ServerPlayerDB$NetworkCharacterData";
    static final int STEP = 32768, MAX = 1048576;
    private static volatile int high = STEP;
    private static final LongAdder WORK = Work.counter("playerSaveBuf");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    static int roundUp(int bytes) { return Math.min(MAX, Math.max(STEP, (bytes + STEP - 1) / STEP * STEP)); }

    /** First buffer size of a player save. Public: the rewritten class calls it. */
    @Guarded(value = "guard", orElse = "32768", check = true)
    public static int start() { return high; }

    /** Replaces {@code ByteBuffer.position()} that sizes the saved array: remembers the largest save. */
    public static int pos(ByteBuffer bb) {
        int p = bb.position();
        if (guard.on && p > high - 1) { high = roundUp(p + 1); WORK.increment(); }
        return p;
    }

    static void resetForTest() { high = STEP; }
    static int highForTest() { return high; }

    private static boolean is32k(CodeElement e) { return e instanceof ConstantInstruction c && c.constantValue() instanceof Integer i && i == STEP; }
    private static boolean isPos(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("position") && i.owner().asInternalName().equals("java/nio/ByteBuffer")
            && i.type().equalsString("()I");
    }

    /** Null unless the constructor holds the 32768 initializer and exactly one ByteBuffer.position(), or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("PlayerSaveBuf.rewrite: m == null");
        int pos = 0, firstAt = -1, found = 0;
        String desc = null;
        for (var mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            int index = 0, p = 0, at = -1;
            for (var e : mm.code().get().elementList()) {
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/PlayerSaveBuf")) return pzbutter.Miss.because("PlayerSaveBuf.rewrite: e instanceof InvokeInstruction i && i.owner().asInternalName().equals(\"pzbutter/PlayerSave");
                if (is32k(e) && at < 0) at = index;   // the first 32768 is the initializer (the += growth comes later)
                if (isPos(e)) p++;
                index++;
            }
            if (mm.methodName().equalsString("<init>") && at >= 0 && p == 1) { found++; firstAt = at; pos = p; desc = mm.methodType().stringValue(); }
        }
        if (found != 1 || pos != 1) return pzbutter.Miss.because("PlayerSaveBuf.rewrite: found != 1 || pos != 1");
        final String want = desc;
        final int target = firstAt;
        ClassDesc me = ClassDesc.of("pzbutter.PlayerSaveBuf");
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("<init>") && x.methodType().equalsString(want), new CodeTransform() {
            int n;
            @Override public void atStart(CodeBuilder cb) { n = 0; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int at = n++;
                if (at == target) { cb.invokestatic(me, "start", MethodTypeDesc.of(ConstantDescs.CD_int)); return; }
                if (isPos(e)) { cb.invokestatic(me, "pos", MethodTypeDesc.of(ConstantDescs.CD_int, ClassDesc.of("java.nio.ByteBuffer"))); return; }
                cb.with(e);
            }
        });
    }
}
