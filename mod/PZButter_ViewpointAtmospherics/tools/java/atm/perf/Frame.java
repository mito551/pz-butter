package atm.perf;

/** Rendered-frame counter, advanced by Viewpoint's FrameUniforms.set (render thread). */
public final class Frame {
    private Frame() {}

    public static volatile long no;

    public static void next() { no++; }
}
