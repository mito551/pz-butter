package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Phase K9, {@code actionEvalParallel}: the zombie transition rules read nine values that are not plain reads. A batch task may
 * read them because every write or shared object they reach has a {@link PostBatch#hazard()} in front of it, which does nothing off
 * a task and otherwise sends the zombie back to the game thread, where stock reads the value again:
 * <ul>
 * <li>{@code IsoZombie.setTarget}, {@code IsoMovingObject.setThumpTarget} and the callbacks' {@code lungeTimer} writes bail only
 * when the value would change.</li>
 * <li>{@code IsoZombie.updateEatBodyTarget} bails for a zombie that has anything to eat (its setter draws a random number first).</li>
 * <li>{@code BaseVehicle.testCollisionWithCharacter} bails (it writes the vehicle), {@code getPoly} and {@code getPolyPlusRadius}
 * when the outline would be rebuilt, {@code AnimationPlayer.initSkinningData} before it writes (first read of a changed model).</li>
 * <li>The line checks run under {@code PipeRewrites.lineCheckLock}; the temporary vectors are per thread (WorkerTransform).</li>
 * </ul>
 * What is left are the game's lazy per-square and per-tile caches. These values are never pre-read for the animator.
 */
final class ActionGuards {
    private ActionGuards() {}

    static final Set<String> GUARDED = Set.of("battack", "beatbodytarget", "bgetupfromcrawl", "bhastarget", "blunge", "bthump",
        "bundervehicle", "isfacingtarget", "turndirection");

    static final String ZOMBIE = "zombie/characters/IsoZombie", MOVING = "zombie/iso/IsoMovingObject", VEHICLE = "zombie/vehicles/BaseVehicle",
        PLAYER = "zombie/core/skinnedmodel/animation/AnimationPlayer";
    private static final ClassDesc PB = ClassDesc.of("pzbutter.PostBatch");
    private static final MethodTypeDesc V = MethodTypeDesc.of(ConstantDescs.CD_void);

    static Boolean ready;   // null = not looked yet; tests set it

    /** True when every guard and the line-check lock are in the loaded classes. Without them the nine values stay refused. */
    static boolean ready() {
        Boolean r = ready;
        if (r != null) return r;
        boolean ok = false;
        try {
            ok = UpdateBatch.linesLocked(zombie.pathfind.PolygonalMap2.class);
            for (String c : List.of(ZOMBIE, MOVING, VEHICLE, PLAYER)) ok &= FastTransform.applied.contains("actionEvalParallel|" + c);
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok) Log.say("actionEvalParallel: a guard did not apply, the nine guarded values stay on the game thread");
        return ready = ok;
    }

    static byte[] zombie(byte[] cf, ClassLoader loader) {
        ClassDesc imo = ClassDesc.of("zombie.iso.IsoMovingObject"), self = ClassDesc.of("zombie.characters.IsoZombie");
        return rewrite(cf, loader, ZOMBIE, 2, List.of(
            new Entry(named("setTarget", "(Lzombie/iso/IsoMovingObject;)V"), cb -> ifChanges(cb, self, "target", imo)),
            new Entry(named("updateEatBodyTarget", "()V"), cb -> {
                var bail = cb.newLabel();
                var go = cb.newLabel();
                cb.aload(0).getfield(self, "bodyToEat", ClassDesc.of("zombie.iso.objects.IsoDeadBody")).ifnonnull(bail);
                cb.aload(0).getfield(self, "eatBodyTarget", imo).ifnull(go);
                cb.labelBinding(bail).invokestatic(PB, "hazard", V).labelBinding(go);
            })), m -> m.methodName().stringValue().startsWith("lambda$registerVariableCallbacks$"), (cb, e) -> {
                if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("lungeTimer")) {
                    // stack: zombie, new value. Equal: the write changes nothing; else the zombie goes back to the game thread
                    var same = cb.newLabel();
                    cb.dup2().swap().getfield(f.owner().asSymbol(), "lungeTimer", ConstantDescs.CD_float).fcmpl().ifeq(same);
                    cb.invokestatic(PB, "hazard", V).labelBinding(same);
                }
                cb.with(e);
            });
    }

    static byte[] movingObject(byte[] cf, ClassLoader loader) {
        ClassDesc thump = ClassDesc.of("zombie.iso.objects.interfaces.Thumpable");
        return rewrite(cf, loader, MOVING, 1, List.of(new Entry(named("setThumpTarget", "(Lzombie/iso/objects/interfaces/Thumpable;)V"),
            cb -> ifChanges(cb, ClassDesc.of("zombie.iso.IsoMovingObject"), "thumpTarget", thump))), null, null);
    }

    static byte[] vehicle(byte[] cf, ClassLoader loader) {
        Consumer<CodeBuilder> dirty = cb -> {
            var clean = cb.newLabel();
            cb.aload(0).getfield(ClassDesc.of("zombie.vehicles.BaseVehicle"), "polyDirty", ConstantDescs.CD_boolean).ifeq(clean);
            cb.invokestatic(PB, "hazard", V).labelBinding(clean);
        };
        return rewrite(cf, loader, VEHICLE, 3, List.of(new Entry(m -> m.methodName().equalsString("testCollisionWithCharacter"), ActionGuards::always),
            new Entry(named("getPoly", "()Lzombie/pathfind/VehiclePoly;"), dirty),
            new Entry(named("getPolyPlusRadius", "()Lzombie/pathfind/VehiclePoly;"), dirty)), null, null);
    }

    /** isReady() calls initSkinningData() every time and it usually returns early: the guard sits at its two skinningData writes. */
    static byte[] animationPlayer(byte[] cf, ClassLoader loader) {
        int[] writes = {0};
        byte[] out = rewrite(cf, loader, PLAYER, 0, List.of(), named("initSkinningData", "()V"), (cb, e) -> {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("skinningData")) {
                always(cb);
                writes[0]++;
            }
            cb.with(e);
        });
        return writes[0] >= 2 ? out : null;
    }

    private static void always(CodeBuilder cb) { cb.invokestatic(PB, "hazard", V); }

    /** At a one-argument setter's start: a hazard unless the field already holds the argument. */
    private static void ifChanges(CodeBuilder cb, ClassDesc owner, String field, ClassDesc type) {
        var same = cb.newLabel();
        cb.aload(0).getfield(owner, field, type).aload(1).if_acmpeq(same);
        cb.invokestatic(PB, "hazard", V).labelBinding(same);
    }

    private record Entry(Predicate<MethodModel> which, Consumer<CodeBuilder> guard) {}

    private static Predicate<MethodModel> named(String name, String desc) {
        return m -> m.methodName().equalsString(name) && m.methodType().equalsString(desc);
    }

    /** Each entry's guard at the start of its methods, and {@code body} over the methods {@code bodies} picks. Null unless
     * at least {@code expect} methods got a guard, every entry among them. */
    private static byte[] rewrite(byte[] cf, ClassLoader loader, String cls, int expect, List<Entry> entries, Predicate<MethodModel> bodies, CodeTransform body) {
        ClassModel m = ClassFile.of().parse(cf);
        if (!m.thisClass().asInternalName().equals(cls)) return pzbutter.Miss.because("ActionGuards.rewrite: !m.thisClass().asInternalName().equals(cls)");
        var hit = new java.util.HashSet<Entry>();
        int[] n = {0};
        ClassTransform t = (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent()) {
                Entry entry = entries.stream().filter(x -> x.which().test(mm)).findFirst().orElse(null);
                boolean over = bodies != null && bodies.test(mm);
                if (entry != null || over) {
                    cb.transformMethod(mm, (mb, el) -> {
                        if (el instanceof java.lang.classfile.CodeModel code) mb.transformCode(code, new CodeTransform() {
                            @Override public void atStart(CodeBuilder b) { if (entry != null) entry.guard().accept(b); }
                            @Override public void accept(CodeBuilder b, CodeElement ce) { if (over) body.accept(b, ce); else b.with(ce); }
                        });
                        else mb.with(el);
                    });
                    if (entry != null) { hit.add(entry); n[0]++; }
                    return;
                }
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, t);
        return n[0] >= expect && hit.size() == entries.size() ? out : null;
    }
}
