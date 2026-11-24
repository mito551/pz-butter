/** Interface stub. */
public class Impl {
    /**
     * Mip level scaler, plain average. src is sw x sh RGBA (4 bytes per pixel, index (x + y * sw) * 4), dst is dw x dh (dw = max(1, sw >> 1), dh = max(1, sh >> 1)).
     * For each dst pixel (x, y): res = the 4 bytes (unsigned) of the src pixel at (2x, 2y) with coordinates clamped to [0, sw-1] x [0, sh-1];
     * cnt = 1; then each of (2x+1, 2y), (2x, 2y+1), (2x+1, 2y+1) that lies inside the image (no clamping) adds its 4 bytes to res and cnt++;
     * every res channel is divided by cnt (int division) and stored as a byte.
     */
    static void scaleAverage(byte[] src, int sw, int sh, byte[] dst, int dw, int dh) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Mip level scaler for levels 0-1 (transparent texels do not count). Same geometry. For dst pixel (x, y): p0 = src(2x, 2y) clamped;
     * if (preserve || p0.alpha > 0) { res = p0; cnt = 1 } else { res = 0,0,0,0; cnt = 0 };
     * each of (2x+1, 2y), (2x, 2y+1), (2x+1, 2y+1) that lies inside the image and has alpha > 0 adds its 4 bytes and cnt++;
     * if cnt > 0 every channel is divided by cnt (int division); the 4 channels are stored as bytes (zeros when cnt == 0).
     */
    static void scaleMaxAlpha(byte[] src, int sw, int sh, byte[] dst, int dw, int dh, boolean preserve) {
        throw new UnsupportedOperationException("not implemented");
    }
}
