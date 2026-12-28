package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.behavior.BaseAnimalBehavior;
import zombie.iso.IsoMovingObject;

/**
 * animalLosFast (Plan 34 Z-ANIMAL): IsoAnimal.updateLOS calls behavior.spotted for every zombie in the cell. For an animal that does
 * not flee zombies, or a zombie more than 10 squares away, all that call can do is clear the animal's spottedChr and count lastAlerted
 * down by the frame's multiplier (R0: it returns, or falls through with its alert flag unset). Those calls are counted instead and
 * applied in one loop before the next call that can act, and at the end, so every effect keeps its order.
 */
@On(Threads.Kind.ANY)
public final class AnimalLos {
    private AnimalLos() {}

    static final Guard guard = new Guard("animalLosFast");
    static final String ANIMAL = "zombie/characters/animals/IsoAnimal";
    static final float ACTS_WITHIN = 10f;

    // game thread: the sight pass in progress
    private static IsoAnimal animal;
    private static BaseAnimalBehavior behavior;
    private static boolean fleesZombies;

    static { WorldExit.join("animalLosFast", () -> { animal = null; behavior = null; fleesZombies = false; }); }
    private static int pending;

    static int pending() { return pending; }

    static boolean onlyTicks(boolean fleesZombies, float distance) { return !fleesZombies || distance > ACTS_WITHIN; }

    /** What that many such calls leave in lastAlerted: one subtraction each, never below zero, in the game's float order. */
    static float ticked(float lastAlerted, float multiplier, int times) {
        if (times <= 0) return lastAlerted;
        if (lastAlerted <= 0f) return 0f;
        for (int i = 0; i < times; i++) {
            lastAlerted -= multiplier;
            if (lastAlerted <= 0f) return 0f;
        }
        return lastAlerted;
    }

    /** Head of updateLOS. */
    public static void begin(IsoAnimal self) {
        if (!Threads.main()) return;
        animal = self;
        behavior = null;
        pending = 0;
        boolean f = true;
        try { if (self != null && self.adef != null) f = self.adef.fleeZombies; } catch (Throwable ignored) {}
        fleesZombies = f;
    }

    /** In place of the call for a zombie. */
    public static void zombie(BaseAnimalBehavior b, IsoMovingObject z, boolean forced, float distance) {
        if (!Threads.main()) {   // the counted state belongs to the game thread
            b.spotted(z, forced, distance);
            return;
        }
        if (guard.on && animal != null && b.getClass() == BaseAnimalBehavior.class && (!fleesZombies || distance > ACTS_WITHIN)) {
            behavior = b;
            pending++;
            return;
        }
        flush();
        b.spotted(z, forced, distance);
    }

    /** In place of the call for a player: it can act. */
    public static void other(BaseAnimalBehavior b, IsoMovingObject chr, boolean forced, float distance) {
        flush();   // a no-op off the game thread
        b.spotted(chr, forced, distance);
    }

    /** Before an acting call, and before updateLOS returns. */
    public static void flush() {
        int n = pending;
        if (n == 0 || !Threads.main()) return;
        pending = 0;
        animal.spottedChr = null;
        behavior.lastAlerted = ticked(behavior.lastAlerted, zombie.GameTime.getInstance().getMultiplier(), n);
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ANIMAL)) return pzbutter.Miss.because("AnimalLos.rewrite: !m.thisClass().asInternalName().equals(ANIMAL)");
        ClassDesc self = ClassDesc.of("pzbutter.AnimalLos"), beh = ClassDesc.of("zombie.characters.animals.behavior.BaseAnimalBehavior"),
            moving = ClassDesc.of("zombie.iso.IsoMovingObject"), animalDesc = ClassDesc.ofInternalName(ANIMAL);
        MethodTypeDesc call = MethodTypeDesc.of(ConstantDescs.CD_void, beh, moving, ConstantDescs.CD_boolean, ConstantDescs.CD_float),
            none = MethodTypeDesc.of(ConstantDescs.CD_void);
        int[] seen = new int[3];   // starts, spotted calls, returns
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { seen[0]++; cb.aload(0).invokestatic(self, "begin", MethodTypeDesc.of(ConstantDescs.CD_void, animalDesc)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction i && i.name().equalsString("spotted") && i.opcode() == Opcode.INVOKEVIRTUAL) {
                    // the game's first call is the one under "instanceof IsoZombie", its second the one for players
                    cb.invokestatic(self, seen[1]++ == 0 ? "zombie" : "other", call);
                    return;
                }
                if (e instanceof ReturnInstruction) { seen[2]++; cb.invokestatic(self, "flush", none); }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateLOS") && x.methodType().equalsString("()V"), ct));
        if (seen[0] != 1 || seen[1] != 2 || seen[2] != 1) return pzbutter.Miss.because("AnimalLos.rewrite: seen[0] != 1 || seen[1] != 2 || seen[2] != 1");
        guard.arm();   // the rewrite runs only when the key is on
        return out;
    }
}
