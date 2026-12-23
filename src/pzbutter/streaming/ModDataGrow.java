package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * modDataSaveGrow: the buffer for saving the mods' world data starts at 1 MB and grows by 512 KB, and each time the mod table being written
 * starts again. It grows by half its size instead, and after a load it starts a little above the size of the file just read.
 */
@On(Threads.Kind.ANY)
public final class ModDataGrow {
    private ModDataGrow() {}

    public static final Guard guard = new Guard("modDataSaveGrow");
    static final String CLS = "zombie/world/moddata/GlobalModData";
    private static final long MAX = Integer.MAX_VALUE - 64L;

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** The buffer's next size. Public: the rewritten class calls it. */
    public static int next(int cap, int step) {
        if (!guard.on) return cap + step;
        return (int) Math.min(MAX, Math.max((long) cap + step, cap + cap / 2L));
    }

    /** The first save's buffer size after loading a file of that size; -1 = the game's own start. Public: the rewritten class calls it. */
    public static int first(int size) {
        if (!guard.on || size <= 0) return -1;
        return (int) Math.min(MAX, size + Math.max(size / 4L, 1048576L));
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("ModDataGrow.rewrite: not GlobalModData");
        ClassDesc self = ClassDesc.of("pzbutter.ModDataGrow"), game = ClassDesc.of("zombie.world.moddata.GlobalModData");
        int[] hits = {0, 0};
        byte[] grown = Rewrites.apply(m, loader, x -> x.methodName().equalsString("ensureCapacity"), new CodeTransform() {
            private boolean step;   // the constant 524288 came just before
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (step && e instanceof OperatorInstruction o && o.opcode() == Opcode.IADD) {
                    hits[0]++;
                    cb.invokestatic(self, "next", MethodTypeDesc.ofDescriptor("(II)I"));
                } else cb.with(e);
                if (e instanceof java.lang.classfile.Instruction) step = e instanceof ConstantInstruction c && Integer.valueOf(524288).equals(c.constantValue());
            }
        });
        if (hits[0] != 1) return Miss.because("ModDataGrow.rewrite: expected 1 growth step, found " + hits[0]);
        CodeTransform load = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/nio/ByteBuffer") && i.name().equalsString("allocate")) {
                hits[1]++;
                cb.dup().invokestatic(self, "first", MethodTypeDesc.ofDescriptor("(I)I")).putstatic(game, "lastBlockSize", ConstantDescs.CD_int);
            }
            cb.with(e);
        };
        byte[] out = Rewrites.apply(Rewrites.parseAs(grown, CLS), loader, x -> x.methodName().equalsString("load") && x.methodType().equalsString("()V"), load);
        return hits[1] == 1 ? out : Miss.because("ModDataGrow.rewrite: expected 1 buffer in load, found " + hits[1]);
    }
}
