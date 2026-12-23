package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;

/** fakeDeadFirst: IsoZombie.isFakeDead reads a sandbox option and looks for stairs before it looks at its own flag. A clear flag means no, whatever the two say. */
@On(Threads.Kind.ANY)
public final class FakeDead {
    private FakeDead() {}

    public static final Guard guard = new Guard("fakeDeadFirst");
    static final String CLS = "zombie/characters/IsoZombie";

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** if (!this.fakeDead) return false; in front of the stock body. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("FakeDead.rewrite: not IsoZombie");
        long n = m.methods().stream().filter(x -> x.methodName().equalsString("isFakeDead") && x.methodType().equalsString("()Z")).count();
        if (n != 1) return Miss.because("FakeDead.rewrite: expected one isFakeDead()Z, found " + n);
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("isFakeDead") && x.methodType().equalsString("()Z"), new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                cb.aload(0).getfield(ClassDesc.of("zombie.characters.IsoZombie"), "fakeDead", ConstantDescs.CD_boolean)
                  .ifThen(Opcode.IFEQ, b -> b.iconst_0().ireturn());
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        });
    }
}
