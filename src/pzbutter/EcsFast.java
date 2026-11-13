package pzbutter;

/** ecsLookupFast: ECSComponent.getECSClass(Class) answered from a per-class memo. */
public final class EcsFast {
    private EcsFast() {}

    private static final ClassValue<Class<?>> ROOT = new ClassValue<>() {
        @Override protected Class<?> computeValue(Class<?> c) {
            Class<?> last = null;
            for (Class<?> k = c; k != null && k != zombie.characters.ecs.ECSComponent.class; k = k.getSuperclass()) last = k;   // the game's own loop
            return last == null ? void.class : last;   // ClassValue cannot hold null
        }
    };

    /** The same answer as the game's ECSComponent.getECSClass(Class). */
    public static Class<?> root(Class<?> c) {
        if (c == null) return null;
        Class<?> r = ROOT.get(c);
        return r == void.class ? null : r;
    }
}
