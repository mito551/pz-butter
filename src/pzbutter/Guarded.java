package pzbutter;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Plan 38b D2: the method's whole body runs under a Guard, woven at build time by tools/GuardWeave.java (javac output is
 * edited before the jar and the tests): a throw goes to the guard's {@code fail(t)} and the method returns {@code orElse};
 * with {@code check}, the method first returns {@code orElse} while the guard is off. Same bytecode shape as the
 * hand-written {@code if (!g.on) return x; try { ... } catch (Throwable t) { g.fail(t); return x; }}.
 *
 * value: the Guard field, "field" (this class) or "Class.field" / "Outer.Inner.field" (this class's package first, then pzbutter).
 * orElse: "" (void, or false / 0 / null by return type), a literal (true, false, null, an int), or a static field of this class.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Guarded {
    String value();

    String orElse() default "";

    boolean check() default false;
}
