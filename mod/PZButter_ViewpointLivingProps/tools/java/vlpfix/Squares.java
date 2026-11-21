package vlpfix;

import java.util.List;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoFireplace;
import zombie.iso.sprite.IsoSprite;

/**
 * Native square mask for Viewpoint: Living Props (Plan 13, VLP-2).
 *
 * LoadGridsquare and ReuseGridsquare fire for every streamed square, and the target's two
 * Lua handlers walk every object of each square in Lua to find campfires and fireplaces,
 * which almost no square has. vlpSquareMask(square) answers both questions in one walk:
 * bit 1 = an object's sprite is named camping_01_4/5/6 (Campfire's cleanSquare),
 * bit 2 = an object is an IsoFireplace (Fireplace's trackSquare). 3 on any doubt
 * (not a square, any exception): the Lua side then runs both originals, the unpatched path.
 */
public final class Squares {
    private Squares() {}

    // getObjects() returns PZArrayList on some game builds and a plain List on others; a direct call is bound to one
    // descriptor, so it is resolved by name when the class loads (same helper as cd.perf.Near).
    private static final java.lang.invoke.MethodHandle OBJECTS = objectsHandle();

    private static java.lang.invoke.MethodHandle objectsHandle() {
        try {
            return java.lang.invoke.MethodHandles.lookup().unreflect(IsoGridSquare.class.getMethod("getObjects"))
                .asType(java.lang.invoke.MethodType.methodType(Object.class, IsoGridSquare.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<IsoObject> objectsOf(IsoGridSquare square) {
        try {
            return (List<IsoObject>) (Object) OBJECTS.invokeExact(square);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    static boolean isCampfireSprite(String name) {
        return "camping_01_4".equals(name) || "camping_01_5".equals(name) || "camping_01_6".equals(name);
    }

    @LuaMethod(name = "vlpSquareMask", global = true)
    public static int mask(Object square) {
        try {
            if (!(square instanceof IsoGridSquare)) return 3;
            List<IsoObject> objects = objectsOf((IsoGridSquare) square);
            if (objects == null) return 0;
            int m = 0;
            for (int i = 0, n = objects.size(); i < n; i++) {
                IsoObject o = objects.get(i);
                if (o == null) continue;
                if (o instanceof IsoFireplace) m |= 2;
                IsoSprite s = o.getSprite();
                if (s != null && isCampfireSprite(s.getName())) m |= 1;
            }
            return m;
        } catch (Throwable t) {
            return 3;
        }
    }
}
