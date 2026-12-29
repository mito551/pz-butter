package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * separateEdgeBits (Plan 34 Z-SEP Beat): separateEdgeCache's "is the neighbouring square blocked" answers are kept across frames,
 * until the game changes something they were computed from. Every write of a watched field, and every RecalcProperties, moves one
 * counter; an answer is served only while the counter still has the value it was computed under. One counter for the whole map:
 * any door anywhere drops every answer, and so does chunk loading.
 *
 * <p>Not watched, because getters hand the containers out and the change can go through that reference: a square's property set
 * and its object lists (a barricade is an object in a list). The game recalculates a square's properties after the changes it makes
 * itself; devEdgeBitsCheck is what shows whether that covers every case (0 of 200,000 kept answers differed in a town, 2026-12-29).
 */
public final class EdgeBits {
    private EdgeBits() {}

    static final String SQUARE = "zombie/iso/IsoGridSquare";
    private static final String OBJECTS = "zombie/iso/objects/";

    /** The fields isBlockedTo's answer comes from (42.22; a test scans the jar for writers outside CLASSES). */
    static final Map<String, Set<String>> FIELDS = Map.of(
        OBJECTS + "IsoDoor", Set.of("open", "north", "destroyed"),
        OBJECTS + "IsoThumpable", Set.of("open", "north", "isDoor", "destroyed"),
        OBJECTS + "IsoWindow", Set.of("open", "north", "destroyed"),
        OBJECTS + "IsoWindowFrame", Set.of("north"),
        SQUARE, Set.of("hasTypes"));

    /** Every class with a write of one of FIELDS. */
    static final List<String> CLASSES = List.of(OBJECTS + "IsoDoor", OBJECTS + "IsoThumpable", OBJECTS + "IsoWindow",
        OBJECTS + "IsoWindowFrame", SQUARE);

    private static long epoch = 1, seenFrame = -1;   // game thread
    private static volatile boolean elsewhere;       // another thread changed something since
    private static boolean keep, check;
    private static byte readyState;   // 0 = unknown, 1 = ready, -1 = missing hook
    static long compared, differed;

    static void init() {
        check = Settings.flag("devEdgeBitsCheck");
        keep = check || Settings.flag("separateEdgeBits");
        readyState = 0;
    }

    /** Called by the rewritten game classes, on any thread. The game thread's own changes count at once. */
    public static void changed() {
        if (Thread.currentThread() == FrameClock.mainThread) epoch++; else elsewhere = true;
    }

    /**
     * Game thread. The changes of other threads (map pieces being loaded, not yet in the world) count once a frame: loading does not drop the
     * answers at every square, and none is older than separateEdgeCache alone would keep it.
     */
    static long epoch() {
        if (elsewhere) {
            long f = zombie.MovingObjectUpdateScheduler.instance.getFrameCounter();
            if (f != seenFrame) { seenFrame = f; elsewhere = false; epoch++; }
        }
        return epoch;
    }

    /** True when answers may be kept across frames: asked for, and every writer class got its hooks. Game thread. */
    static boolean keeping() {
        if (!keep) return false;
        byte r = readyState;
        if (r != 0) return r > 0;
        boolean ok = true;
        try {
            for (String c : CLASSES) {
                Class.forName(c.replace('/', '.'), false, EdgeBits.class.getClassLoader());   // loaded, so its rewrite has run
                ok &= FastTransform.applied.contains("separateEdgeBits|" + c);
            }
        } catch (Throwable t) { ok = false; }
        if (!ok) Log.say("separateEdgeBits: a writer's hooks did not apply; answers are kept for one frame only");
        readyState = (byte) (ok ? 1 : -1);
        return ok;
    }

    static boolean checking() { return check; }

    /** devEdgeBitsCheck: a kept answer was about to be served and was computed again. */
    static void compared(boolean differs) {
        compared++;
        if (differs && ++differed <= 5) Log.say("devEdgeBitsCheck: a kept answer differs from the grid's");
        if (compared % 100_000 == 0) Log.say("devEdgeBitsCheck: " + differed + " of " + compared + " kept answers differed");
    }

    /** Adds changed() after every write of a watched field, and before every return of IsoGridSquare.RecalcProperties. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        String name = m.thisClass().asInternalName();
        if (!CLASSES.contains(name)) return pzbutter.Miss.because("EdgeBits.rewrite: !CLASSES.contains(name)");
        int writes = 0;
        boolean props = false;
        for (var mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            if (mm.methodName().equalsString("RecalcProperties") && mm.methodType().equalsString("()V")) props = true;
            for (var e : mm.code().get()) {
                if (watched(e)) writes++;
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/EdgeBits")) return pzbutter.Miss.because("EdgeBits.rewrite: e instanceof InvokeInstruction i && i.owner().asInternalName().equals(\"pzbutter/EdgeBits\")");
            }
        }
        if (writes == 0 || name.equals(SQUARE) && !props) return pzbutter.Miss.because("EdgeBits.rewrite: writes == 0 || name.equals(SQUARE) && !props");
        ClassDesc self = ClassDesc.of("pzbutter.EdgeBits");
        MethodTypeDesc none = MethodTypeDesc.of(ConstantDescs.CD_void);
        ClassTransform all = (cb, el) -> {
            if (!(el instanceof java.lang.classfile.MethodModel mm)) { cb.with(el); return; }
            boolean recalc = name.equals(SQUARE) && mm.methodName().equalsString("RecalcProperties") && mm.methodType().equalsString("()V");
            CodeTransform ct = (code, e) -> {
                if (recalc && e instanceof ReturnInstruction) code.invokestatic(self, "changed", none);
                code.with(e);
                if (watched(e)) code.invokestatic(self, "changed", none);
            };
            cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(ct));
        };
        return FastTransform.classFile(loader).transformClass(m, all);
    }

    private static boolean watched(java.lang.classfile.CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD
            && FIELDS.getOrDefault(f.owner().asInternalName(), Set.of()).contains(f.name().stringValue());
    }
}
