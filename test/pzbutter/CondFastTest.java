package pzbutter;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Random;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableReference;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableType;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSource;

/** actionConditionFast: the cached lookup decision, and the typed compare against the game's print-and-parse of the same value. */
final class CondFastTest {
    static void run() throws Exception {
        decision();
        compareIsStock();
        rewrites();
    }

    private static void decision() {
        Object plain = CondFast.resolve(AnimationVariableReference.fromRawVariableName("bMoving"));
        check(plain instanceof AnimationVariableHandle && plain == AnimationVariableHandle.alloc("bMoving"), "a plain name: the game's handle");
        check(CondFast.resolve(AnimationVariableReference.fromRawVariableName("  ")) == CondFast.STOCK, "blank");
        check(CondFast.resolve(AnimationVariableReference.fromRawVariableName("$other.bMoving")) == CondFast.STOCK, "sub source");
    }

    private static boolean boolValue;
    private static int intValue;
    private static AnimationVariableType type;

    private static void compareIsStock() throws Exception {
        Class<?> lookup = Class.forName("zombie.characters.action.conditions.CharacterVariableCondition$CharacterVariableLookup");
        Constructor<?> make = lookup.getDeclaredConstructor(String.class);
        make.setAccessible(true);
        Object variable = make.newInstance("pzbTestVar");
        ClassLoader l = CondFastTest.class.getClassLoader();
        IAnimationVariableSlot slot = (IAnimationVariableSlot) Proxy.newProxyInstance(l, new Class<?>[] {IAnimationVariableSlot.class}, (p, m, a) -> switch (m.getName()) {
            case "getType" -> type;
            case "getValueBool" -> boolValue;
            case "getValueInt" -> intValue;
            case "getValueString" -> type == AnimationVariableType.Boolean ? String.valueOf(boolValue) : String.valueOf(intValue);
            default -> throw new UnsupportedOperationException(m.getName());
        });
        IAnimationVariableSource owner = (IAnimationVariableSource) Proxy.newProxyInstance(l, new Class<?>[] {IAnimationVariableSource.class},
            (p, m, a) -> m.getName().equals("getVariable") ? slot : null);
        Method parse = Class.forName("zombie.characters.action.conditions.CharacterVariableCondition").getDeclaredMethod("parseValue", String.class, boolean.class);
        parse.setAccessible(true);
        boolean was = ZombieMemo.condGuard.on;
        ZombieMemo.condGuard.on = true;
        try {
            Random r = new Random(2);
            for (int run = 0; run < 4000; run++) {
                type = r.nextBoolean() ? AnimationVariableType.Boolean : AnimationVariableType.Int;
                boolValue = r.nextBoolean();
                intValue = r.nextInt(9) - 4;
                Object constant = type == AnimationVariableType.Boolean ? (Object) r.nextBoolean() : (Object) (r.nextInt(5));
                @SuppressWarnings("unchecked")
                Comparable<Object> parsed = (Comparable<Object>) parse.invoke(null, slot.getValueString(), false);
                int want = Integer.signum(parsed.compareTo(constant));
                check(Integer.signum(CondFast.compare(variable, constant, owner)) == want, "variable left, run " + run);
                check(Integer.signum(CondFast.compare(constant, variable, owner)) == -want, "variable right, run " + run);
            }
            type = AnimationVariableType.Float;
            check(CondFast.compare(variable, 1, owner) == CondFast.NONE, "another slot type");
            type = AnimationVariableType.Int;
            check(CondFast.compare(variable, Boolean.TRUE, owner) == CondFast.NONE, "kinds differ");
            check(CondFast.compare(variable, "1", owner) == CondFast.NONE && CondFast.compare(1, 2, owner) == CondFast.NONE
                && CondFast.compare(variable, variable, owner) == CondFast.NONE, "other shapes");
            check(ZombieMemo.condGuard.on, "no failure on the way");
        } finally { ZombieMemo.condGuard.on = was; }
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] ref = CondFast.reference(FastTest.bytes(CondFast.REFERENCE + ".class"), l);
        check(ref != null && FastTransform.verifyError(ref, l) == null, "reference verifies: " + (ref == null ? "null" : FastTransform.verifyError(ref, l)));
        check(CondFast.reference(ref, l) == null, "reference twice");
        byte[] stock = FastTest.bytes(CondFast.CONDITION + ".class");
        byte[] cond = CondFast.condition(stock, l);
        check(cond != null && FastTransform.verifyError(cond, l) == null, "condition verifies");
        byte[] both = CondFast.condition(ZombieRewrites.condOperand(stock, l), l);
        check(both != null && FastTransform.verifyError(both, l) == null, "with the operand rewrite too");
        check(CondFast.condition(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("CondFastTest: " + what); }
}
