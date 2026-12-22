package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/** Plan 32 rewrites of IsoRoom. Each returns null unless every anchor was found exactly as expected. */
final class RoomRewrites {
    private RoomRewrites() {}

    static final String ROOM = "zombie/iso/areas/IsoRoom";

    /**
     * roomSquareIndex: IsoRoom's constructor ends with {@code squares = new ArrayList()}; the list becomes a pzbutter.RoomSquares (an ArrayList subclass).
     * The anchor is the exact run new ArrayList / dup / invokespecial ArrayList.&lt;init&gt;()V / putfield IsoRoom.squares, found once.
     */
    static byte[] squares(byte[] cf, ClassLoader loader) {
        ClassDesc rs = ClassDesc.of("pzbutter.RoomSquares"), room = ClassDesc.of("zombie.iso.areas.IsoRoom"), al = ClassDesc.of("java.util.ArrayList");
        int[] hits = {0};
        CodeTransform ct = new CodeTransform() {
            final List<CodeElement> held = new ArrayList<>();

            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int n = held.size();
                if (n == 0) {
                    if (isNewList(e)) held.add(e); else cb.with(e);
                    return;
                }
                if ((n == 1 && e instanceof StackInstruction s && s.opcode() == Opcode.DUP)
                        || (n == 2 && e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKESPECIAL
                            && i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString("<init>") && i.type().equalsString("()V"))) {
                    held.add(e);
                    return;
                }
                if (n == 3 && e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.owner().asInternalName().equals(ROOM)
                        && f.name().equalsString("squares")) {
                    hits[0]++;
                    held.clear();
                    cb.new_(rs).dup().invokespecial(rs, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cb.with(e);
                    return;
                }
                flush(cb);
                accept(cb, e);
            }

            @Override public void atEnd(CodeBuilder cb) { flush(cb); }

            private void flush(CodeBuilder cb) {
                List<CodeElement> h = new ArrayList<>(held);
                held.clear();
                for (CodeElement x : h) cb.with(x);
            }

            private boolean isNewList(CodeElement e) {
                return e instanceof NewObjectInstruction o && o.className().asInternalName().equals("java/util/ArrayList");
            }
        };
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(ROOM)) return pzbutter.Miss.because("RoomRewrites.squares: !m.thisClass().asInternalName().equals(ROOM)");
            byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("<init>"), ct));
            return hits[0] == 1 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("RoomRewrites.squares: catch (Throwable t)");
        }
    }
}
