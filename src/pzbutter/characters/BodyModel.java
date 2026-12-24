package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Set;

import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.model.Model;

/**
 * bodyModelCache (Plan 34 Z-BODY, Parity). IsoGameCharacter.getAnimationPlayer starts with ModelManager.getBodyModel(this): the animal flag, the
 * skeleton flag, the descriptor's gender. Its answer is kept per character in one immutable entry (descriptor reference, epoch, model) in the
 * injected field pzb$bm, and used while the character's descriptor is the same object and the epoch has not moved. The epoch moves on every write
 * that can change the answer: SurvivorDesc.load / setCharacterGender / setFemale, IsoZombie.setSkeleton, ModelManager.create (the body models'
 * load). Animals and debug sessions are never cached. A mod that hooks getBodyModel answers by things the epoch does not see (what the
 * character wears, whether a model has loaded, a setting), so while one does nothing is kept.
 */
public final class BodyModel {
    private BodyModel() {}

    public static final Guard guard = new Guard("bodyModelCache");
    static final String CHR = "zombie/characters/IsoGameCharacter";
    private static int epoch;
    private static final VarHandle EPOCH;
    static {
        try { EPOCH = MethodHandles.lookup().findStaticVarHandle(BodyModel.class, "epoch", int.class); }
        catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }
    private static final class Live {
        static final VarHandle BM;
        static {
            VarHandle h = null;
            try { h = MethodHandles.publicLookup().unreflectVarHandle(IsoGameCharacter.class.getField("pzb$bm")); }
            catch (Throwable ignored) {}
            BM = h;
        }
    }
    private static VarHandle testBm;
    private static volatile boolean live;
    public static volatile boolean on;
    static long hits, misses;

    record Entry(Object desc, int epoch, Model model) {}

    public static void bump() { EPOCH.getAndAdd(1); }

    static void bind(Class<?> chr) throws ReflectiveOperationException {
        if (chr == IsoGameCharacter.class) {
            if (Live.BM == null) throw new NoSuchFieldException("pzb$bm");
            testBm = Live.BM;
            live = true;
        } else {
            testBm = MethodHandles.publicLookup().unreflectVarHandle(chr.getField("pzb$bm"));
            live = false;
        }
    }

    static void init() {
        guard.arm();
        on = false;
        if (!guard.on) return;
        if (theirBody(ModCompat.theirs())) {
            guard.on = false;
            Log.say("bodyModelCache off: another mod chooses body models");
            return;
        }
        try { bind(IsoGameCharacter.class); on = true; }
        catch (Throwable t) { guard.on = false; Log.say("bodyModelCache off: the character class has no cache field (the rewrite did not apply)"); }
    }

    static boolean theirBody(java.util.List<ModCompat.Target> theirs) {
        return ModCompat.hooks(theirs, "zombie.core.skinnedmodel.ModelManager", "getBodyModel");
    }

    /** The stock call's answer, kept; getAnimationPlayer calls this in place of ModelManager.getBodyModel. */
    public static Model get(ModelManager mm, IsoGameCharacter c) {
        if (!on || zombie.core.Core.debug) return mm.getBodyModel(c);
        try {
            int ep = (int) EPOCH.getVolatile();
            Object d = c.getDescriptor();
            Entry e = (Entry) (live ? Live.BM.get(c) : testBm.get(c));
            if (e != null && e.desc == d && e.epoch == ep) { hits++; return e.model; }
            Model m = mm.getBodyModel(c);
            misses++;
            if (m != null && d != null && !c.isAnimal()) {
                Entry ne = new Entry(d, ep, m);
                if (live) Live.BM.set(c, ne); else testBm.set(c, ne);
            }
            return m;
        } catch (Throwable t) { guard.fail(t); return mm.getBodyModel(c); }
    }

    // ---- rewrites ----

    /** IsoGameCharacter: the field, and getAnimationPlayer's call. */
    static byte[] character(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHR)) return pzbutter.Miss.because("BodyModel.character: !m.thisClass().asInternalName().equals(CHR)");
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$bm"))) return pzbutter.Miss.because("BodyModel.character: m.fields().stream().anyMatch(x -> x.fieldName().equalsString(\"pzb$bm\"))");
        ClassDesc bm = ClassDesc.of("pzbutter.BodyModel"), mmd = ClassDesc.of("zombie.core.skinnedmodel.ModelManager"), chr = ClassDesc.of("zombie.characters.IsoGameCharacter"),
            model = ClassDesc.of("zombie.core.skinnedmodel.model.Model");
        int[] swapped = new int[1];
        CodeTransform t = new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction ii && ii.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL && ii.owner().asInternalName().equals("zombie/core/skinnedmodel/ModelManager")
                        && ii.name().equalsString("getBodyModel")) {
                    swapped[0]++;
                    cb.invokestatic(bm, "get", MethodTypeDesc.of(model, mmd, chr));
                    return;
                }
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent() && mm.methodName().equalsString("getAnimationPlayer") && mm.methodType().equalsString("()Lzombie/core/skinnedmodel/animation/AnimationPlayer;")) {
                cb.transformMethod(mm, MethodTransform.transformingCode(t));
                return;
            }
            cb.with(e);
        };
        ClassTransform field = ClassTransform.endHandler(cb -> cb.withField("pzb$bm", ConstantDescs.CD_Object, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC));
        byte[] out = FastTransform.classFile(loader).transformClass(m, body.andThen(field));
        return swapped[0] == 1 ? out : null;
    }

    /** The writers: the epoch moves at the start of each named method (all must exist). */
    static byte[] bumpAtStart(byte[] classFile, ClassLoader loader, String internalName, Set<String> names) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(internalName)) return pzbutter.Miss.because("BodyModel.bumpAtStart: !m.thisClass().asInternalName().equals(internalName)");
        for (String n : names) if (m.methods().stream().noneMatch(x -> x.methodName().equalsString(n) && x.code().isPresent())) return pzbutter.Miss.because("BodyModel.bumpAtStart: for (String n : names) if (m.methods().stream().noneMatch(x -> x.methodName().equalsString");
        boolean done = m.methods().stream().anyMatch(x -> names.contains(x.methodName().stringValue()) && x.code().isPresent()
            && x.code().get().elementList().stream().anyMatch(e -> e instanceof InvokeInstruction ii && ii.owner().asInternalName().equals("pzbutter/BodyModel")));
        if (done) return pzbutter.Miss.because("BodyModel.bumpAtStart: done");
        ClassDesc bm = ClassDesc.of("pzbutter.BodyModel");
        CodeTransform t = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.invokestatic(bm, "bump", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent() && names.contains(mm.methodName().stringValue())) {
                cb.transformMethod(mm, MethodTransform.transformingCode(t));
                return;
            }
            cb.with(e);
        };
        return FastTransform.classFile(loader).transformClass(m, body);
    }

    static byte[] desc(byte[] c, ClassLoader l) { return bumpAtStart(c, l, "zombie/characters/SurvivorDesc", Set.of("load", "setCharacterGender", "setFemale")); }

    static byte[] skeleton(byte[] c, ClassLoader l) { return bumpAtStart(c, l, "zombie/characters/IsoZombie", Set.of("setSkeleton")); }

    static byte[] models(byte[] c, ClassLoader l) { return bumpAtStart(c, l, "zombie/core/skinnedmodel/ModelManager", Set.of("create")); }
}
