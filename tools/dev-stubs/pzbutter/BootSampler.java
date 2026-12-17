package pzbutter;

/** Lean build: the boot sampler is a developer tool; production still calls these two seams. */
public final class BootSampler {
    private BootSampler() {}
    public static void mark(String name) {}
    public static void start(Thread target) {}
}
