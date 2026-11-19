package pzbutter;

import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;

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

    /** b when it is big enough, else a heap buffer of max(need, 2 * capacity) with [0, end) copied.
     *  Like stock, the buffer only grows: the bound is one quad per packed particle per visible cell, a few hundred
     *  KB at the game's 512 px cell and 1024 particles, so it is not capped. */
    static ByteBuffer ensure(ByteBuffer b, int end, int need) {
        if (b.capacity() >= need) { b.position(0); b.limit(b.capacity()); return b; }
        ByteBuffer g = ByteBuffer.allocate(Math.max(need, 2 * b.capacity())).order(b.order());
        for (int i = 0; i < end; i++) g.put(i, b.get(i));
        g.position(0);
        g.limit(g.capacity());
        return g;
    }

    /** Visible cells are the product of two index intervals, so only those are visited. */
    static int expandEntry(ByteBuffer b, int pos, int writePos, int[] grid, int w, int h, int screenW, int screenH,
                           java.util.function.IntConsumer added) {
        float x1 = b.getFloat(pos), y1 = b.getFloat(pos + 4), x2 = b.getFloat(pos + 8), y2 = b.getFloat(pos + 12);
        float x3 = b.getFloat(pos + 16), y3 = b.getFloat(pos + 20), x4 = b.getFloat(pos + 24), y4 = b.getFloat(pos + 28);
        // Stock culls on the UNROTATED base rectangle (WeatherParticle.isOnScreen reads bounds + oWidth/oHeight), and
        // the packed quad is that rectangle turned about its centre. Rebuild the rectangle from the centre and the two
        // edge lengths: a streak whose one-pixel column is just off screen is then culled exactly where stock culls it,
        // instead of being kept because its angled body reaches into the screen.
        float cx = (x1 + x2 + x3 + x4) / 4f, cy = (y1 + y2 + y3 + y4) / 4f;
        float hw = (float) (0.5 * Math.hypot(x2 - x1, y2 - y1));
        float hh = (float) (0.5 * Math.hypot(x3 - x2, y3 - y2));
        float minX = cx - hw, maxX = cx + hw, minY = cy - hh, maxY = cy + hh;
        int nx = grid[0], ny = grid[1], sx = grid[2], sy = grid[3];
        int ixLo = loIndex(nx, sx, minX, maxX, w, screenW), ixHi = hiIndex(nx, sx, minX, maxX, w, screenW);
        int iyLo = loIndex(ny, sy, minY, maxY, h, screenH), iyHi = hiIndex(ny, sy, minY, maxY, h, screenH);
        if (ixLo > ixHi || iyLo > iyHi) {                          // nothing on screen at all
            b.putFloat(pos + 44, 0f);
            return writePos;
        }
        float[] s = scratch;
        s[8] = b.getFloat(pos + 32); s[9] = b.getFloat(pos + 36);
        s[10] = b.getFloat(pos + 40); s[11] = b.getFloat(pos + 44);
        // the first visible cell in enumeration order is (ixLo, iyLo), written in place at pos
        int ox = sx + ixLo * w;
        s[0] = x1 + ox; s[1] = y1 + (sy + iyLo * h); s[2] = x2 + ox; s[3] = y2 + (sy + iyLo * h);
        s[4] = x3 + ox; s[5] = y3 + (sy + iyLo * h); s[6] = x4 + ox; s[7] = y4 + (sy + iyLo * h);
        put12(b, pos, s);
        for (int iy = iyLo; iy <= iyHi; iy++) {
            int oy = sy + iy * h;
            int first = iy == iyLo ? ixLo + 1 : ixLo;
            for (int ix = first; ix <= ixHi; ix++) {
                int oxx = sx + ix * w;
                s[0] = x1 + oxx; s[1] = y1 + oy; s[2] = x2 + oxx; s[3] = y2 + oy;
                s[4] = x3 + oxx; s[5] = y3 + oy; s[6] = x4 + oxx; s[7] = y4 + oy;
                put12(b, writePos, s);
                added.accept(writePos);
                writePos += BYTES;
            }
        }
        return writePos;
    }

    /** Render thread only: expandEntry is the sole caller, so one scratch array is enough. */
    private static final float[] scratch = new float[12];

    private static void put12(ByteBuffer b, int p, float[] s) {
        b.putFloat(p, s[0]); b.putFloat(p + 4, s[1]); b.putFloat(p + 8, s[2]); b.putFloat(p + 12, s[3]);
        b.putFloat(p + 16, s[4]); b.putFloat(p + 20, s[5]); b.putFloat(p + 24, s[6]); b.putFloat(p + 28, s[7]);
        b.putFloat(p + 32, s[8]); b.putFloat(p + 36, s[9]); b.putFloat(p + 40, s[10]); b.putFloat(p + 44, s[11]);
    }

    /** Visible cells: each axis' visible indices are contiguous, so scan up for the low end and down for the high end. */
    private static int loIndex(int n, int start, float min, float max, int step, int screen) {
        for (int i = -1; i < n; i++) if (vis(min, max, start + i * step, screen)) return i;
        return n;
    }

    private static int hiIndex(int n, int start, float min, float max, int step, int screen) {
        for (int i = n - 1; i >= -1; i--) if (vis(min, max, start + i * step, screen)) return i;
        return -2;
    }

    private static boolean vis(float min, float max, int o, int screen) {
        return min + o < screen && max + o > 0;
    }


    // ---------------------------------------------------------------- hooks (Task 2)

    static final Guard guard = new Guard("rainTiles");

    /** The cell grid one packing produced, for one drawer; armed until that drawer has drawn once. */
    static final class Cells {
        volatile boolean armed;
        int nx, ny, startX, startY, w, h, screenW, screenH;
    }

    static final ConcurrentHashMap<Object, Cells> cells = new ConcurrentHashMap<>();

    static VarHandle rectId, rectParticles, alpha, fxInstance, fxDebugBounds, drawerBuffer, drawerLists;
    static long frames, copies;

    static void arm(Object drawer, int[] grid, int w, int h, int screenW, int screenH) {
        Cells c = cells.computeIfAbsent(drawer, k -> new Cells());
        c.nx = grid[0]; c.ny = grid[1]; c.startX = grid[2]; c.startY = grid[3];
        c.w = w; c.h = h; c.screenW = screenW; c.screenH = screenH;
        c.armed = true;
    }

    private static long lastLineNs;

    /** Game thread: a new frame for this drawer starts; an unused grid is dropped. */
    static void startFrame(Object drawer) {
        disarm(drawer);
        long now = System.nanoTime();
        if (lastLineNs == 0) { lastLineNs = now; return; }
        if (now - lastLineNs < 60_000_000_000L) return;
        lastLineNs = now;
        if (frames > 0) { Log.say(status()); frames = 0; copies = 0; }
    }

    static void disarm(Object drawer) {
        Cells c = cells.get(drawer);
        if (c != null) c.armed = false;
    }

    /** The drawer's grid and clears its armed flag; null when nothing was packed for it. */
    static Cells take(Object drawer) {
        Cells c = cells.get(drawer);
        if (c == null || !c.armed) return null;
        c.armed = false;
        return c;
    }

    static void init() {
        guard.on = guard.arm();
        if (!guard.on) return;
        if (!Main.classPresent("zombie.iso.weather.fx.ParticleRectangle") || !Main.classPresent("zombie.iso.weather.fx.WeatherParticleDrawer")) {
            guard.on = false;
            Log.say("rainTiles off: the particle classes are not there");
            return;
        }
        rectId = Game.field(zombie.iso.weather.fx.ParticleRectangle.class, "id", int.class);
        rectParticles = Game.field(zombie.iso.weather.fx.ParticleRectangle.class, "particles", zombie.iso.weather.fx.WeatherParticle[].class);
        alpha = Game.field(zombie.iso.weather.fx.WeatherParticle.class, "renderAlpha", float.class);
        fxInstance = Game.staticField(zombie.iso.weather.fx.IsoWeatherFX.class, "instance", zombie.iso.weather.fx.IsoWeatherFX.class);
        fxDebugBounds = Game.staticField(zombie.iso.weather.fx.IsoWeatherFX.class, "debugBounds", boolean.class);
        drawerBuffer = Game.field(zombie.iso.weather.fx.WeatherParticleDrawer.class, "particleBuffer", ByteBuffer.class);
        drawerLists = Game.field(zombie.iso.weather.fx.WeatherParticleDrawer.class, "particlesByTexture", gnu.trove.list.array.TIntArrayList[].class);
        for (var h : new VarHandle[] {rectId, rectParticles, alpha, fxInstance, fxDebugBounds, drawerBuffer, drawerLists})
            if (h == null) { guard.on = false; Log.say("rainTiles off: a game member was not found"); return; }
    }

    /** Game thread: pack the particles at origin and remember the grid; true skips stock's cell loop. */
    static boolean pack(zombie.iso.weather.fx.ParticleRectangle rect) {
        if (!zombie.core.PerformanceSettings.fboRenderChunk) return false;
        if ((boolean) fxDebugBounds.get()) return false;
        if (fxInstance.get() == null) return false;
        int id = (int) rectId.get(rect);
        if (id != zombie.iso.weather.fx.IsoWeatherFX.rainId && id != zombie.iso.weather.fx.IsoWeatherFX.snowId) return false;
        var fs = zombie.iso.IsoCamera.frameState;
        int[] g = grid(fs.offscreenWidth, fs.offscreenHeight, rect.getWidth(), rect.getHeight(), fs.offX, fs.offY);
        zombie.core.SpriteRenderer.instance.StartShader(0, fs.playerIndex);
        int packed = 0;
        for (zombie.iso.weather.fx.WeatherParticle p : (zombie.iso.weather.fx.WeatherParticle[]) rectParticles.get(rect))
            if ((float) alpha.get(p) > 0f) { p.render(0f, 0f); packed++; }
        // nothing to expand: leave the frame to stock, whose cell loop draws nothing when every alpha is zero, rather
        // than arming a grid whose buffer holds no template
        if (packed == 0) return false;
        arm(((zombie.iso.weather.fx.IsoWeatherFX) fxInstance.get()).getDrawer(id), g, rect.getWidth(), rect.getHeight(), fs.offscreenWidth, fs.offscreenHeight);
        return true;
    }

    /** Render thread: expand the packed template into every cell where each particle is on screen. */
    static void draw(Object drawer) {
        Cells c = take(drawer);
        if (c == null) return;
        ByteBuffer b = (ByteBuffer) drawerBuffer.get(drawer);
        int end = b.limit();
        if (end == 0) return;
        int[] g = {c.nx, c.ny, c.startX, c.startY};
        b.limit(b.capacity());
        int write = end;
        for (gnu.trove.list.array.TIntArrayList list : (gnu.trove.list.array.TIntArrayList[]) drawerLists.get(drawer)) {
            int n = list.size();
            for (int j = 0; j < n; j++) {
                b = ensure(b, write, write + (c.nx + 1) * (c.ny + 1) * BYTES);
                write = expandEntry(b, list.get(j), write, g, c.w, c.h, c.screenW, c.screenH, list::add);
            }
        }
        b.position(0);
        b.limit(write);
        if (b != drawerBuffer.get(drawer)) drawerBuffer.set(drawer, b);
        frames++;
        copies += (write - end) / BYTES;
    }

    static String status() { return String.format(java.util.Locale.ROOT, "rainTiles: %d draws, %d copies made on the render thread", frames, copies); }
}
