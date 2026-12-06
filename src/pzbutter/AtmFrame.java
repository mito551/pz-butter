package pzbutter;

/** Rendered-frame counter, advanced by Viewpoint's FrameUniforms.set (render thread). */
public final class AtmFrame {
    private AtmFrame() {}

    public static volatile long no;

    public static void next() { no++; }
}
