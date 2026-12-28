package pzbutter;

import zombie.core.Styles.Style;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;

/**
 * A kept copy of one UI element's TextureDraw range (Plan 3c). record copies the range out of a render state, replay
 * writes it back into a state's own pooled slots, sameAs compares a kept range with a live one. The slice owns its
 * entries; nothing here touches global GL state (the caller brackets record and replay with GLState.startFrame).
 */
final class UiSlice {
    TextureDraw[] entries = new TextureDraw[0];
    Style[] styles = new Style[0];
    int n;
    int stencilIn, stencilOut;   // for the GL cache (Task 4); unused here

    private UiSlice() { }

    static boolean replayable(TextureDraw.Type t) {
        if (t == null) return false;
        switch (t) {
            case glDraw: case glStencilFunc: case glStencilOp: case glStencilMask: case glColorMask:
            case glAlphaFunc: case glBlendFunc: case glBlendFuncSeparate: case glEnable: case glDisable:
                return true;
            default:
                return false;
        }
    }

    static UiSlice record(GenericSpriteRenderState s, int from, int to, UiSlice reuse) {
        final TextureDraw[] src = s.sprite;
        int i = to;
        while (--i >= from) {   // validate tail-first; nothing is written until all pass
            TextureDraw d = src[i];
            if (d == null || !replayable(d.type) || d.drawer != null || d.future != null || d.probe != null
                    || d.imDrawData != null) return null;
            if (d.tex != null && !d.tex.isReady()) return null;
        }
        final int n = to - from;
        UiSlice sl = reuse != null ? reuse : new UiSlice();
        if (sl.entries.length < n) {
            TextureDraw[] e = java.util.Arrays.copyOf(sl.entries, n);
            for (int k = sl.entries.length; k < n; k++) e[k] = new TextureDraw();
            sl.entries = e;
        }
        if (sl.styles.length < n) sl.styles = new Style[n];
        final TextureDraw[] dst = sl.entries;
        final Style[] st = sl.styles;
        System.arraycopy(s.style, from, st, 0, n);
        int k = n;
        while (--k >= 0) copy(src[from + k], dst[k]);
        sl.n = n;
        return sl;
    }

    static void replay(UiSlice sl, GenericSpriteRenderState s) {
        final int n = sl.n;
        for (int k = 0; k < n; k++) { s.CheckSpriteSlots(); s.numSprites++; }
        final int base = s.numSprites - n;
        final TextureDraw[] dst = s.sprite;
        final TextureDraw[] src = sl.entries;
        System.arraycopy(sl.styles, 0, s.style, base, n);
        int k = n;
        while (--k >= 0) copy(src[k], dst[base + k]);
    }

    /** Same range, every field exact. */
    static boolean sameAs(UiSlice a, GenericSpriteRenderState s, int from, int to) {
        int n = a.n;
        if (n != to - from) return false;
        Style[] as = a.styles, ss = s.style;
        TextureDraw[] ae = a.entries, se = s.sprite;
        for (int i = 0; i < n; i++) {
            if (as[i] != ss[from + i] || !sameEntry(ae[i], se[from + i], true)) return false;
        }
        return true;
    }

    /** Positions to compare with a kept range's moved by (dx, dy): within this, in screen px. A whole pixel, because text is drawn at rounded places. */
    static final float MOVE_TOL = 1f;
    /** Dragged windows whose picture moved along as it was, and those refused for a position alone (run row R-420). */
    private static final java.util.concurrent.atomic.LongAdder SAME = Work.counter("uiMoveSame"), OFF_PLACE = Work.counter("uiMoveOffPlace");

    /** The live range equals the kept one translated by (dx, dy): draw quads' positions within MOVE_TOL, every other field exact. */
    static boolean sameShifted(UiSlice a, GenericSpriteRenderState s, int from, int to, double dx, double dy) {
        int n = a.n;
        if (n != to - from) return false;
        Style[] as = a.styles, ss = s.style;
        TextureDraw[] ae = a.entries, se = s.sprite;
        boolean inPlace = true;
        for (int i = 0; i < n; i++) {
            if (as[i] != ss[from + i]) return false;
            TextureDraw x = ae[i], y = se[from + i];
            if (x.type != TextureDraw.Type.glDraw) { if (!sameEntry(x, y, true)) return false; }
            else if (!sameEntry(x, y, false)) return false;
            else if (inPlace && !near(x, y, dx, dy)) inPlace = false;
        }
        (inPlace ? SAME : OFF_PLACE).increment();
        return inPlace;
    }

    private static boolean near(TextureDraw x, TextureDraw y, double dx, double dy) {
        return Math.abs(y.x0 - (x.x0 + dx)) <= MOVE_TOL && Math.abs(y.x1 - (x.x1 + dx)) <= MOVE_TOL
            && Math.abs(y.x2 - (x.x2 + dx)) <= MOVE_TOL && Math.abs(y.x3 - (x.x3 + dx)) <= MOVE_TOL
            && Math.abs(y.y0 - (x.y0 + dy)) <= MOVE_TOL && Math.abs(y.y1 - (x.y1 + dy)) <= MOVE_TOL
            && Math.abs(y.y2 - (x.y2 + dy)) <= MOVE_TOL && Math.abs(y.y3 - (x.y3 + dy)) <= MOVE_TOL;
    }

    /** Moves every draw quad of a kept range by (dx, dy), in place. */
    static void translate(UiSlice sl, double dx, double dy) {
        float fx = (float) dx, fy = (float) dy;
        for (int i = 0; i < sl.n; i++) {
            TextureDraw d = sl.entries[i];
            if (d.type != TextureDraw.Type.glDraw) continue;
            d.x0 += fx; d.x1 += fx; d.x2 += fx; d.x3 += fx;
            d.y0 += fy; d.y1 += fy; d.y2 += fy; d.y3 += fy;
        }
    }

    /** Verifies TextureDraw's contiguous 4-byte primitive spans at clinit so sameEntry() can compare 64-bit longs with zero vmovd. */
    private static final class Layout {
        static final sun.misc.Unsafe U;
        static final long OFF1, OFF_POS, OFF2;
        static final boolean OK;
        static {
            sun.misc.Unsafe u = null;
            long o1 = -1, op = -1, o2 = -1;
            boolean ok = false;
            try {
                var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                u = (sun.misc.Unsafe) f.get(null);
                String[] g1 = {"a", "b", "f1", "c", "d", "col0", "col1", "col2", "col3"};
                String[] gp = {"x0", "x1", "x2", "x3", "y0", "y1", "y2", "y3"};
                String[] g2 = {
                    "u0", "u1", "u2", "u3", "v0", "v1", "v2", "v3", "z", "chunkDepth",
                    "tex1U0", "tex1U1", "tex1U2", "tex1U3", "tex1V0", "tex1V1", "tex1V2", "tex1V3",
                    "tex1Col0", "tex1Col1", "tex1Col2", "tex1Col3",
                    "tex2U0", "tex2U1", "tex2U2", "tex2U3", "tex2V0", "tex2V1", "tex2V2", "tex2V3"
                };
                o1 = contiguous(u, g1);
                op = contiguous(u, gp);
                o2 = contiguous(u, g2);
                ok = o1 >= 0 && op >= 0 && o2 >= 0;
            } catch (Throwable ignored) {}
            U = u; OFF1 = o1; OFF_POS = op; OFF2 = o2; OK = ok;
        }
        private static long contiguous(sun.misc.Unsafe u, String[] names) throws NoSuchFieldException {
            long base = u.objectFieldOffset(TextureDraw.class.getDeclaredField(names[0]));
            for (int i = 1; i < names.length; i++) {
                if (u.objectFieldOffset(TextureDraw.class.getDeclaredField(names[i])) != base + (long) i * 4L) return -1;
            }
            return base;
        }
    }

    private static int fdiff(float a, float b) { return Float.floatToRawIntBits(a) ^ Float.floatToRawIntBits(b); }

    /** Every field of two entries; positions (the eight quad corners) only when asked. */
    private static boolean sameEntry(TextureDraw x, TextureDraw y, boolean positions) {
        if (x.type != y.type || x.tex != y.tex || x.tex1 != y.tex1 || x.tex2 != y.tex2
                || x.drawer != y.drawer || x.future != y.future || x.probe != y.probe
                || x.imDrawData != y.imDrawData
                || x.flipped != y.flipped || x.useAttribArray != y.useAttribArray || x.singleCol != y.singleCol) return false;
        if (Layout.OK) {
            sun.misc.Unsafe u = Layout.U;
            long o1 = Layout.OFF1;
            if (((u.getLong(x, o1) ^ u.getLong(y, o1))
                | (u.getLong(x, o1 + 8) ^ u.getLong(y, o1 + 8))
                | (u.getLong(x, o1 + 16) ^ u.getLong(y, o1 + 16))
                | (u.getLong(x, o1 + 24) ^ u.getLong(y, o1 + 24))
                | ((u.getInt(x, o1 + 32) ^ u.getInt(y, o1 + 32)) & 0xFFFFFFFFL)) != 0L) return false;
            if (positions) {
                long op = Layout.OFF_POS;
                if (((u.getLong(x, op) ^ u.getLong(y, op))
                    | (u.getLong(x, op + 8) ^ u.getLong(y, op + 8))
                    | (u.getLong(x, op + 16) ^ u.getLong(y, op + 16))
                    | (u.getLong(x, op + 24) ^ u.getLong(y, op + 24))) != 0L) return false;
            }
            long o2 = Layout.OFF2;
            if (((u.getLong(x, o2) ^ u.getLong(y, o2))
                | (u.getLong(x, o2 + 8) ^ u.getLong(y, o2 + 8))
                | (u.getLong(x, o2 + 16) ^ u.getLong(y, o2 + 16))
                | (u.getLong(x, o2 + 24) ^ u.getLong(y, o2 + 24))
                | (u.getLong(x, o2 + 32) ^ u.getLong(y, o2 + 32))
                | (u.getLong(x, o2 + 40) ^ u.getLong(y, o2 + 40))
                | (u.getLong(x, o2 + 48) ^ u.getLong(y, o2 + 48))
                | (u.getLong(x, o2 + 56) ^ u.getLong(y, o2 + 56))
                | (u.getLong(x, o2 + 64) ^ u.getLong(y, o2 + 64))
                | (u.getLong(x, o2 + 72) ^ u.getLong(y, o2 + 72))
                | (u.getLong(x, o2 + 80) ^ u.getLong(y, o2 + 80))
                | (u.getLong(x, o2 + 88) ^ u.getLong(y, o2 + 88))
                | (u.getLong(x, o2 + 96) ^ u.getLong(y, o2 + 96))
                | (u.getLong(x, o2 + 104) ^ u.getLong(y, o2 + 104))
                | (u.getLong(x, o2 + 112) ^ u.getLong(y, o2 + 112))) != 0L) return false;
            return x.vars == y.vars || java.util.Arrays.equals(x.vars, y.vars);
        }
        return sameEntrySlow(x, y, positions);
    }

    private static boolean sameEntrySlow(TextureDraw x, TextureDraw y, boolean positions) {
        if (((x.a ^ y.a) | (x.b ^ y.b) | (x.c ^ y.c) | (x.d ^ y.d)
                | (x.col0 ^ y.col0) | (x.col1 ^ y.col1) | (x.col2 ^ y.col2) | (x.col3 ^ y.col3)
                | fdiff(x.f1, y.f1) | fdiff(x.z, y.z) | fdiff(x.chunkDepth, y.chunkDepth)) != 0) return false;
        if ((fdiff(x.u0, y.u0) | fdiff(x.u1, y.u1) | fdiff(x.u2, y.u2) | fdiff(x.u3, y.u3)
                | fdiff(x.v0, y.v0) | fdiff(x.v1, y.v1) | fdiff(x.v2, y.v2) | fdiff(x.v3, y.v3)) != 0) return false;
        if ((fdiff(x.tex1U0, y.tex1U0) | fdiff(x.tex1U1, y.tex1U1) | fdiff(x.tex1U2, y.tex1U2) | fdiff(x.tex1U3, y.tex1U3)
                | fdiff(x.tex1V0, y.tex1V0) | fdiff(x.tex1V1, y.tex1V1) | fdiff(x.tex1V2, y.tex1V2) | fdiff(x.tex1V3, y.tex1V3)
                | (x.tex1Col0 ^ y.tex1Col0) | (x.tex1Col1 ^ y.tex1Col1) | (x.tex1Col2 ^ y.tex1Col2) | (x.tex1Col3 ^ y.tex1Col3)) != 0) return false;
        if ((fdiff(x.tex2U0, y.tex2U0) | fdiff(x.tex2U1, y.tex2U1) | fdiff(x.tex2U2, y.tex2U2) | fdiff(x.tex2U3, y.tex2U3)
                | fdiff(x.tex2V0, y.tex2V0) | fdiff(x.tex2V1, y.tex2V1) | fdiff(x.tex2V2, y.tex2V2) | fdiff(x.tex2V3, y.tex2V3)) != 0) return false;
        if (positions && (fdiff(x.x0, y.x0) | fdiff(x.x1, y.x1) | fdiff(x.x2, y.x2) | fdiff(x.x3, y.x3)
                | fdiff(x.y0, y.y0) | fdiff(x.y1, y.y1) | fdiff(x.y2, y.y2) | fdiff(x.y3, y.y3)) != 0) return false;
        return x.vars == y.vars || java.util.Arrays.equals(x.vars, y.vars);
    }

    static void copy(TextureDraw from, TextureDraw to) {
        to.imDrawData = null; to.probe = null; to.drawer = null; to.future = null;
        to.tex2 = from.tex2; to.tex1 = from.tex1; to.tex = from.tex;
        to.singleCol = from.singleCol;
        to.tex2V3 = from.tex2V3;
        to.tex2V2 = from.tex2V2;
        to.tex2V1 = from.tex2V1;
        to.tex2V0 = from.tex2V0;
        to.tex2U3 = from.tex2U3;
        to.tex2U2 = from.tex2U2;
        to.tex2U1 = from.tex2U1;
        to.tex2U0 = from.tex2U0;
        to.tex1Col3 = from.tex1Col3;
        to.tex1Col2 = from.tex1Col2;
        to.tex1Col1 = from.tex1Col1;
        to.tex1Col0 = from.tex1Col0;
        to.tex1V3 = from.tex1V3;
        to.tex1V2 = from.tex1V2;
        to.tex1V1 = from.tex1V1;
        to.tex1V0 = from.tex1V0;
        to.tex1U3 = from.tex1U3;
        to.tex1U2 = from.tex1U2;
        to.tex1U1 = from.tex1U1;
        to.tex1U0 = from.tex1U0;
        to.useAttribArray = from.useAttribArray;
        to.chunkDepth = from.chunkDepth;
        to.z = from.z;
        to.v3 = from.v3;
        to.v2 = from.v2;
        to.v1 = from.v1;
        to.v0 = from.v0;
        to.u3 = from.u3;
        to.u2 = from.u2;
        to.u1 = from.u1;
        to.u0 = from.u0;
        to.y3 = from.y3;
        to.y2 = from.y2;
        to.y1 = from.y1;
        to.y0 = from.y0;
        to.x3 = from.x3;
        to.x2 = from.x2;
        to.x1 = from.x1;
        to.x0 = from.x0;
        to.col3 = from.col3;
        to.col2 = from.col2;
        to.col1 = from.col1;
        to.col0 = from.col0;
        to.d = from.d;
        to.c = from.c;
        to.f1 = from.f1;
        to.b = from.b;
        to.a = from.a;
        to.flipped = from.flipped;
        final float[] v = from.vars;
        final float[] w = to.vars;
        if (v == null) to.vars = null;
        else if (w != null && w.length == v.length) System.arraycopy(v, 0, w, 0, v.length);
        else to.vars = java.util.Arrays.copyOf(v, v.length);
        to.type = from.type;
    }
}
