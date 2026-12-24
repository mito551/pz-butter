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

    /** Changed rows of the texture (y1..y2 inclusive) not yet uploaded, and the texture the full upload last specified. */
    static final class Rows {
        int y1 = Integer.MAX_VALUE, y2 = Integer.MIN_VALUE;
        Object texture;
        int w, h;

        synchronized void add(int from, int to) {
            if (from > to) return;
            y1 = Math.min(y1, from);
            y2 = Math.max(y2, to);
        }

        /** {first row, row count} to sub-upload, or null when the game's full upload has to run. Clears the pending rows. */
        synchronized int[] take(Object tex, int width, int height) {
            int from = Math.max(0, y1), to = Math.min(height - 1, y2);
            y1 = Integer.MAX_VALUE;
            y2 = Integer.MIN_VALUE;
            boolean same = tex == texture && width == w && height == h;
            texture = tex;
            w = width;
            h = height;
            return same && from <= to ? new int[] {from, to - from + 1} : null;
        }
    }

    private static final java.util.Map<Object, Rows> ROWS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static VarHandle CHANGED, Y1, Y2, TEX, W, H, BUF;

    @Guarded("guard")
    public static void init() {
        Class<?> c = zombie.worldMap.WorldMapVisited.class;
        CHANGED = Game.field(c, "changed", boolean.class);
        Y1 = Game.field(c, "changeY1", int.class);
        Y2 = Game.field(c, "changeY2", int.class);
        TEX = Game.field(c, "textureId", zombie.core.textures.TextureID.class);
        W = Game.field(c, "textureW", int.class);
        H = Game.field(c, "textureH", int.class);
        BUF = Game.field(c, "textureBuffer", ByteBuffer.class);
        if (CHANGED != null && Y1 != null && Y2 != null && TEX != null && W != null && H != null && BUF != null) {
            guard.arm();
            WorldExit.join("mapVisitedPartial", ROWS::clear).holds(ROWS::size);
        }
    }

    /** updateTextureData is about to write rows changeY1..changeY2 (texture row = y + 1). */
    @Guarded(value = "guard", check = true)
    public static void record(Object self) {
        if (!(boolean) CHANGED.get(self)) return;
        ROWS.computeIfAbsent(self, k -> new Rows()).add((int) Y1.get(self) + 1, (int) Y2.get(self) + 1);
    }

    /** True: the changed rows were uploaded here and the game's full upload is skipped. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean upload(Object self) {
        Rows r = ROWS.computeIfAbsent(self, k -> new Rows());
        zombie.core.textures.TextureID tex = (zombie.core.textures.TextureID) TEX.get(self);
        int w = (int) W.get(self), h = (int) H.get(self);
        int[] rows = r.take(tex, w, h);
        if (rows == null) return false;
        ByteBuffer data = ((ByteBuffer) BUF.get(self)).duplicate();   // the main thread owns the buffer's position
        data.limit((rows[0] + rows[1]) * w * 4).position(rows[0] * w * 4);
        tex.bind();
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, rows[0], w, rows[1], GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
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
