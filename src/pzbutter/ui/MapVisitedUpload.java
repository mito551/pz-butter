package pzbutter;

import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import org.lwjgl.opengl.GL11;

/**
 * mapVisitedPartial (audit R-06): when the player uncovers a new part of the map, WorldMapVisited re-specifies the whole visited
 * texture (glTexImage2D). With the key on, once that texture exists only the changed rows are uploaded (glTexSubImage2D). The texel
 * data is the same buffer. The rows are collected where the game writes them (updateTextureData, main thread: MapPatches.Visited calls record) and taken where it
 * uploads them (updateVisitedTexture, render thread); a new texture or size, or no recorded rows, runs the game's own upload.
 */
@On(Threads.Kind.ANY)
public final class MapVisitedUpload {
    private MapVisitedUpload() {}

    public static final Guard guard = new Guard("mapVisitedPartial");
    private static final LongAdder WORK = Work.counter("mapVisitedPartial");

    /** Changed rect of the texture (x1..x2, y1..y2 inclusive) not yet uploaded, and the texture the full upload last specified. */
    static final class Rows {
        int x1 = Integer.MAX_VALUE, x2 = Integer.MIN_VALUE;
        int y1 = Integer.MAX_VALUE, y2 = Integer.MIN_VALUE;
        Object texture;
        int w, h;

        synchronized void add(int from, int to) {
            if (from > to) return;
            x1 = 0; x2 = Integer.MAX_VALUE;
            y1 = Math.min(y1, from);
            y2 = Math.max(y2, to);
        }

        synchronized void addRect(int rx1, int rx2, int ry1, int ry2) {
            if (ry1 > ry2 || rx1 > rx2) return;
            x1 = Math.min(x1, rx1);
            x2 = Math.max(x2, rx2);
            y1 = Math.min(y1, ry1);
            y2 = Math.max(y2, ry2);
        }

        /** {first row, row count} to sub-upload, or null when the game's full upload has to run. Clears the pending rows. */
        synchronized int[] take(Object tex, int width, int height) {
            int from = Math.max(0, y1), to = Math.min(height - 1, y2);
            x1 = Integer.MAX_VALUE; x2 = Integer.MIN_VALUE;
            y1 = Integer.MAX_VALUE; y2 = Integer.MIN_VALUE;
            boolean same = tex == texture && width == w && height == h;
            texture = tex;
            w = width;
            h = height;
            return same && from <= to ? new int[] {from, to - from + 1} : null;
        }

        /** Writes {x, y, rw, rh} into out[0..3] without allocating, returning true if a sub-rect upload applies. */
        synchronized boolean takeRect(Object tex, int width, int height, int[] out) {
            int fy = Math.max(0, y1), ty = Math.min(height - 1, y2);
            int fx = Math.max(0, x1), tx = Math.min(width - 1, x2);
            x1 = Integer.MAX_VALUE; x2 = Integer.MIN_VALUE;
            y1 = Integer.MAX_VALUE; y2 = Integer.MIN_VALUE;
            boolean same = tex == texture && width == w && height == h;
            texture = tex;
            w = width;
            h = height;
            if (!same || fy > ty || fx > tx) return false;
            out[0] = fx; out[1] = fy; out[2] = tx - fx + 1; out[3] = ty - fy + 1;
            return true;
        }
    }

    private static final java.util.Map<Object, Rows> ROWS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static volatile Object lastObj;
    private static volatile Rows lastRows;
    private static final int[] RECT_OUT = new int[4];   // render thread only

    private static final class H {
        static final Class<?> C = zombie.worldMap.WorldMapVisited.class;
        static final VarHandle CHANGED = Game.field(C, "changed", boolean.class);
        static final VarHandle X1 = Game.field(C, "changeX1", int.class);
        static final VarHandle X2 = Game.field(C, "changeX2", int.class);
        static final VarHandle Y1 = Game.field(C, "changeY1", int.class);
        static final VarHandle Y2 = Game.field(C, "changeY2", int.class);
        static final VarHandle TEX = Game.field(C, "textureId", zombie.core.textures.TextureID.class);
        static final VarHandle W = Game.field(C, "textureW", int.class);
        static final VarHandle H_FIELD = Game.field(C, "textureH", int.class);
        static final VarHandle BUF = Game.field(C, "textureBuffer", ByteBuffer.class);
    }

    @Guarded("guard")
    public static void init() {
        if (H.CHANGED != null && H.X1 != null && H.X2 != null && H.Y1 != null && H.Y2 != null && H.TEX != null && H.W != null && H.H_FIELD != null && H.BUF != null) {
            guard.arm();
            WorldExit.join("mapVisitedPartial", () -> { ROWS.clear(); lastObj = null; lastRows = null; }).holds(ROWS::size);
        }
    }

    private static Rows rowsFor(Object self) {
        if (self == lastObj) {
            Rows r = lastRows;
            if (r != null) return r;
        }
        Rows r = ROWS.computeIfAbsent(self, k -> new Rows());
        lastObj = self;
        lastRows = r;
        return r;
    }

    /** updateTextureData is about to write rect (changeX1..changeX2, changeY1..changeY2) (padded by +1). */
    @Guarded(value = "guard", check = true)
    public static void record(Object self) {
        if (!(boolean) H.CHANGED.get(self)) return;
        rowsFor(self).addRect((int) H.X1.get(self) + 1, (int) H.X2.get(self) + 1, (int) H.Y1.get(self) + 1, (int) H.Y2.get(self) + 1);
    }

    /** True: only the changed sub-rectangle was uploaded here and the game's full upload is skipped. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean upload(Object self) {
        Rows r = rowsFor(self);
        zombie.core.textures.TextureID tex = (zombie.core.textures.TextureID) H.TEX.get(self);
        int w = (int) H.W.get(self), h = (int) H.H_FIELD.get(self);
        int[] rect = RECT_OUT;
        if (!r.takeRect(tex, w, h, rect)) return false;
        int rx = rect[0], ry = rect[1], rw = rect[2], rh = rect[3];
        ByteBuffer data = ((ByteBuffer) H.BUF.get(self)).duplicate();   // main thread owns position
        tex.bind();
        if (rx == 0 && rw == w) {
            data.limit((ry + rh) * w * 4).position(ry * w * 4);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, ry, w, rh, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        } else {
            data.limit(((ry + rh - 1) * w + rx + rw) * 4).position((ry * w + rx) * 4);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, w);
            try {
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, rx, ry, rw, rh, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
            } finally {
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            }
        }
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.worldMap.WorldMapVisited", methodName = "updateVisitedTexture", strictMatch = true)
    @Uses({"mapVisitedPartial"})
    public static class Upload {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return MapVisitedUpload.upload(self); }
    }
}
