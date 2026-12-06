package pzbutter;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import zombie.core.textures.TextureID;
import zombie.iso.objects.IsoDeadBody;

/**
 * Diagnostic (moved from the core key viewpointPartsSum, TODO 4.28). Held: OFF unless -Dpzbutter.vp.partsSum=true. Once a minute it prints
 * the seven snapshot calls of Viewpoint's lights part (average and worst ms per frame that ran them) and the corpse cards listed against the
 * ones inside Viewpoint's corpse view, the number VpCardGate's decision needs. Viewpoint 0.1.7 prints its own per-pass times, so the old
 * 12-part table is gone with its hook (Profile.mainParts no longer exists; with it the old report never printed). The window is driven by
 * the first of the seven calls. All calls run on the thread that builds the frame, one after another.
 */
public final class VpLightSplit {
    private VpLightSplit() {}

    /** Slot order = the seven snapshot calls inside FP.captureWorld. */
    static final String[] NAMES = {"lamps", "floor plans", "torches", "headlights", "flames", "blood", "daylight"};
    static final long WINDOW_NANOS = 60_000_000_000L;

    public static final AddonGate gate = AddonGate.held(VpGateConfig.CFG, "partsSum");
    public static LongSupplier clock = System::nanoTime;
    public static Consumer<String> sink = System.out::println;

    private static final long[] sum = new long[NAMES.length], worst = new long[NAMES.length], runs = new long[NAMES.length];
    private static long windowStart, start, frames, added, seen;
    private static boolean open;

    public static void reset() {
        open = false;
        clear();
    }

    private static void clear() {
        java.util.Arrays.fill(sum, 0);
        java.util.Arrays.fill(worst, 0);
        java.util.Arrays.fill(runs, 0);
        frames = added = seen = 0;
    }

    public static void begin(int slot) {
        if (!gate.on) return;
        long now = clock.getAsLong();
        if (slot == 0) {
            if (open && now - windowStart >= WINDOW_NANOS) {
                print(now - windowStart);
                open = false;
            }
            if (!open) {
                clear();
                windowStart = now;
                open = true;
            }
            frames++;
        }
        start = now;
    }

    public static void end(int slot) {
        if (!gate.on || !open) return;
        long took = Math.max(0, clock.getAsLong() - start);
        sum[slot] += took;
        worst[slot] = Math.max(worst[slot], took);
        runs[slot]++;
    }

    /** One chunk's cards: how many the stock list adds, and how many of those pass the corpse view. */
    public static void cards(int listed, int inView) {
        added += listed;
        seen += inView;
    }

    /** Counts BodyCards.into's cards without changing them. Measure with VpCardGate off: it replaces the same method. */
    public static void count(Object self) throws Throwable {
        if (!gate.on || !open) return;
        IsoDeadBody[] bodies = (IsoDeadBody[]) VpCardGate.Members.BODIES.get(self);
        TextureID[] pages = (TextureID[]) VpCardGate.Members.PAGES.get(self);
        int listed = 0, inView = 0;
        for (int i = 0; i < bodies.length; i++) {
            IsoDeadBody b = bodies[i];
            if (pages[i] == null || !b.getDoRender()) continue;
            listed++;
            if ((boolean) VpCardGate.Members.SEES.invokeExact(b.getX(), b.getY(), b.getZ())) inView++;
        }
        cards(listed, inView);
    }

    private static void print(long elapsed) {
        sink.accept(String.format(Locale.ROOT, "[PZ Butter Viewpoint] lights split, %.0f s, %d frames:", elapsed / 1e9, frames));
        for (int i = 0; i < NAMES.length; i++)
            if (runs[i] > 0)
                sink.accept(String.format(Locale.ROOT, "lights %s avg %.2f ms worst %.2f ms", NAMES[i], sum[i] / 1e6 / runs[i], worst[i] / 1e6));
        if (added > 0)
            sink.accept(String.format(Locale.ROOT, "body cards: %.1f added per frame, %.1f of them in the corpse view (%.0f %% off screen)",
                added / (double) frames, seen / (double) frames, 100.0 * (added - seen) / added));
    }
}
