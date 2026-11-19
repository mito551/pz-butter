package pzbutter;

import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
        for (zombie.iso.weather.fx.WeatherParticle p : (zombie.iso.weather.fx.WeatherParticle[]) rectParticles.get(rect))
            if ((float) alpha.get(p) > 0f) p.render(0f, 0f);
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
