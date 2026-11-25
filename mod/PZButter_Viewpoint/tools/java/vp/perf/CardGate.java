package vp.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

/**
 * V3 / P6. BodyCards.into adds one card per body of every candidate chunk each frame with no view test; the models of the same bodies go through
 * CorpseView.sees. Here the card loop asks CorpseView.sees too and leaves out a body that fails it. Held: OFF unless the JVM property
 * pzbutter.vpCards=true, until the counter of the viewpointPartsSum key shows how many cards are off screen (plan V3, TODO 4.38) and the picture
 * is checked (no card pop-in at the screen edge; the sort order of SceneData is unchanged because the same cards go in the same order).
 */
public final class CardGate {
    private CardGate() {}

    static final Gate gate = new Gate("vpCards");
    static { if (!Boolean.getBoolean("pzbutter.vpCards")) gate.on = false; }

    public static boolean enabled() { return gate.on; }

    private static VarHandle bodiesH, pagesH, cardsH;
    private static MethodHandle sees, share, addCard;
    private static boolean resolved;

    /** The loop of BodyCards.into with the view test added; card(i) for each body that gets a card. */
    public static void run(int n, IntPredicate eligible, IntPredicate inView, IntConsumer card) {
        for (int i = 0; i < n; i++) if (eligible.test(i) && inView.test(i)) card.accept(i);
    }

    /** True when the original into() must be skipped (this class did the work). */
    public static boolean into(Object self, Object scene, int mesh) throws Throwable {
        if (!gate.on) return false;
        if (!resolved) resolve(self.getClass(), scene.getClass());
        Object[] bodies = (Object[]) bodiesH.get(self);
        Object[] pages = (Object[]) pagesH.get(self);
        float[] cards = (float[]) cardsH.get(self);
        Class<?> body = bodies.getClass().getComponentType();
        MethodHandle getDoRender = MethodHandles.publicLookup().findVirtual(body, "getDoRender", MethodType.methodType(boolean.class));
        MethodHandle getX = MethodHandles.publicLookup().findVirtual(body, "getX", MethodType.methodType(float.class));
        MethodHandle getY = MethodHandles.publicLookup().findVirtual(body, "getY", MethodType.methodType(float.class));
        MethodHandle getZ = MethodHandles.publicLookup().findVirtual(body, "getZ", MethodType.methodType(float.class));
        run(bodies.length,
            i -> { try { return pages[i] != null && (boolean) getDoRender.invoke(bodies[i]); } catch (Throwable t) { throw new RuntimeException(t); } },
            i -> { try { return (boolean) sees.invokeExact((float) getX.invoke(bodies[i]), (float) getY.invoke(bodies[i]), (float) getZ.invoke(bodies[i])); } catch (Throwable t) { throw new RuntimeException(t); } },
            i -> { try { addCard.invoke(scene, mesh, cards, i * 28, pages[i], (float) share.invoke(bodies[i])); } catch (Throwable t) { throw new RuntimeException(t); } });
        return true;
    }

    private static void resolve(Class<?> bodyCards, Class<?> sceneData) throws ReflectiveOperationException {
        bodiesH = Gate.field(bodyCards, "bodies", Gate.cls("zombie.iso.objects.IsoDeadBody").arrayType());
        pagesH = Gate.field(bodyCards, "pages", Gate.cls("zombie.core.textures.TextureID").arrayType());
        cardsH = Gate.field(bodyCards, "cards", float[].class);
        Class<?> cv = Gate.cls("viewpoint.models.CorpseView");
        Class<?> corpses = Gate.cls("viewpoint.models.Corpses");
        var lk = MethodHandles.privateLookupIn(cv, MethodHandles.lookup());
        sees = lk.findStatic(cv, "sees", MethodType.methodType(boolean.class, float.class, float.class, float.class));
        share = MethodHandles.publicLookup().findStatic(corpses, "share", MethodType.methodType(float.class, Gate.cls("zombie.iso.objects.IsoDeadBody")));
        addCard = MethodHandles.publicLookup().findVirtual(sceneData, "addCard",
            MethodType.methodType(void.class, int.class, float[].class, int.class, Gate.cls("zombie.core.textures.TextureID"), float.class));
        resolved = true;
    }
}
