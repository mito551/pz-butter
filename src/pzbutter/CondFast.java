package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Field;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableReference;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableType;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSource;

/**
 * actionConditionFast, Plan 33 B2. A variable reference decides once how it is looked up (a plain name goes straight to the
 * source's handle lookup; a blank or sub-source name keeps the game's path). And an action condition that compares a boolean or
 * int variable with a constant of the same kind works out the compare result from the typed value, without boxing it; the game's
 * own resolveCompareTo turns that result into the answer.
 */
@On(Threads.Kind.ANY)
public final class CondFast {
    private CondFast() {}

    static final String REFERENCE = "zombie/core/skinnedmodel/advancedanimation/AnimationVariableReference";
    static final String CONDITION = "zombie/characters/action/conditions/CharacterVariableCondition";

    /** The cached decision of a reference whose lookup keeps the game's path. */
    static final Object STOCK = new Object();

    /** The handle when the name is plain, else {@link #STOCK}. A reference's names are fixed once it is built. */
    public static Object resolve(AnimationVariableReference ref) {
        String name = ref.getName();
        if (name.isBlank() || ref.getSubVariableSourceName() != null) return STOCK;
        return AnimationVariableHandle.alloc(name);
    }

    // ---- the specialised compare ----

    /** "Not specialised": the game's passes runs. */
    public static final int NONE = Integer.MIN_VALUE;

    private static volatile Class<?> lookupClass;
    private static volatile Field reference;

    /**
     * lhs compared with rhs as the game would ({@code compareTo}'s sign) when one side is a variable lookup holding a boolean or
     * int and the other a constant of that kind, else {@link #NONE}. An int variable is taken as its absolute value, as the
     * game's print-and-parse reads it.
     */
    public static int compare(Object lhs, Object rhs, IAnimationVariableSource owner) {
        if (!ZombieMemo.condGuard.on || owner == null) return NONE;
        try {
            boolean variableLeft = rhs instanceof Boolean || rhs instanceof Integer;
            Object constant = variableLeft ? rhs : lhs, variable = variableLeft ? lhs : rhs;
            if (!(constant instanceof Boolean || constant instanceof Integer)) return NONE;
            if (variable == null || !isLookup(variable.getClass())) return NONE;
            IAnimationVariableSlot slot = ((AnimationVariableReference) reference.get(variable)).getVariable(owner);
            if (slot == null) return NONE;
            int c;
            if (constant instanceof Boolean b) {
                if (slot.getType() != AnimationVariableType.Boolean) return NONE;
                c = Boolean.compare(slot.getValueBool(), b);
            } else {
                if (slot.getType() != AnimationVariableType.Int) return NONE;
                c = Integer.compare(Math.abs(slot.getValueInt()), (Integer) constant);
            }
            return variableLeft ? c : -c;   // both compares answer -1, 0 or 1, or a small difference: negation is safe
        } catch (Throwable t) {
            ZombieMemo.condGuard.fail(t);
            return NONE;
        }
    }

    private static boolean isLookup(Class<?> c) throws ReflectiveOperationException {
        if (c == lookupClass) return true;
        if (!c.getName().equals("zombie.characters.action.conditions.CharacterVariableCondition$CharacterVariableLookup")) return false;
        Field f = c.getDeclaredField("variableReference");
        f.setAccessible(true);
        reference = f;
        lookupClass = c;
        return true;
    }

    // ---- rewrites ----

    private static final String GET = "(Lzombie/core/skinnedmodel/advancedanimation/IAnimationVariableSource;)Lzombie/core/skinnedmodel/advancedanimation/IAnimationVariableSlot;";

    /** AnimationVariableReference gets the field pzb$how and a fast path before getVariable's body. Needs a signed preload start. */
    static byte[] reference(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(REFERENCE)) return pzbutter.Miss.because("CondFast.reference: !m.thisClass().asInternalName().equals(REFERENCE)");
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$how"))) return pzbutter.Miss.because("CondFast.reference: m.fields().stream().anyMatch(x -> x.fieldName().equalsString(\"pzb$how\"))");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("getVariable") && x.methodType().equalsString(GET))) return pzbutter.Miss.because("CondFast.reference: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"getVariable\") && x.method");
        ClassDesc self = ClassDesc.ofInternalName(REFERENCE), pkg = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle"),
            source = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSource"),
            slot = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot");
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("getVariable") && x.methodType().equalsString(GET), new CodeTransform() {
                @Override public void atStart(CodeBuilder cb) {
                    var have = cb.newLabel();
                    var stock = cb.newLabel();
                    var nothing = cb.newLabel();
                    cb.aload(0).getfield(self, "pzb$how", ConstantDescs.CD_Object).dup().ifnonnull(have)
                      .pop().aload(0).invokestatic(ClassDesc.of("pzbutter.CondFast"), "resolve", MethodTypeDesc.of(ConstantDescs.CD_Object, self))
                      .dup().aload(0).swap().putfield(self, "pzb$how", ConstantDescs.CD_Object)
                      .labelBinding(have).dup().instanceOf(pkg).ifeq(stock)
                      .checkcast(pkg).aload(1).ifnull(nothing)
                      .aload(1).swap().invokeinterface(source, "getVariable", MethodTypeDesc.of(slot, pkg)).areturn()
                      .labelBinding(nothing).pop().aconst_null().areturn()
                      .labelBinding(stock).pop();
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
            }));
        return FastTransform.classFile(loader).transformClass(ClassFile.of().parse(out), ClassTransform.endHandler(cb ->
            cb.withField("pzb$how", ConstantDescs.CD_Object, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC)));
    }

    private static final String PASSES = "(Lzombie/characters/action/ActionContext;Lzombie/characters/action/ActionState;)Z";

    /** CharacterVariableCondition.passes asks {@link #compare} first and hands its result to the game's resolveCompareTo. */
    static byte[] condition(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CONDITION)) return pzbutter.Miss.because("CondFast.condition: !m.thisClass().asInternalName().equals(CONDITION)");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("passes") && x.methodType().equalsString(PASSES))) return pzbutter.Miss.because("CondFast.condition: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"passes\") && x.methodType(");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("resolveCompareTo") && x.methodType().equalsString("(I)Z"))) return pzbutter.Miss.because("CondFast.condition: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"resolveCompareTo\") && x.m");
        ClassDesc self = ClassDesc.ofInternalName(CONDITION), context = ClassDesc.of("zombie.characters.action.ActionContext"),
            animatable = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.IAnimatable"),
            source = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSource");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("passes") && x.methodType().equalsString(PASSES), new CodeTransform() {
                @Override public void atStart(CodeBuilder cb) {
                    var stock = cb.newLabel();
                    cb.aload(0).getfield(self, "lhsValue", ConstantDescs.CD_Object).aload(0).getfield(self, "rhsValue", ConstantDescs.CD_Object)
                      .aload(1).invokevirtual(context, "getOwner", MethodTypeDesc.of(animatable))
                      .invokestatic(ClassDesc.of("pzbutter.CondFast"), "compare",
                          MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_Object, source))
                      .dup().ldc(Integer.valueOf(NONE)).if_icmpeq(stock)
                      .aload(0).swap().invokevirtual(self, "resolveCompareTo", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int)).ireturn()
                      .labelBinding(stock).pop();
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
            }));
    }
}
