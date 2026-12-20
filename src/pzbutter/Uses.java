package pzbutter;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The settings keys a patch holder's advice reaches (feature switches, never enabled or frameLog). On a holder it names
 * that holder's keys; on an outer class it is the default for its holders that carry none. ModCompat forces these off.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Uses {
    String[] value();
}
