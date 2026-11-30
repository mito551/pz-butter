package pr.perf;

/** The two update rates, as pure arithmetic. Both items change the picture: off unless -Dpzbutter.pr.refresh/back=true. */
public final class Rates {
    private Rates() {}

    public static volatile boolean refreshOn = Boolean.getBoolean("pzbutter.pr.refresh");
    public static volatile boolean backOn = Boolean.getBoolean("pzbutter.pr.back");

    /** The refresh interval: at least every second frame. The target still redraws the nearest reflection each frame. */
    public static int refresh(int theirs) { return refreshOn ? Math.max(theirs, 2) : theirs; }

    /** Cube faces drawn per frame: at most one. */
    public static int back(int theirs) { return backOn ? Math.min(theirs, 1) : theirs; }
}
