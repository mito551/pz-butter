package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.atomic.AtomicInteger;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * vehicleChatSkip: every drawn vehicle walks all its parts every frame to find radio text (BaseVehicle.renderlast does nothing else).
 * The text elements report when they start and stop showing; while none shows, the walk is skipped. An element thrown away while
 * it still shows leaves the count above zero, which only means the walk runs as stock.
 */
public final class ChatShowing {
    private ChatShowing() {}

    public static final Guard guard = new Guard("vehicleChatSkip");
    static final String CLS = "zombie/chat/ChatElement", LINES = "zombie/chat/ChatElement$PlayerLines";
    /** True once ChatElement itself reports: without it the count would stay 0 while text shows. */
    static volatile boolean counted;
    private static final AtomicInteger SHOWING = new AtomicInteger();

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** Just before an element's flag is written. Public: the rewritten classes call it. */
    public static void note(Object chat, boolean next) { note(((zombie.chat.ChatElement) chat).getHasChatToDisplay(), next); }

    static void note(boolean was, boolean next) { if (was != next) SHOWING.addAndGet(next ? 1 : -1); }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean none() { return counted && SHOWING.get() == 0; }

    static void resetForTest() { SHOWING.set(0); }

    private static byte[] rewrite(byte[] classFile, ClassLoader loader, String cls, int want) {
        ClassModel m = Rewrites.parseAs(classFile, cls);
        if (m == null) return Miss.because("ChatShowing.rewrite: not " + cls);
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("hasChatToDisplay")) {
                hits[0]++;
                cb.dup2().invokestatic(ClassDesc.of("pzbutter.ChatShowing"), "note", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;Z)V"));
            }
            cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, null, ct);
        return hits[0] == want ? out : Miss.because("ChatShowing.rewrite: expected " + want + " writes in " + cls + ", found " + hits[0]);
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        byte[] out = rewrite(classFile, loader, CLS, 4);
        counted = out != null;
        return out;
    }

    /** The inner class only ever writes false. Without this one the count can stay too high, never too low. */
    static byte[] rewriteLines(byte[] classFile, ClassLoader loader) { return rewrite(classFile, loader, LINES, 1); }

    @Patch(className = "zombie.vehicles.BaseVehicle", methodName = "renderlast", strictMatch = true)
    @Uses({"vehicleChatSkip"})
    @On(Threads.Kind.ANY)
    public static class RenderLast {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return none(); }
    }
}
