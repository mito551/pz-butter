package pzbutter;

/**
 * Project Reflections V2's two update rates, as pure arithmetic (was PZButter_ProjectReflections). Both change the picture, so
 * both keys default off: modProjectReflectionsRefresh and modProjectReflectionsBack, each turned on with +key in overrides
 * (Owner's call, see todo/decisions.txt).
 */
public final class PrRates {
    private PrRates() {}

    public static volatile boolean refreshOn, backOn;

    /** The refresh interval: at least every second frame. The target still redraws the nearest reflection each frame. */
    public static int refresh(int theirs) {
        try { return refreshOn ? Math.max(theirs, 2) : theirs; }
        catch (Throwable t) { return theirs; }
    }

    /** Cube faces drawn per frame: at most one. */
    public static int back(int theirs) {
        try { return backOn ? Math.min(theirs, 1) : theirs; }
        catch (Throwable t) { return theirs; }
    }
}
