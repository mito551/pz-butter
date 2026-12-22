package pzbutter;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_float;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_long;
import static java.lang.constant.ConstantDescs.CD_void;

/**
 * Plan 34 Z-LAZY, {@code lazyPose}: stock searches all 60 bones' keyframe spans on every tick of every animation track, and the
 * only reader is the per-bone get(bone). With the key on, a tick records its animation time and marks the 60 bones stale; the
 * first get of a bone runs the game's own search for it, for that time and from that bone's previous span. Pending bones are
 * filled before the track's clip changes.
 */
@On(Threads.Kind.ANY)
public final class LazyPose {
    private LazyPose() {}

    static final Guard guard = new Guard("lazyPose");
    static final String TRACK = "zombie/core/skinnedmodel/animation/AnimationTrack";
    private static final int BONES = 60;

    /** Head of updatePoseInternal. */
    public static boolean on() { return guard.on; }

    private static final ClassDesc SELF = ClassDesc.ofInternalName(TRACK);
    private static final ClassDesc SPAN = ClassDesc.ofInternalName(TRACK + "$KeyframeSpan");
    private static final MethodTypeDesc ONE = MethodTypeDesc.of(CD_void, CD_int), NONE = MethodTypeDesc.of(CD_void);

    /** Null unless the class has the known shape: the 60-bone loop, get, resetInternal and three clip writes. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TRACK)) return pzbutter.Miss.because("LazyPose.rewrite: !m.thisClass().asInternalName().equals(TRACK)");
        int found = 0, clipWrites = 0;
        for (MethodModel x : m.methods()) {
            String n = x.methodName().stringValue(), d = x.methodType().stringValue();
            if (n.equals("updatePoseInternal") && d.equals("()V") || n.equals("resetInternal")
                || n.equals("get") && d.startsWith("(ILorg/lwjgl/util/vector/Vector3f;")) found++;
            if (n.startsWith("pzb$")) return pzbutter.Miss.because("LazyPose.rewrite: n.startsWith(\"pzb$\")");
            if (x.code().isPresent()) for (CodeElement e : x.code().get()) if (isClipWrite(e)) clipWrites++;
        }
        if (found != 3 || clipWrites != 3) return pzbutter.Miss.because("LazyPose.rewrite: found != 3 || clipWrites != 3");
        ClassTransform bodies = (ClassBuilder out, ClassElement el) -> {
            if (!(el instanceof MethodModel x) || x.code().isEmpty()) { out.with(el); return; }
            String n = x.methodName().stringValue(), d = x.methodType().stringValue();
            out.transformMethod(x, java.lang.classfile.MethodTransform.transformingCode(new CodeTransform() {
                @Override public void atStart(CodeBuilder cb) {
                    if (n.equals("updatePoseInternal")) mark(cb);
                    else if (n.equals("resetInternal")) cb.aload(0).lconst_0().putfield(SELF, "pzb$stale", CD_long);
                    else if (n.equals("get") && d.startsWith("(ILorg/lwjgl/util/vector/Vector3f;"))
                        cb.aload(0).iload(1).invokevirtual(SELF, "pzb$one", ONE);
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) {
                    // [track, clip] -> fill the track's pending bones under the old clip -> [track, clip]
                    if (isClipWrite(e)) cb.swap().dup().invokevirtual(SELF, "pzb$fill", NONE).swap();
                    cb.with(e);
                }
            }));
        };
        byte[] done = FastTransform.classFile(loader).transformClass(m, bodies.andThen(ClassTransform.endHandler(LazyPose::members)));
        guard.arm();   // the rewrite runs only when the key is on
        return done;
    }

    private static boolean isClipWrite(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("currentClip")
            && f.owner().asInternalName().equals(TRACK);
    }

    private static void mark(CodeBuilder cb) {
        Label stock = cb.newLabel();
        cb.invokestatic(ClassDesc.of("pzbutter.LazyPose"), "on", MethodTypeDesc.of(CD_boolean)).ifeq(stock)
            .aload(0).aload(0).invokevirtual(SELF, "getCurrentAnimationTime", MethodTypeDesc.of(CD_float)).putfield(SELF, "pzb$time", CD_float)
            .aload(0).loadConstant((1L << BONES) - 1).putfield(SELF, "pzb$stale", CD_long)
            .return_()
            .labelBinding(stock)
            .aload(0).lconst_0().putfield(SELF, "pzb$stale", CD_long);   // the stock loop fills every bone
    }

    private static void members(ClassBuilder out) {
        out.withField("pzb$stale", CD_long, ClassFile.ACC_PRIVATE);
        out.withField("pzb$time", CD_float, ClassFile.ACC_PRIVATE);
        // if the bone's bit is set: clear it, then getKeyframeSpan(bone, pzb$time, pose[bone])
        out.withMethodBody("pzb$one", ONE, ClassFile.ACC_PRIVATE, cb -> {
            Label done = cb.newLabel();
            cb.aload(0).getfield(SELF, "pzb$stale", CD_long).lconst_1().iload(1).lshl().land().lconst_0().lcmp().ifeq(done)
                .aload(0).dup().getfield(SELF, "pzb$stale", CD_long).lconst_1().iload(1).lshl().loadConstant(-1L).lxor().land()
                .putfield(SELF, "pzb$stale", CD_long)
                .aload(0).iload(1).aload(0).getfield(SELF, "pzb$time", CD_float)
                .aload(0).getfield(SELF, "pose", SPAN.arrayType()).iload(1).aaload()
                .invokevirtual(SELF, "getKeyframeSpan", MethodTypeDesc.of(SPAN, CD_int, CD_float, SPAN)).pop()
                .labelBinding(done).return_();
        });
        out.withMethodBody("pzb$fill", NONE, ClassFile.ACC_PRIVATE, cb -> {
            Label done = cb.newLabel(), loop = cb.newLabel();
            cb.aload(0).getfield(SELF, "pzb$stale", CD_long).lconst_0().lcmp().ifeq(done);
            int i = cb.allocateLocal(TypeKind.INT);
            cb.iconst_0().istore(i).labelBinding(loop).iload(i).bipush(BONES).if_icmpge(done)
                .aload(0).iload(i).invokevirtual(SELF, "pzb$one", ONE).iinc(i, 1).goto_(loop)
                .labelBinding(done).return_();
        });
    }
}
