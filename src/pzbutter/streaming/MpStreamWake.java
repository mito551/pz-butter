package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * mpStreamWakeFast (audit N-09): the world streamer's thread is woken only when a local job is added (StreamWake.jobAdded). On a
 * multiplayer client the chunk parts and "not ready / not required" answers that arrive from the server (receiveChunkPart,
 * receiveNotRequired, receiveChunkNotReady) leave it asleep for its 20-140 ms pass; each now wakes it the same way a local job does.
 * The streamer's read buffer for inflating a received chunk grows from 1 KB to 32 KB, so a chunk is inflated in a few calls
 * instead of about fifty.
 */
@On(Threads.Kind.ANY)
public final class MpStreamWake {
    private MpStreamWake() {}

    public static final Guard guard = new Guard("mpStreamWakeFast");
    static final String CLS = "zombie/iso/WorldStreamer";
    static final int READ_BUF = 32768;
    private static final LongAdder WORK = Work.counter("mpStreamWakeFast");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    /** A chunk answer arrived from the server: wake the streamer like a local job does. */
    @Guarded(value = "guard", check = true)
    public static void work() { StreamWake.jobAdded(); WORK.increment(); }

    private static boolean isBuf(CodeElement e) { return e instanceof ConstantInstruction c && c.constantValue() instanceof Integer i && i == 1024; }
    private static boolean isReadBuf(CodeElement e) { return e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("readBuf"); }

    /** Null unless a constructor holds {@code sipush 1024; newarray byte; putfield readBuf} once, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("MpStreamWake.rewrite: m == null");
        int found = 0, ctors = 0, at = -1;
        for (var mm : m.methods()) {
            if (!mm.methodName().equalsString("<init>") || mm.code().isEmpty()) continue;
            ctors++;
            List<CodeElement> els = mm.code().get().elementList();
            for (int i = 0; i + 2 < els.size(); i++)
                if (isBuf(els.get(i)) && els.get(i + 1) instanceof java.lang.classfile.instruction.NewPrimitiveArrayInstruction && isReadBuf(els.get(i + 2))) { found++; at = i; }
        }
        if (found != 1 || ctors != 1) return pzbutter.Miss.because("MpStreamWake.rewrite: found != 1 || ctors != 1");
        final int target = at;
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("<init>"), new CodeTransform() {
            int n;
            @Override public void atStart(CodeBuilder cb) { n = 0; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (n++ == target) cb.ldc(READ_BUF); else cb.with(e);   // the 1024 of the readBuf initializer
            }
        });
    }

    @Patch(className = "zombie.iso.WorldStreamer", methodName = "receiveChunkPart")
    @Uses({"mpStreamWakeFast", "wake", "joinProgressBar"})
    public static class ChunkPart {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { JoinStall.chunk(); MpStreamWake.work(); }
    }

    @Patch(className = "zombie.iso.WorldStreamer", methodName = "receiveNotRequired")
    @Uses({"mpStreamWakeFast", "wake", "joinProgressBar"})
    public static class NotRequired {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { JoinStall.chunk(); MpStreamWake.work(); }
    }

    @Patch(className = "zombie.iso.WorldStreamer", methodName = "receiveChunkNotReady")
    @Uses({"mpStreamWakeFast", "wake"})
    public static class ChunkNotReady {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { MpStreamWake.work(); }
    }
}
