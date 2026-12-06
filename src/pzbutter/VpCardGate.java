package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import zombie.core.textures.TextureID;
import zombie.iso.objects.IsoDeadBody;

/**
 * V3 / P6. BodyCards.into adds one card per body of every candidate chunk each frame with no view test; the models of the same bodies go through
 * CorpseView.sees. Here the card loop asks CorpseView.sees too and leaves out a body that fails it. Held: OFF unless the JVM property
 * pzbutter.vp.vpCards=true, until the card counter of VpLightSplit (-Dpzbutter.vp.partsSum=true, with this off) shows how many cards are off screen (plan V3) and the picture
 * is checked (no card pop-in at the screen edge; the same cards go in the same order, so the SceneData sort is unchanged).
 * Order checked (0.1.7): ChunkCache.update calls Corpses.begin (which sets the CorpseView camera) before DrawList.start, and DrawList.finish (which runs into) comes later in the frame.
 * Measuring: VpLightSplit counts cards only while this is off.
 */
public final class VpCardGate {
    private VpCardGate() {}

    public static final AddonGate gate = AddonGate.held(VpGateConfig.CFG, "vpCards");

    public static boolean enabled() { return gate.on; }

    /** The loop of BodyCards.into with the view test added; card(i) for each body that gets a card. */
    public static void run(int n, IntPredicate eligible, IntPredicate inView, IntConsumer card) {
        for (int i = 0; i < n; i++) if (eligible.test(i) && inView.test(i)) card.accept(i);
    }

    /** The members of the game and of Viewpoint this needs, resolved once when the class loads. */
    static final class Members {
        static final VarHandle BODIES, PAGES, CARDS;
        static final MethodHandle SEES, SHARE, ADD_CARD;
        static {
            try {
                Class<?> bc = AddonGate.cls("viewpoint.world.BodyCards");
                BODIES = AddonGate.field(bc, "bodies", IsoDeadBody[].class);
                PAGES = AddonGate.field(bc, "pages", TextureID[].class);
                CARDS = AddonGate.field(bc, "cards", float[].class);
                Class<?> cv = AddonGate.cls("viewpoint.models.CorpseView");
                Class<?> corpses = AddonGate.cls("viewpoint.models.Corpses");
                Class<?> scene = AddonGate.cls("viewpoint.render.SceneData");
                SEES = MethodHandles.privateLookupIn(cv, MethodHandles.lookup())
                    .findStatic(cv, "sees", MethodType.methodType(boolean.class, float.class, float.class, float.class));
                SHARE = MethodHandles.publicLookup().findStatic(corpses, "share", MethodType.methodType(float.class, IsoDeadBody.class));
                ADD_CARD = MethodHandles.publicLookup().findVirtual(scene, "addCard",
                    MethodType.methodType(void.class, int.class, float[].class, int.class, TextureID.class, float.class))
                    .asType(MethodType.methodType(void.class, Object.class, int.class, float[].class, int.class, TextureID.class, float.class));
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    /** True when the original into() must be skipped (this class did the work). */
    public static boolean into(Object self, Object scene, int mesh) throws Throwable {
        if (!gate.on) return false;
        IsoDeadBody[] bodies = (IsoDeadBody[]) Members.BODIES.get(self);
        TextureID[] pages = (TextureID[]) Members.PAGES.get(self);
        float[] cards = (float[]) Members.CARDS.get(self);
        int added = 0;
        try {
            for (int i = 0; i < bodies.length; i++) {
                if (pages[i] == null) continue;
                IsoDeadBody b = bodies[i];
                if (!b.getDoRender()) continue;
                if (!(boolean) Members.SEES.invokeExact(b.getX(), b.getY(), b.getZ())) continue;
                Members.ADD_CARD.invokeExact(scene, mesh, cards, i * 28, pages[i], (float) Members.SHARE.invokeExact(b));
                added++;
            }
        } catch (Throwable t) {
            gate.fail(t);
            if (added > 0) return true;   // the original would add the same cards again
            throw t;
        }
        return true;
    }
}
