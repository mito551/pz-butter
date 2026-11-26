package vh.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.concurrent.ConcurrentHashMap;

/**
 * P2: `wt.immersive.Access.field(o, name)` through a cached getter instead of `Field.get`.
 * Same lookup as the original (`o` itself when it is a Class, else its class; `getDeclaredField` up the superclasses;
 * a static field ignores `o`). Anything the original would throw on is left to the original (`MISS`).
 */
public final class FieldCache {
    public static final Gate gate = new Gate("fieldCache");
    public static final Check check = new Check(gate, 5000);
    /** "No answer from us: run the original." */
    public static final Object MISS = new Object();
    /** Slow-path lookups so far (a hit is cached, a miss is not). */
    public static volatile int lookups;

    private record Getter(MethodHandle h, boolean isStatic) {}

    private static final ClassValue<ConcurrentHashMap<String, Getter>> CACHE = new ClassValue<>() {
        @Override protected ConcurrentHashMap<String, Getter> computeValue(Class<?> c) { return new ConcurrentHashMap<>(); }
    };

    private static final MethodType OBJECT_OBJECT = MethodType.methodType(Object.class, Object.class);

    private FieldCache() {}

    public static Object read(Object o, String name) throws Throwable {
        if (o == null || name == null) return MISS;
        boolean isClass = o instanceof Class;
        Class<?> owner = isClass ? (Class<?>) o : o.getClass();
        ConcurrentHashMap<String, Getter> m = CACHE.get(owner);
        Getter g = m.get(name);
        if (g == null) {
            g = lookup(owner, name);
            if (g == null) return MISS;
            m.putIfAbsent(name, g);
        }
        if (isClass && !g.isStatic) return MISS;
        return g.h.invokeExact(isClass ? null : o);
    }

    private static Getter lookup(Class<?> owner, String name) {
        lookups++;
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            Field f;
            try { f = c.getDeclaredField(name); } catch (NoSuchFieldException e) { continue; }
            try {
                MethodHandle h = MethodHandles.privateLookupIn(c, MethodHandles.lookup()).unreflectGetter(f);
                boolean st = Modifier.isStatic(f.getModifiers());
                if (st) h = MethodHandles.dropArguments(h, 0, Object.class);
                return new Getter(h.asType(OBJECT_OBJECT), st);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;   // not open to us (a JDK class): the original decides
            }
        }
        return null;
    }
}
