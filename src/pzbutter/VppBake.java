package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.function.Predicate;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.sprite.IsoSprite;

/**
 * P6: an untouched upright prop stays in Viewpoint's chunk mesh. The answer is given before vpp.Posed.claim runs, since
 * the original also registers the prop for its own drawing. A prop the target registers anyway (it was knocked and came
 * back) stays drawn by the target: its PackGather advice excludes everything registered from the mesh.
 */
public final class VppBake {
    public static final AddonGate gate = AddonGate.held(VppGateConfig.CFG, "bake");

    public static boolean bake(boolean isProp, boolean hidden, boolean ride, boolean posed) {
        return isProp && !hidden && !ride && !posed;
    }

    /**
     * vpp.Posed.take registers every unregistered prop on a square, which would undo the baking. It also finds rides and
     * measures furniture, so it is skipped only for a square with a baked prop and no other prop left to register.
     * ponytail: on such a square its ride, furniture and wrong-square checks are skipped too; per-object needs a patch inside take.
     */
    public static <T> boolean skipTake(List<T> objs, Predicate<? super T> bakes, Predicate<? super T> needsTake) {
        boolean any = false;
        for (int i = 0, n = objs.size(); i < n; i++) {
            T o = objs.get(i);
            if (bakes.test(o)) any = true;
            else if (needsTake.test(o)) return false;
        }
        return any;
    }

    // constants, not lambdas capturing the square's list: skipSquare runs for every swept square and must not allocate
    private static final Predicate<Object> BAKES = o -> bakeable((IsoObject) o);
    private static final Predicate<Object> NEEDS_TAKE = o -> {
        IsoObject i = (IsoObject) o;
        return i != null && isProp(i) && !hidden(i) && !registered(i);
    };

    public static boolean bakeable(IsoObject o) {
        if (o == null || !isProp(o)) return false;
        return bake(true, hidden(o), ride(o), o.hasModData() && o.getModData().rawget("vppPose") != null);
    }

    // TODO: Variant rounds (V-014)
    @SuppressWarnings("unchecked")
    public static boolean skipSquare(IsoGridSquare g) {
        return skipTake((List<Object>) objects(g), BAKES, NEEDS_TAKE);
    }

    private static List<?> objects(IsoGridSquare g) {
        try { return (List<?>) (Object) Handles.OBJECTS.invokeExact(g); } catch (Throwable t) { throw new IllegalStateException(t); }
    }

    private static boolean isProp(IsoObject o) {
        try { return (Object) Handles.KIND.invokeExact(o) != null; } catch (Throwable t) { throw new IllegalStateException(t); }
    }

    private static boolean hidden(IsoObject o) {
        try { return (boolean) Handles.HIDDEN.invokeExact(o); } catch (Throwable t) { throw new IllegalStateException(t); }
    }

    private static boolean registered(IsoObject o) {
        try { return (boolean) Handles.REGISTERED.invokeExact(o); } catch (Throwable t) { throw new IllegalStateException(t); }
    }

    private static boolean ride(IsoObject o) {
        try { return (int) Handles.RIDE.invokeExact(o.getSprite()) != 0; } catch (Throwable t) { throw new IllegalStateException(t); }
    }

    /** Resolved on first use in the game. A failure throws on every call, so the gate's five strikes switch P6 off. */
    private static final class Handles {
        static final MethodHandle KIND, HIDDEN, REGISTERED, RIDE, OBJECTS;
        static {
            try {
                // looked up by name: the return type is PZArrayList on some game builds and List on others
                OBJECTS = MethodHandles.lookup().unreflect(IsoGridSquare.class.getMethod("getObjects"))
                    .asType(MethodType.methodType(Object.class, IsoGridSquare.class));
                Class<?> kind = AddonGate.cls("vpp.Props$Kind");
                KIND = find("vpp.Props", "kind", kind, IsoObject.class).asType(MethodType.methodType(Object.class, IsoObject.class));
                HIDDEN = find("vpp.Engine", "hidden", boolean.class, IsoObject.class);
                REGISTERED = find("vpp.Posed", "registered", boolean.class, IsoObject.class);
                RIDE = find("vpp.Rides", "kindOf", int.class, IsoSprite.class);
            } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        private static MethodHandle find(String owner, String name, Class<?> ret, Class<?> arg) throws ReflectiveOperationException {
            Class<?> c = AddonGate.cls(owner);
            return MethodHandles.privateLookupIn(c, MethodHandles.lookup()).findStatic(c, name, MethodType.methodType(ret, arg));
        }
    }

    private VppBake() {}
}
