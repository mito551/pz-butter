import java.nio.ByteBuffer;
/** Interface stub. */
public class Impl {
    /**
     * Tile depth values from an RGBA page (4 bytes per pixel). Pixel (x, y) of the tile is at byte offset (top + y) * stride + (left + x) * 4;
     * alpha is byte +3, blue is byte +2 (unsigned). out[x + y * w] = alpha == 0 ? -1.0f : blue / 255.0f (float division).
     * Returns true when every pixel of the tile has alpha 0. The buffer may be heap or direct; absolute reads only (leave position/limit alone).
     */
    static boolean depthTile(ByteBuffer rgba, int stride, int left, int top, int w, int h, float[] out) {
        throw new UnsupportedOperationException("not implemented");
    }
}
