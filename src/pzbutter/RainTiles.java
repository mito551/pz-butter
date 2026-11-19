package pzbutter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Plan 26 stage 1: the game thread packs each rain or snow particle once, and the render thread
 *  copies it to every cell where it is on screen. Pure math here; the hooks are in Task 2. */
final class RainTiles {
    private RainTiles() {}

    /** One packed particle: x1,y1,x2,y2,x3,y3,x4,y4,r,g,b,a. */
    static final int BYTES = 48;

    /** {nx, ny, startX, startY}, computed the way stock ParticleRectangle.render computes them. */
    static int[] grid(int screenW, int screenH, int w, int h, float offX, float offY) {
        int nx = (int) Math.ceil((float) (screenW / w)) + 2;
        int ny = (int) Math.ceil((float) (screenH / h)) + 2;
        int shiftX = offX >= 0 ? (int) offX % w : w - (int) Math.abs(offX) % w;
        int shiftY = offY >= 0 ? (int) offY % h : h - (int) Math.abs(offY) % h;
        return new int[] {nx, ny, -shiftX, -shiftY};
    }

    /** b when it is big enough, else a heap buffer of max(need, 2 * capacity) with [0, end) copied. */
    static ByteBuffer ensure(ByteBuffer b, int end, int need) {
        if (b.capacity() >= need) { b.position(0); b.limit(b.capacity()); return b; }
        ByteBuffer g = ByteBuffer.allocate(Math.max(need, 2 * b.capacity())).order(b.order() == null ? ByteOrder.nativeOrder() : b.order());
        for (int i = 0; i < end; i++) g.put(i, b.get(i));
        g.position(0);
        g.limit(g.capacity());
        return g;
    }

    /** Writes entry pos at every cell where it is on screen, the first one in place. Returns the new write position. */
    static int expandEntry(ByteBuffer b, int pos, int writePos, int[] grid, int w, int h, int screenW, int screenH,
                           java.util.function.IntConsumer added) {
        float x1 = b.getFloat(pos), y1 = b.getFloat(pos + 4);
        float x2 = b.getFloat(pos + 8), y2 = b.getFloat(pos + 12);
        float x3 = b.getFloat(pos + 16), y3 = b.getFloat(pos + 20);
        float x4 = b.getFloat(pos + 24), y4 = b.getFloat(pos + 28);
        float r = b.getFloat(pos + 32), g = b.getFloat(pos + 36), bl = b.getFloat(pos + 40), a = b.getFloat(pos + 44);
        float minX = Math.min(Math.min(x1, x2), Math.min(x3, x4));
        float maxX = Math.max(Math.max(x1, x2), Math.max(x3, x4));
        float minY = Math.min(Math.min(y1, y2), Math.min(y3, y4));
        float maxY = Math.max(Math.max(y1, y2), Math.max(y3, y4));

        int nx = grid[0], ny = grid[1], startX = grid[2], startY = grid[3];
        boolean first = true;
        for (int iy = -1; iy < ny; iy++) {
            float oy = startY + iy * h;
            if (minY + oy >= screenH || maxY + oy <= 0) continue;
            for (int ix = -1; ix < nx; ix++) {
                float ox = startX + ix * w;
                if (minX + ox >= screenW || maxX + ox <= 0) continue;
                int at;
                if (first) { at = pos; first = false; }
                else { at = writePos; added.accept(at); writePos += BYTES; }
                b.putFloat(at, x1 + ox);      b.putFloat(at + 4, y1 + oy);
                b.putFloat(at + 8, x2 + ox);  b.putFloat(at + 12, y2 + oy);
                b.putFloat(at + 16, x3 + ox); b.putFloat(at + 20, y3 + oy);
                b.putFloat(at + 24, x4 + ox); b.putFloat(at + 28, y4 + oy);
                b.putFloat(at + 32, r);       b.putFloat(at + 36, g);
                b.putFloat(at + 40, bl);      b.putFloat(at + 44, a);
            }
        }
        if (first) b.putFloat(pos + 44, 0f);   // nowhere on screen: draw nothing
        return writePos;
    }
}
