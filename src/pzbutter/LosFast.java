package pzbutter;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Interfaces;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Stack;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;

/**
 * playerLosFast, the rest of the sight pass (Plan 33 B3): the objects updateLOS spots are collected and added to its list in one
 * call (one lock instead of one per object); a player's sneak modifier, which every zombie testing that player asked the perk list
 * for, is worked out once per player and frame; and moving objects get the stamps {@link SpottedStack} uses.
 */
@On(Threads.Kind.ANY)
public final class LosFast {
    private LosFast() {}

    // ---- the spotted list ----

    private static final ArrayList<Object> pending = new ArrayList<>();
    private static Stack<Object> into;

    /** Stands where updateLOS called {@code spottedList.add(object)}. */
    @SuppressWarnings("unchecked")
    public static boolean collect(Stack<?> list, Object o) {
        Stack<Object> l = (Stack<Object>) list;
        if (!ZombiePatches.losGuard.on || !Threads.main()) return l.add(o);
        if (into != l) flush();
        into = l;
        pending.add(o);
        return true;
    }

    /** Before every other use of the list in updateLOS, and before it returns. */
    public static void flush() {
        Stack<Object> l = into;
        if (l == null || !Threads.main()) return;
        into = null;
        try { l.addAll(pending); }
        finally { pending.clear(); }
    }

    // ---- the sneak modifier ----

    private static final Object[] who = new Object[SpottedStack.SLOTS];

    static { WorldExit.join("playerLosFast", () -> java.util.Arrays.fill(who, null)).holds(() -> WorldExit.filled(who)); }
    private static final long[] when = new long[SpottedStack.SLOTS];
    private static final float[] mod = new float[SpottedStack.SLOTS];

    /** Stands where a zombie's sight test called {@code target.getSneakSpotMod()}. */
    public static float sneakSpotMod(IsoGameCharacter c) {
        if (!ZombiePatches.losGuard.on || !Threads.main() || !(c instanceof IsoPlayer p)) return c.getSneakSpotMod();
        int i = p.getPlayerNum();
        if (i < 0 || i >= who.length) return c.getSneakSpotMod();
        long frame = zombie.MovingObjectUpdateScheduler.instance.getFrameCounter();
        if (who[i] == c && when[i] == frame) return mod[i];
        float v = c.getSneakSpotMod();
        who[i] = c;
        when[i] = frame;
        mod[i] = v;
        return v;
    }

    // ---- rewrites ----

    static final String PLAYER = "zombie/characters/IsoPlayer", ZOMBIE = "zombie/characters/IsoZombie", MOVING = "zombie/iso/IsoMovingObject";
    private static final ClassDesc SELF = ClassDesc.of("pzbutter.LosFast"), STACK = ClassDesc.of("java.util.Stack");

    static byte[] list(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PLAYER)) return pzbutter.Miss.because("LosFast.list: !m.thisClass().asInternalName().equals(PLAYER)");
        var method = Rewrites.method(m, "updateLOS", "()V");
        if (method == null || method.code().isEmpty()) return pzbutter.Miss.because("LosFast.list: method == null || method.code().isEmpty()");
        var real = method.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
        int adds = 0;
        for (int i = 0; i < real.size(); i++) {
            if (real.get(i) instanceof InvokeInstruction x && x.name().equalsString("collect")) return pzbutter.Miss.because("LosFast.list: real.get(i) instanceof InvokeInstruction x && x.name().equalsString(\"collect\")");
            if (isList(real.get(i)) && i + 2 < real.size() && real.get(i + 1) instanceof LoadInstruction && isAdd(real.get(i + 2))) adds++;
        }
        if (adds == 0) return pzbutter.Miss.because("LosFast.list: adds == 0");
        MethodTypeDesc flush = MethodTypeDesc.of(ConstantDescs.CD_void);
        CodeTransform ct = CodeTransform.ofStateful(() -> new CodeTransform() {
            CodeElement field, load;   // a read of the list not yet written: an add collects, anything else flushes first
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (field != null && load == null && e instanceof LoadInstruction) { load = e; return; }
                if (field != null) {
                    boolean add = load != null && isAdd(e);
                    if (!add) cb.invokestatic(SELF, "flush", flush);
                    cb.with(field);
                    if (load != null) cb.with(load);
                    field = load = null;
                    if (add) {
                        cb.invokestatic(SELF, "collect", MethodTypeDesc.of(ConstantDescs.CD_boolean, STACK, ConstantDescs.CD_Object));
                        return;
                    }
                }
                if (isList(e)) { field = e; return; }
                if (e instanceof ReturnInstruction) cb.invokestatic(SELF, "flush", flush);
                cb.with(e);
            }
        });
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateLOS") && x.methodType().equalsString("()V"), ct));
    }

    private static boolean isList(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD && f.name().equalsString("spottedList");
    }

    private static boolean isAdd(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/Stack") && i.name().equalsString("add")
            && i.type().equalsString("(Ljava/lang/Object;)Z");
    }

    private static boolean isSneak(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("getSneakSpotMod") && i.type().equalsString("()F");
    }

    static byte[] sneak(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return pzbutter.Miss.because("LosFast.sneak: !m.thisClass().asInternalName().equals(ZOMBIE)");
        if (m.methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream()).noneMatch(LosFast::isSneak)) return pzbutter.Miss.because("LosFast.sneak: m.methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream()");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies((cb, e) -> {
            if (isSneak(e)) cb.invokestatic(SELF, "sneakSpotMod", MethodTypeDesc.of(ConstantDescs.CD_float, ClassDesc.of("zombie.characters.IsoGameCharacter")));
            else cb.with(e);
        }));
    }

    /** IsoMovingObject implements {@link Stamped} with a field made on first use. Needs a signed preload start. */
    static byte[] stamps(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(MOVING)) return pzbutter.Miss.because("LosFast.stamps: !m.thisClass().asInternalName().equals(MOVING)");
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$spotGen"))) return pzbutter.Miss.because("LosFast.stamps: m.fields().stream().anyMatch(x -> x.fieldName().equalsString(\"pzb$spotGen\"))");
        ClassDesc self = ClassDesc.ofInternalName(MOVING), ints = ConstantDescs.CD_int.arrayType();
        var names = new ArrayList<ClassDesc>();
        m.interfaces().stream().map(ClassEntry::asSymbol).forEach(names::add);
        names.add(ClassDesc.of("pzbutter.Stamped"));
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.ofStateful(() -> new ClassTransform() {
            @Override public void accept(ClassBuilder cb, ClassElement e) {
                if (!(e instanceof Interfaces)) cb.with(e);
            }
            @Override public void atEnd(ClassBuilder cb) {
                cb.withInterfaceSymbols(names);
                cb.withField("pzb$spotGen", ints, ClassFile.ACC_PRIVATE | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC);
                cb.withMethodBody("pzb$spotGen", MethodTypeDesc.of(ints), ClassFile.ACC_PUBLIC, c -> {
                    var have = c.newLabel();
                    c.aload(0).getfield(self, "pzb$spotGen", ints).dup().ifnonnull(have)
                     .pop().aload(0).bipush(SpottedStack.SLOTS).newarray(java.lang.classfile.TypeKind.INT).putfield(self, "pzb$spotGen", ints)
                     .aload(0).getfield(self, "pzb$spotGen", ints)
                     .labelBinding(have).areturn();
                });
            }
        }));
    }
}
